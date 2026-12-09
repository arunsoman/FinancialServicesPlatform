package com.fsp.core.database;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.Container.ExecResult;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.MountableFile;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Issue #21 Phase 2 proof (ADR-0001 §8) — "A pg_constraint test fails on any cross-plane foreign
 * key; row-count snapshot and rollback test."
 *
 * <p>Builds an environment the way staging is today (roles, then V1–V44 with seeds, then real money
 * rows), snapshots every table's row count, applies V45 with the real core migrations, and checks:
 * no foreign key crosses planes, every table is in the schema ADR-0001 §5.1 gives it, no row was
 * lost, and the Back Office tenant projection follows the tenants table. A second database runs the
 * break-glass undo script and then V45 again, with the counts unchanged both ways.
 */
class PlaneSchemaSplitTest {

    /** ADR-0001 §5.1 — the schema each core table must be in after V45. */
    static final Map<String, String> EXPECTED_SCHEMA = new TreeMap<>(Map.ofEntries(
        Map.entry("books", "back_office"), Map.entry("gl_accounts", "back_office"),
        Map.entry("accounting_periods", "back_office"), Map.entry("journal_entries", "back_office"),
        Map.entry("journal_lines", "back_office"), Map.entry("bank_accounts", "back_office"),
        Map.entry("invoices", "back_office"), Map.entry("invoice_lines", "back_office"),
        Map.entry("invoice_payments", "back_office"), Map.entry("invoice_number_seq", "back_office"),
        Map.entry("sku_order", "back_office"),

        Map.entry("tenants", "engagement"), Map.entry("persons", "engagement"),
        Map.entry("roles", "engagement"), Map.entry("permissions", "engagement"),
        Map.entry("role_permissions", "engagement"), Map.entry("user_roles", "engagement"),
        Map.entry("role_menu_grants", "engagement"), Map.entry("branches", "engagement"),
        Map.entry("departments", "engagement"), Map.entry("act_as_sessions", "engagement"),
        Map.entry("ui_widgets", "engagement"), Map.entry("ui_layouts", "engagement"),
        Map.entry("plugin_types", "engagement"), Map.entry("plugin_installations", "engagement"),
        Map.entry("plugin_installation_gates", "engagement"), Map.entry("plugin_opt_choices", "engagement"),
        Map.entry("plugin_event_subscriptions", "engagement"), Map.entry("plugin_event_feed", "engagement"),
        Map.entry("plugin_event_cursors", "engagement"), Map.entry("approval_requests", "engagement"),
        Map.entry("audit_log", "engagement"), Map.entry("outbox_events", "engagement"),
        Map.entry("idempotency_records", "engagement"),

        Map.entry("auth_dispatches", "fsp_notifications"), Map.entry("notification_channel_prefs", "fsp_notifications"),
        Map.entry("notifications", "fsp_notifications"), Map.entry("push_subscriptions", "fsp_notifications"),

        Map.entry("oauth_clients", "idp_customer"), Map.entry("client_grants", "idp_customer"),
        Map.entry("idp_configs", "idp_customer"), Map.entry("idp_identities", "idp_customer"),
        Map.entry("idp_refresh_tokens", "idp_customer"), Map.entry("password_resets", "idp_customer"),
        Map.entry("user_mfa", "idp_customer"), Map.entry("mfa_challenges", "idp_customer"),

        Map.entry("flyway_schema_history", "public")));

    /** Tables #21 creates after the move (schema-qualified: per-plane tables share a name). */
    static final java.util.Set<String> NEW_TABLES = java.util.Set.of(
        "back_office.tenant_registry",
        "engagement.plane_event_inbox", "back_office.plane_event_inbox",
        // V47: the Back Office's own kernel tables and its directory of people (#21 Phase 3)
        "back_office.approval_requests", "back_office.audit_log", "back_office.outbox_events",
        "back_office.idempotency_records", "back_office.person_directory",
        // V48: the staff sign-in desk (idp-workforce), its own schema (#21 Phase 4a)
        "idp_workforce.tenants", "idp_workforce.persons", "idp_workforce.idp_configs",
        "idp_workforce.idp_identities", "idp_workforce.idp_refresh_tokens", "idp_workforce.mfa_challenges",
        "idp_workforce.user_mfa", "idp_workforce.password_resets", "idp_workforce.oauth_clients",
        "idp_workforce.client_grants", "idp_workforce.passkeys", "idp_workforce.audit_log");

    /** Which plane a schema belongs to. Anything not listed is a failure, not a guess. */
    static final Map<String, String> PLANE = Map.of(
        "back_office", "BACK_OFFICE", "idp_workforce", "BACK_OFFICE",
        "engagement", "ENGAGEMENT", "idp_customer", "ENGAGEMENT",
        "fsp_notifications", "ENGAGEMENT", "public", "ENGAGEMENT");

    static PostgreSQLContainer pg;
    static Map<String, Long> countsBefore;
    static Map<String, Long> countsAfter;
    static UUID sellerTenant;

    @BeforeAll
    static void start() throws Exception {
        assumeTrue(DockerClientFactory.instance().isDockerAvailable(), "Docker is required");
        pg = new PostgreSQLContainer("postgres:17-alpine")
            .withDatabaseName("fsp").withUsername("fsp").withPassword("fsp")
            .withCopyFileToContainer(MountableFile.forHostPath(LeastPrivilegeRolesTest.rolesScript()),
                "/opt/fsp/db/fsp-platform-roles.sql")
            .withCopyFileToContainer(MountableFile.forHostPath(undoScript().getParent()), "/opt/fsp/db/rollback");
        pg.start();

        countsBefore = buildPreSplitEnvironmentWithMoney("fsp");
        flyway("fsp", "classpath:db/migration", "classpath:db/seed/system").migrate();
        countsAfter = rowCounts("fsp");   // before any test writes
    }

    @AfterAll
    static void stop() {
        if (pg != null) pg.stop();
    }

    // ------------------------------------------------------------------------------- the proof

    @Test
    void noForeignKeyCrossesPlanes() throws SQLException {
        List<String> crossing = new ArrayList<>();
        List<String> unknown = new ArrayList<>();
        try (Connection su = connect("fsp", "fsp", "fsp");
             ResultSet rs = su.createStatement().executeQuery("""
                 SELECT c.conname, sn.nspname, sc.relname, tn.nspname, tc.relname
                   FROM pg_constraint c
                   JOIN pg_class sc ON sc.oid = c.conrelid  JOIN pg_namespace sn ON sn.oid = sc.relnamespace
                   JOIN pg_class tc ON tc.oid = c.confrelid JOIN pg_namespace tn ON tn.oid = tc.relnamespace
                  WHERE c.contype = 'f'""")) {
            while (rs.next()) {
                String from = rs.getString(2), to = rs.getString(4);
                String edge = from + "." + rs.getString(3) + " -> " + to + "." + rs.getString(5) + " (" + rs.getString(1) + ")";
                if (!PLANE.containsKey(from) || !PLANE.containsKey(to)) unknown.add(edge);
                else if (!PLANE.get(from).equals(PLANE.get(to))) crossing.add(edge);
            }
        }
        assertThat(unknown).as("foreign keys in a schema with no plane").isEmpty();
        assertThat(crossing).as("cross-plane foreign keys").isEmpty();
    }

    @Test
    void everyTableIsInTheSchemaOfItsPlane() throws SQLException {
        java.util.Set<String> expected = new java.util.TreeSet<>(NEW_TABLES);
        EXPECTED_SCHEMA.forEach((table, schema) -> expected.add(schema + "." + table));
        // nothing new may be created in `public`, and nothing may be missing from the ADR
        assertThat(new java.util.TreeSet<>(rowCounts("fsp").keySet())).isEqualTo(expected);
    }

    @Test
    void noRowIsLostBySplit() throws SQLException {
        Map<String, Long> expected = new TreeMap<>();
        EXPECTED_SCHEMA.forEach((table, schema) -> {
            String before = ("fsp_notifications".equals(schema) ? "fsp_notifications." : "public.") + table;
            expected.put(schema + "." + table, countsBefore.get(before));
        });
        expected.put("public.flyway_schema_history", countsAfter.get("public.flyway_schema_history"));
        expected.put("back_office.tenant_registry", countsBefore.get("public.tenants"));   // one row per tenant
        expected.put("engagement.plane_event_inbox", 0L);
        expected.put("back_office.plane_event_inbox", 0L);
        // V47: the money approval moved to the Back Office, history included; everything else stayed
        expected.put("engagement.approval_requests", countsBefore.get("public.approval_requests") - 1);
        expected.put("back_office.approval_requests", 1L);
        expected.put("back_office.audit_log", 0L);
        expected.put("back_office.outbox_events", 0L);
        expected.put("back_office.idempotency_records", 0L);
        expected.put("back_office.person_directory", countsBefore.get("public.persons"));   // one row per person
        // V48: the staff desk starts with the platform root's tenants and persons, nothing else
        for (String t : NEW_TABLES) if (t.startsWith("idp_workforce.")) expected.put(t, 0L);
        try (Connection su = connect("fsp", "fsp", "fsp"); Statement s = su.createStatement()) {
            ResultSet rs = s.executeQuery("""
                SELECT (SELECT count(*) FROM engagement.tenants WHERE parent_tenant_id IS NULL),
                       (SELECT count(*) FROM engagement.persons p JOIN engagement.tenants t ON t.id = p.tenant_id
                         WHERE t.parent_tenant_id IS NULL)""");
            rs.next();
            expected.put("idp_workforce.tenants", rs.getLong(1));
            expected.put("idp_workforce.persons", rs.getLong(2));
            assertThat(rs.getLong(2)).as("platform staff moved to the staff desk").isPositive();
        }
        assertThat(countsAfter).isEqualTo(expected);
        assertThat(countsBefore.get("public.books")).isPositive();
        assertThat(countsBefore.get("public.bank_accounts")).isPositive();
        assertThat(countsBefore.get("public.invoices")).isPositive();
    }

    @Test
    void tenantChangesLeaveEngagementOnlyThroughItsOwnOutbox() throws SQLException {
        try (Connection core = connect("fsp", "fsp_core_app", "core-pw"); Statement s = core.createStatement()) {
            UUID child = UUID.randomUUID();
            s.executeUpdate("INSERT INTO tenants (id, parent_tenant_id, hierarchy_path, depth, type, sub_type, status, legal_name) "
                + "VALUES ('" + child + "', '" + sellerTenant + "', 'x.y', 2, 'ORGANIZATION', 'CUSTOMER', 'PENDING', 'Child Ltd')");
            s.executeUpdate("UPDATE tenants SET version = version + 1 WHERE id = '" + child + "'");   // nothing projected changed
            s.executeUpdate("UPDATE tenants SET status = 'ACTIVE', version = version + 1 WHERE id = '" + child + "'");

            List<String> emitted = new ArrayList<>();
            try (ResultSet rs = s.executeQuery("SELECT payload->>'op', payload->>'status', payload->>'legalName' "
                    + "FROM engagement.outbox_events WHERE event_name = 'Tenant.StateChanged' AND aggregate_id = '"
                    + child + "' ORDER BY id")) {
                while (rs.next()) emitted.add(rs.getString(1) + ":" + rs.getString(2) + ":" + rs.getString(3));
            }
            assertThat(emitted).containsExactly("INSERT:PENDING:Child Ltd", "UPDATE:ACTIVE:Child Ltd");
        }
        try (Connection bo = connect("fsp", "fsp_bo_app", "bo-pw"); Statement s = bo.createStatement()) {
            UUID child;
            try (Connection su = connect("fsp", "fsp", "fsp"); Statement q = su.createStatement();
                 ResultSet rs = q.executeQuery("SELECT id FROM engagement.tenants WHERE legal_name = 'Child Ltd'")) {
                rs.next();
                child = rs.getObject(1, UUID.class);
            }
            // the trigger no longer writes across planes: the registry learns only when the event is delivered
            try (ResultSet rs = s.executeQuery("SELECT count(*) FROM back_office.tenant_registry WHERE id = '" + child + "'")) {
                rs.next();
                assertThat(rs.getLong(1)).isZero();
            }
            // and money rows still need the Back Office to know the tenant
            assertThatThrownBy(() -> s.executeUpdate("INSERT INTO books (id, tenant_id, name, currency, ledger_id) "
                    + "VALUES (gen_random_uuid(), '" + child + "', 'Too early', 'USD', 98)"))
                .satisfies(e -> assertThat(((SQLException) e).getSQLState()).isEqualTo("23503"));
        }
    }

    @Test
    void runningCodeStillResolvesUnqualifiedNames() throws SQLException {
        try (Connection core = connect("fsp", "fsp_core_app", "core-pw"); Statement s = core.createStatement()) {
            s.executeQuery("SELECT count(*) FROM persons").close();
            s.executeQuery("SELECT count(*) FROM approval_requests").close();
            s.executeQuery("SELECT count(*) FROM oauth_clients").close();
            s.executeQuery("SELECT nextval('branch_code_seq')").close();
            // Phase 3: back_office is on the path but not usable — the ledger simply is not there
            assertThatThrownBy(() -> s.executeQuery("SELECT 1 FROM books"))
                .satisfies(e -> assertThat(((SQLException) e).getSQLState()).isEqualTo("42P01"));
        }
        try (Connection bo = connect("fsp", "fsp_bo_app", "bo-pw"); Statement s = bo.createStatement()) {
            s.executeQuery("SELECT count(*) FROM books").close();
            s.executeQuery("SELECT count(*) FROM approval_requests").close();   // its own copy
            s.executeQuery("SELECT count(*) FROM person_directory").close();
            assertThatThrownBy(() -> s.executeQuery("SELECT 1 FROM persons"))
                .satisfies(e -> assertThat(((SQLException) e).getSQLState()).isEqualTo("42P01"));
        }
        try (Connection idp = connect("fsp", "fsp_idp_app", "idp-pw"); Statement s = idp.createStatement()) {
            s.executeQuery("SELECT count(*) FROM persons").close();
            s.executeQuery("SELECT count(*) FROM idp_refresh_tokens").close();
            // the ledger is not on the IdP's path, and asking for it by name is refused
            assertThatThrownBy(() -> s.executeQuery("SELECT 1 FROM books"))
                .satisfies(e -> assertThat(((SQLException) e).getSQLState()).isEqualTo("42P01"));
            assertThatThrownBy(() -> s.executeQuery("SELECT 1 FROM back_office.books"))
                .satisfies(e -> assertThat(((SQLException) e).getSQLState()).isEqualTo("42501"));
        }
        // the superuser (and an older core after a tag rollback) resolves through the database default
        try (Connection su = connect("fsp", "fsp", "fsp"); Statement s = su.createStatement()) {
            s.executeQuery("SELECT count(*) FROM journal_entries").close();
            s.executeQuery("SELECT count(*) FROM tenants").close();
        }
    }

    @Test
    void undoRestoresTheOldLayoutAndV45ReappliesWithNoRowLost() throws Exception {
        try (Connection su = connect("fsp", "fsp", "fsp"); Statement s = su.createStatement()) {
            s.execute("CREATE DATABASE fsp_undo");
        }
        Map<String, Long> before = buildPreSplitEnvironmentWithMoney("fsp_undo");
        flyway("fsp_undo", "classpath:db/migration", "classpath:db/seed/system").migrate();

        for (String undo : List.of("V48__idp_workforce.undo.sql", "V47__back_office_kernel_tables.undo.sql", "V46__plane_events.undo.sql",
                "V45__plane_schemas.undo.sql")) {
            ExecResult r = pg.execInContainer("psql", "-v", "ON_ERROR_STOP=1", "-q", "-U", "fsp_core_owner",
                "-d", "fsp_undo", "-f", "/opt/fsp/db/rollback/" + undo);
            assertThat(r.getExitCode()).as(undo + ": " + r.getStderr()).isZero();
        }

        Map<String, Long> undone = rowCounts("fsp_undo");
        undone.remove("public.flyway_schema_history");
        Map<String, Long> expected = new TreeMap<>(before);
        expected.remove("public.flyway_schema_history");
        assertThat(undone).isEqualTo(expected);
        try (Connection su = connect("fsp_undo", "fsp", "fsp"); Statement s = su.createStatement()) {
            ResultSet rs = s.executeQuery("""
                SELECT count(*) FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
                 WHERE c.relkind = 'r' AND n.nspname IN ('back_office', 'engagement', 'idp_customer', 'idp_workforce')""");
            rs.next();
            assertThat(rs.getLong(1)).as("tables left in plane schemas after undo").isZero();
            rs = s.executeQuery("""
                SELECT count(*) FROM pg_constraint
                 WHERE conname IN ('books_tenant_id_fkey', 'bank_accounts_tenant_id_fkey', 'bank_accounts_approval_id_fkey',
                                   'invoices_seller_tenant_id_fkey', 'invoices_buyer_tenant_id_fkey',
                                   'invoices_void_approval_id_fkey', 'invoice_number_seq_seller_tenant_id_fkey')
                   AND confrelid IN ('public.tenants'::regclass, 'public.approval_requests'::regclass)""");
            rs.next();
            assertThat(rs.getLong(1)).as("original foreign keys restored").isEqualTo(7);
            rs = s.executeQuery("""
                SELECT count(*) FROM public.persons p JOIN public.tenants t ON t.id = p.tenant_id
                 WHERE t.parent_tenant_id IS NULL AND p.password_hash LIKE '!%'""");
            rs.next();
            assertThat(rs.getLong(1)).as("staff can sign in at the customer IdP again after V48's undo").isZero();
        }

        // and forward again: the next #21 core start re-applies V45
        flyway("fsp_undo", "classpath:db/migration", "classpath:db/seed/system").migrate();
        Map<String, Long> redone = new TreeMap<>();
        // per-plane copies share a name: compare their sum with the single pre-split table
        rowCounts("fsp_undo").forEach((q, n) -> {
            if (!q.startsWith("idp_workforce.")) redone.merge(q.substring(q.indexOf('.') + 1), n, Long::sum); // V48 copies, checked above
        });
        assertThat(redone.remove("tenant_registry")).isEqualTo(before.get("public.tenants"));
        assertThat(redone.remove("person_directory")).isEqualTo(before.get("public.persons"));
        assertThat(redone.remove("plane_event_inbox")).isZero();
        redone.remove("flyway_schema_history");
        Map<String, Long> expectedByName = new TreeMap<>();
        expected.forEach((q, n) -> expectedByName.put(q.substring(q.indexOf('.') + 1), n));
        assertThat(redone).isEqualTo(expectedByName);
    }

    // ------------------------------------------------------------------------------- helpers

    /**
     * Today's staging, in miniature: roles script, then the pre-split migrations and seeds run by
     * the owner, then money rows a real environment would have (books, a payee, an invoice).
     * Returns the row count of every table.
     */
    static Map<String, Long> buildPreSplitEnvironmentWithMoney(String db) throws Exception {
        ExecResult r = pg.execInContainer("psql", "-v", "ON_ERROR_STOP=1", "-q", "-U", "fsp", "-d", db,
            "-v", "core_owner_pw=owner-pw", "-v", "core_app_pw=core-pw", "-v", "idp_app_pw=idp-pw", "-v", "bo_app_pw=bo-pw", "-v", "idp_wf_app_pw=idp-wf-pw",
            "-f", "/opt/fsp/db/fsp-platform-roles.sql");
        assertThat(r.getExitCode()).as("roles script: " + r.getStderr()).isZero();
        Path upTo44 = LeastPrivilegeRolesTest.migrationsUpTo(44, "pre-split");
        flyway(db, "filesystem:" + upTo44, "classpath:db/seed/system").migrate();

        try (Connection owner = connect(db, "fsp_core_owner", "owner-pw"); Statement s = owner.createStatement()) {
            String rootPath;
            try (ResultSet rs = s.executeQuery("SELECT id, hierarchy_path FROM public.tenants WHERE parent_tenant_id IS NULL LIMIT 1")) {
                assertThat(rs.next()).as("seeded platform tenant").isTrue();
                sellerTenant = rs.getObject(1, UUID.class);
                rootPath = rs.getString(2);
            }
            UUID buyer = UUID.randomUUID();
            s.executeUpdate("INSERT INTO public.tenants (id, parent_tenant_id, hierarchy_path, depth, type, sub_type, status) "
                + "VALUES ('" + buyer + "', '" + sellerTenant + "', '" + rootPath + "." + buyer + "', 1, "
                + "'ORGANIZATION', 'CUSTOMER', 'ACTIVE')");
            UUID person;
            try (ResultSet rs = s.executeQuery("SELECT id FROM public.persons LIMIT 1")) {
                rs.next();
                person = rs.getObject(1, UUID.class);
            }
            s.executeUpdate("INSERT INTO public.books (id, tenant_id, name, currency, ledger_id) VALUES "
                + "(gen_random_uuid(), '" + sellerTenant + "', 'Seller USD', 'USD', 1), "
                + "(gen_random_uuid(), '" + buyer + "', 'Buyer USD', 'USD', 2)");
            // a payee still waiting for its checker: the money approval V47 moves to the Back Office
            UUID approval = UUID.randomUUID();
            UUID payee = UUID.randomUUID();
            s.executeUpdate("INSERT INTO public.approval_requests (id, tenant_id, operation_type, target_resource_id, "
                + "payload_hash, maker_id) VALUES ('" + approval + "', '" + sellerTenant + "', 'BANK_ACCOUNT_CREATE', '"
                + payee + "', 'h', '" + person + "')");
            s.executeUpdate("INSERT INTO public.bank_accounts (id, tenant_id, holder_name, bank_code, branch_code, "
                + "account_number, account_type, currency, status, maker_person_id, approval_id) VALUES ('" + payee + "', '"
                + sellerTenant + "', 'Seller Ltd', 'BANK', '001', '12345678', 'CURRENT', 'USD', 'PENDING_APPROVAL', '"
                + person + "', '" + approval + "')");
            s.executeUpdate("INSERT INTO public.invoices (id, seller_tenant_id, buyer_tenant_id, currency, planned_issue_date, "
                + "credit_days, subtotal_minor, tax_minor, total_minor, status, created_by) VALUES (gen_random_uuid(), '"
                + sellerTenant + "', '" + buyer + "', 'USD', current_date, 30, 10000, 0, 10000, 'DRAFT', '" + person + "')");
            s.executeUpdate("INSERT INTO public.invoice_number_seq (seller_tenant_id, year, last_value) VALUES ('"
                + sellerTenant + "', 2026, 1)");
        }
        return rowCounts(db);
    }

    /** Row count of every table, keyed by schema-qualified name. */
    static Map<String, Long> rowCounts(String db) throws SQLException {
        Map<String, Long> counts = new TreeMap<>();
        try (Connection su = connect(db, "fsp", "fsp"); Statement s = su.createStatement()) {
            List<String[]> tables = new ArrayList<>();
            try (ResultSet rs = s.executeQuery("""
                    SELECT n.nspname, c.relname FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
                     WHERE c.relkind IN ('r', 'p') AND n.nspname NOT IN ('pg_catalog', 'information_schema', 'pg_toast')""")) {
                while (rs.next()) tables.add(new String[] {rs.getString(1), rs.getString(2)});
            }
            for (String[] t : tables) {
                try (ResultSet rs = s.executeQuery("SELECT count(*) FROM \"" + t[0] + "\".\"" + t[1] + "\"")) {
                    rs.next();
                    counts.put(t[0] + "." + t[1], rs.getLong(1));
                }
            }
        }
        return counts;
    }

    static String registryStatus(Statement s, UUID id) throws SQLException {
        try (ResultSet rs = s.executeQuery("SELECT status FROM back_office.tenant_registry WHERE id = '" + id + "'")) {
            return rs.next() ? rs.getString(1) : null;
        }
    }

    static Connection connect(String db, String user, String password) throws SQLException {
        return DriverManager.getConnection(
            "jdbc:postgresql://%s:%d/%s".formatted(pg.getHost(), pg.getMappedPort(5432), db), user, password);
    }

    /** Core's Flyway exactly as application.yml configures it: the owner, history pinned to public. */
    static Flyway flyway(String db, String... locations) {
        return Flyway.configure()
            .dataSource("jdbc:postgresql://%s:%d/%s".formatted(pg.getHost(), pg.getMappedPort(5432), db),
                "fsp_core_owner", "owner-pw")
            .locations(locations)
            .defaultSchema("public")
            .placeholders(Map.of("fspBootstrapPassword", "test-bootstrap"))
            .load();
    }

    static Path undoScript() {
        Path roles = LeastPrivilegeRolesTest.rolesScript();
        Path undo = roles.getParent().resolve("rollback/V45__plane_schemas.undo.sql");
        assertThat(Files.isRegularFile(undo)).as(undo.toString()).isTrue();
        return undo;
    }
}
