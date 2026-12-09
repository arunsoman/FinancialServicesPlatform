package com.fsp.core.database;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.Container.ExecResult;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.MountableFile;

import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Issue #21 Phase 1 proof — "A CI test connects as each app role and proves SELECT/UPDATE on every
 * Back Office table is denied for Engagement roles, and the IdP role cannot see the ledger."
 *
 * <p>Runs the REAL {@code infrastructure/db/fsp-platform-roles.sql} (through psql, exactly as
 * deploy.sh does) and the REAL core migrations against Postgres 17, on two databases:
 * <ul>
 *   <li>{@code fsp} — an EXISTING environment: tables first created by the superuser with the old
 *       wiring, then the roles script hands them over, then core migrates as the owner;</li>
 *   <li>{@code fsp_fresh} — a FRESH environment: roles first, then core migrates as the owner.</li>
 * </ul>
 * Skipped (not failed) only where no Docker daemon is available; CI runners have one.
 */
public class LeastPrivilegeRolesTest {

    /** Back Office tables in the core database (ADR-0001 §5.1), in their schema since V45. */
    static final List<String> BACK_OFFICE_TABLES = List.of(
        "back_office.books", "back_office.gl_accounts", "back_office.accounting_periods",
        "back_office.journal_entries", "back_office.journal_lines", "back_office.bank_accounts",
        "back_office.invoices", "back_office.invoice_lines", "back_office.invoice_payments",
        "back_office.invoice_number_seq", "back_office.sku_order", "back_office.tenant_registry",
        // the Back Office's own kernel tables and people directory (V47, #21 Phase 3)
        "back_office.approval_requests", "back_office.audit_log", "back_office.outbox_events",
        "back_office.idempotency_records", "back_office.person_directory", "back_office.plane_event_inbox",
        // not money, but nothing the IdP has any business reading
        "engagement.approval_requests");

    static PostgreSQLContainer pg;
    static Path versionedOnly;

    @BeforeAll
    static void start() throws Exception {
        assumeTrue(DockerClientFactory.instance().isDockerAvailable(), "Docker is required");
        pg = new PostgreSQLContainer("postgres:17-alpine")
            .withDatabaseName("fsp").withUsername("fsp").withPassword("fsp")
            .withCopyFileToContainer(MountableFile.forHostPath(rolesScript()), "/opt/fsp/db/fsp-platform-roles.sql");
        pg.start();
        versionedOnly = preIssue21Migrations();

        // EXISTING environment: the old wiring — superuser runs every migration that existed before #21
        flyway("fsp", "fsp", "fsp", "filesystem:" + versionedOnly, "classpath:db/seed/system").migrate();
        runRolesScript("fsp");
        flyway("fsp", "fsp_core_owner", "owner-pw", "classpath:db/migration", "classpath:db/seed/system").migrate();

        // FRESH environment: roles first, then the owner creates everything
        try (Connection c = connect("fsp", "fsp", "fsp"); Statement s = c.createStatement()) {
            s.execute("CREATE DATABASE fsp_fresh");
        }
        runRolesScript("fsp_fresh");
        flyway("fsp_fresh", "fsp_core_owner", "owner-pw", "classpath:db/migration", "classpath:db/seed/system").migrate();
    }

    @AfterAll
    static void stop() {
        if (pg != null) pg.stop();
    }

    // ---------------------------------------------------------------------------- the #21 proof

    @Test
    void idpRoleCannotReadOrChangeAnyBackOfficeTable() throws SQLException {
        for (String db : List.of("fsp", "fsp_fresh")) {
            try (Connection idp = connect(db, "fsp_idp_app", "idp-pw")) {
                for (String table : BACK_OFFICE_TABLES) {
                    assertDenied(idp, "SELECT 1 FROM " + table + " LIMIT 1");
                    String col = firstColumn(db, table);
                    assertDenied(idp, "UPDATE " + table + " SET " + col + " = " + col + " WHERE false");
                    assertDenied(idp, "DELETE FROM " + table + " WHERE false");
                }
            }
        }
    }

    @Test
    void idpRoleCannotEvenSeeTheLedgerInTheCatalog() throws SQLException {
        for (String db : List.of("fsp", "fsp_fresh")) {
            try (Connection idp = connect(db, "fsp_idp_app", "idp-pw");
                 var rs = idp.createStatement().executeQuery(
                     "SELECT table_schema || '.' || table_name FROM information_schema.tables "
                     + "WHERE table_schema NOT IN ('pg_catalog', 'information_schema')")) {
                List<String> visible = new ArrayList<>();
                while (rs.next()) visible.add(rs.getString(1));
                assertThat(visible).doesNotContainAnyElementsOf(BACK_OFFICE_TABLES)
                    .noneMatch(t -> t.startsWith("back_office."))
                    .contains("engagement.persons", "idp_customer.idp_refresh_tokens");
            }
        }
    }

    @Test
    void idpRoleKeepsExactlyWhatSignInNeeds() throws SQLException {
        try (Connection idp = connect("fsp", "fsp_idp_app", "idp-pw"); Statement s = idp.createStatement()) {
            s.executeQuery("SELECT id, password_hash FROM persons LIMIT 1").close();
            s.executeUpdate("UPDATE persons SET version = version WHERE false");
            s.executeQuery("SELECT 1 FROM tenants LIMIT 1").close();
            s.executeQuery("SELECT 1 FROM idp_refresh_tokens LIMIT 1").close();
            s.executeQuery("SELECT 1 FROM oauth_clients LIMIT 1").close();
            // it never creates or deletes people, never edits roles, never rewrites audit
            assertDenied(idp, "DELETE FROM persons WHERE false");
            assertDenied(idp, "UPDATE roles SET name = name WHERE false");
            assertDenied(idp, "UPDATE audit_log SET action_type = action_type WHERE false");
            assertDenied(idp, "SELECT 1 FROM audit_log LIMIT 1");
        }
    }

    @Test
    void coreAppRoleWorksWithDataButNeverDdlAndAuditIsAppendOnly() throws SQLException {
        for (String db : List.of("fsp", "fsp_fresh")) {
            try (Connection core = connect(db, "fsp_core_app", "core-pw"); Statement s = core.createStatement()) {
                s.executeQuery("SELECT 1 FROM persons LIMIT 1").close();
                s.executeQuery("SELECT 1 FROM approval_requests LIMIT 1").close();
                s.executeQuery("SELECT 1 FROM fsp_notifications.auth_dispatches LIMIT 1").close();
                s.executeUpdate("INSERT INTO audit_log (action_type, resource_type, correlation_id) "
                    + "VALUES ('LEAST_PRIVILEGE_PROBE', 'TEST', 'probe')");
                assertDenied(core, "UPDATE audit_log SET action_type = 'X' WHERE true");
                assertDenied(core, "DELETE FROM audit_log WHERE true");
                assertDenied(core, "CREATE TABLE sneaky (id int)");
                assertDenied(core, "ALTER TABLE persons ADD COLUMN sneaky int");
                assertDenied(core, "DROP TABLE branches");
                assertDenied(core, "SELECT 1 FROM flyway_schema_history LIMIT 1");
            }
        }
    }

    /** #21 Phase 3: the Engagement service cannot read or change a single Back Office row. */
    @Test
    void coreAppRoleCannotReachTheBackOffice() throws SQLException {
        for (String db : List.of("fsp", "fsp_fresh")) {
            try (Connection core = connect(db, "fsp_core_app", "core-pw")) {
                for (String table : BACK_OFFICE_TABLES) {
                    if (!table.startsWith("back_office.")) continue;
                    assertDenied(core, "SELECT 1 FROM " + table + " LIMIT 1");
                    String col = firstColumn(db, table);
                    assertDenied(core, "UPDATE " + table + " SET " + col + " = " + col + " WHERE false");
                    assertDenied(core, "DELETE FROM " + table + " WHERE false");
                }
                // unqualified names on its search_path no longer find the ledger at all
                assertThatThrownBy(() -> core.createStatement().executeQuery("SELECT 1 FROM journal_entries LIMIT 1"))
                    .satisfies(e -> assertThat(((SQLException) e).getSQLState()).isEqualTo("42P01"));
            }
        }
    }

    /** #21 Phase 3: the Back Office service sees its own schema and nothing else. */
    @Test
    void backOfficeRoleSeesOnlyItsOwnSchema() throws SQLException {
        for (String db : List.of("fsp", "fsp_fresh")) {
            try (Connection bo = connect(db, "fsp_bo_app", "bo-pw"); Statement s = bo.createStatement()) {
                s.executeQuery("SELECT 1 FROM journal_entries LIMIT 1").close();
                s.executeQuery("SELECT 1 FROM back_office.books LIMIT 1").close();
                s.executeQuery("SELECT 1 FROM person_directory LIMIT 1").close();
                s.executeUpdate("UPDATE back_office.bank_accounts SET status = status WHERE false");
                s.executeUpdate("INSERT INTO back_office.audit_log (action_type, resource_type, correlation_id) "
                    + "VALUES ('LEAST_PRIVILEGE_PROBE', 'TEST', 'probe')");
                assertDenied(bo, "UPDATE back_office.audit_log SET action_type = 'X' WHERE true");
                assertDenied(bo, "DELETE FROM back_office.audit_log WHERE true");
                assertDenied(bo, "CREATE TABLE back_office.sneaky (id int)");
                assertDenied(bo, "ALTER TABLE back_office.journal_entries ADD COLUMN sneaky int");
                for (String other : List.of("engagement.persons", "engagement.tenants", "engagement.roles",
                        "engagement.user_roles", "engagement.approval_requests", "engagement.audit_log",
                        "engagement.outbox_events", "idp_customer.oauth_clients", "idp_customer.idp_refresh_tokens",
                        "fsp_notifications.auth_dispatches", "public.flyway_schema_history")) {
                    assertDenied(bo, "SELECT 1 FROM " + other + " LIMIT 1");
                }
            }
        }
    }

    @Test
    void noApplicationRoleIsPrivilegedOrOwnsData() throws SQLException {
        try (Connection su = connect("fsp", "fsp", "fsp"); Statement s = su.createStatement()) {
            var rs = s.executeQuery("""
                SELECT rolname FROM pg_roles
                 WHERE rolname IN ('fsp_core_owner','fsp_core_app','fsp_idp_app','fsp_bo_app')
                   AND (rolsuper OR rolcreaterole OR rolcreatedb OR rolbypassrls OR rolreplication)""");
            assertThat(rs.next()).as("an application role is privileged").isFalse();

            for (String db : List.of("fsp", "fsp_fresh")) {
                try (Connection c = connect(db, "fsp", "fsp");
                     var owners = c.createStatement().executeQuery("""
                         SELECT n.nspname || '.' || c.relname, pg_get_userbyid(c.relowner)
                           FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
                          WHERE n.nspname IN ('public','fsp_notifications','back_office','engagement','idp_customer')
                            AND c.relkind IN ('r','p','v','m','S')
                            AND c.relname NOT ILIKE 'spring_session%'
                            AND pg_get_userbyid(c.relowner) <> 'fsp_core_owner'""")) {
                    List<String> wrong = new ArrayList<>();
                    while (owners.next()) wrong.add(owners.getString(1) + " owned by " + owners.getString(2));
                    assertThat(wrong).as("objects not owned by fsp_core_owner in " + db).isEmpty();
                }
            }
        }
    }

    @Test
    void otherServicesCannotConnectToTheCoreDatabase() throws Exception {
        try (Connection su = connect("fsp", "fsp", "fsp"); Statement s = su.createStatement()) {
            s.execute("DO $$ BEGIN IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname='fsp_plugin_kyc') "
                + "THEN CREATE ROLE fsp_plugin_kyc LOGIN PASSWORD 'kyc-pw'; END IF; END $$");
        }
        assertThatThrownBy(() -> connect("fsp", "fsp_plugin_kyc", "kyc-pw").close())
            .isInstanceOf(SQLException.class)
            .satisfies(e -> assertThat(((SQLException) e).getSQLState()).isEqualTo("42501"));
    }

    @Test
    void rolesScriptIsIdempotent() throws Exception {
        runRolesScript("fsp");
        runRolesScript("fsp_fresh");
        idpRoleCannotReadOrChangeAnyBackOfficeTable();
        coreAppRoleWorksWithDataButNeverDdlAndAuditIsAppendOnly();
        coreAppRoleCannotReachTheBackOffice();
        backOfficeRoleSeesOnlyItsOwnSchema();
    }

    @Test
    void grantsMigrationRefusesToRunWithoutTheRoles() throws Exception {
        try (Connection su = connect("fsp", "fsp", "fsp"); Statement s = su.createStatement()) {
            s.execute("CREATE DATABASE fsp_no_roles");
        }
        // superuser migrates (no owner role involved) — the grants migration must stop, not skip
        try (Connection su = connect("fsp", "fsp", "fsp"); Statement s = su.createStatement()) {
            s.execute("ALTER ROLE fsp_idp_app RENAME TO fsp_idp_app_away");
        }
        try {
            assertThatThrownBy(() -> flyway("fsp_no_roles", "fsp", "fsp",
                    "classpath:db/migration", "classpath:db/seed/system").migrate())
                .hasMessageContaining("least-privilege roles missing");
        } finally {
            try (Connection su = connect("fsp", "fsp", "fsp"); Statement s = su.createStatement()) {
                s.execute("ALTER ROLE fsp_idp_app_away RENAME TO fsp_idp_app");
                s.execute("ALTER ROLE fsp_idp_app PASSWORD 'idp-pw'");
            }
        }
    }

    // ---------------------------------------------------------------------------- helpers

    static void assertDenied(Connection c, String sql) {
        assertThatThrownBy(() -> {
            try (Statement s = c.createStatement()) { s.execute(sql); }
        }).as(sql).isInstanceOf(SQLException.class)
          .satisfies(e -> assertThat(((SQLException) e).getSQLState())
              .as("SQLSTATE for: " + sql).isEqualTo("42501"));
    }

    /** A real column of the table (read as the superuser), so an UPDATE probe fails on privilege, not on syntax. */
    static String firstColumn(String db, String qualifiedTable) throws SQLException {
        String[] st = qualifiedTable.split("\\.");
        try (Connection su = connect(db, "fsp", "fsp");
             var ps = su.prepareStatement("SELECT column_name FROM information_schema.columns "
                 + "WHERE table_schema = ? AND table_name = ? ORDER BY ordinal_position LIMIT 1")) {
            ps.setString(1, st[0]);
            ps.setString(2, st[1]);
            String table = qualifiedTable;
            try (var rs = ps.executeQuery()) {
                assertThat(rs.next()).as("table " + table + " exists in " + db).isTrue();
                return rs.getString(1);
            }
        }
    }

    static Connection connect(String db, String user, String password) throws SQLException {
        String url = "jdbc:postgresql://%s:%d/%s".formatted(pg.getHost(), pg.getMappedPort(5432), db);
        return DriverManager.getConnection(url, user, password);
    }

    static Flyway flyway(String db, String user, String password, String... locations) {
        String url = "jdbc:postgresql://%s:%d/%s".formatted(pg.getHost(), pg.getMappedPort(5432), db);
        return Flyway.configure()
            .dataSource(url, user, password)
            .locations(locations)
            .defaultSchema("public")   // as spring.flyway.default-schema in core's application.yml
            .placeholders(java.util.Map.of("fspBootstrapPassword", "test-bootstrap"))
            .load();
    }

    static void runRolesScript(String db) throws IOException, InterruptedException {
        ExecResult r = pg.execInContainer("psql", "-v", "ON_ERROR_STOP=1", "-q", "-U", "fsp", "-d", db,
            "-v", "core_owner_pw=owner-pw", "-v", "core_app_pw=core-pw", "-v", "idp_app_pw=idp-pw", "-v", "bo_app_pw=bo-pw", "-v", "idp_wf_app_pw=idp-wf-pw",
            "-f", "/opt/fsp/db/fsp-platform-roles.sql");
        assertThat(r.getExitCode()).as("roles script on " + db + ": " + r.getStderr()).isZero();
    }

    /** infrastructure/db/fsp-platform-roles.sql, found by walking up from the module directory. */
    public static Path rolesScript() {
        Path dir = Path.of("").toAbsolutePath();
        while (dir != null) {
            Path candidate = dir.resolve("infrastructure/db/fsp-platform-roles.sql");
            if (Files.isRegularFile(candidate)) return candidate;
            dir = dir.getParent();
        }
        throw new IllegalStateException("infrastructure/db/fsp-platform-roles.sql not found");
    }

    /** The migrations as they existed before #21: V1–V44, without the grants migration. */
    static Path preIssue21Migrations() throws IOException, URISyntaxException {
        return migrationsUpTo(44, "pre21-migrations");
    }

    /** The versioned migrations up to and including {@code lastVersion}; no repeatables. */
    static Path migrationsUpTo(int lastVersion, String dirPrefix) throws IOException, URISyntaxException {
        Path src = Path.of(LeastPrivilegeRolesTest.class.getResource("/db/migration").toURI());
        Path dst = Files.createTempDirectory(dirPrefix);
        try (Stream<Path> files = Files.list(src)) {
            for (Path f : (Iterable<Path>) files::iterator) {
                var m = java.util.regex.Pattern.compile("^V(\\d+)__.*\\.sql$").matcher(f.getFileName().toString());
                if (m.matches() && Integer.parseInt(m.group(1)) <= lastVersion) {
                    Files.copy(f, dst.resolve(f.getFileName()));
                }
            }
        }
        return dst;
    }
}
