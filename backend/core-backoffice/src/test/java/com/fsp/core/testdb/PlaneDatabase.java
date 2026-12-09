package com.fsp.core.testdb;

import org.flywaydb.core.Flyway;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.MountableFile;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * A real Postgres as deployed (#21): the platform roles script run by the superuser, every core
 * migration applied by the schema owner, then each service connected as its own role. The Back
 * Office runs no migrations of its own, so they are read from :core's source tree.
 */
public final class PlaneDatabase implements AutoCloseable {

    public static final Map<String, String> PASSWORDS = Map.of(
        "fsp_core_owner", "owner-pw", "fsp_core_app", "core-pw", "fsp_idp_app", "idp-pw", "fsp_bo_app", "bo-pw");

    private final PostgreSQLContainer pg;

    private PlaneDatabase(PostgreSQLContainer pg) {
        this.pg = pg;
    }

    public static PlaneDatabase migrated() {
        assumeTrue(DockerClientFactory.instance().isDockerAvailable(), "Docker is required");
        PostgreSQLContainer pg = new PostgreSQLContainer("postgres:17-alpine")
            .withDatabaseName("fsp").withUsername("fsp").withPassword("fsp")
            .withCopyFileToContainer(MountableFile.forHostPath(repoFile("infrastructure/db/fsp-platform-roles.sql")),
                "/opt/fsp/db/fsp-platform-roles.sql");
        pg.start();
        try {
            var r = pg.execInContainer("psql", "-v", "ON_ERROR_STOP=1", "-q", "-U", "fsp", "-d", "fsp",
                "-v", "core_owner_pw=owner-pw", "-v", "core_app_pw=core-pw", "-v", "idp_app_pw=idp-pw",
                "-v", "bo_app_pw=bo-pw", "-v", "idp_wf_app_pw=idp-wf-pw", "-f", "/opt/fsp/db/fsp-platform-roles.sql");
            if (r.getExitCode() != 0) throw new IllegalStateException(r.getStderr());
        } catch (Exception e) {
            pg.stop();
            throw new IllegalStateException("roles script failed", e);
        }
        String db = System.getProperty("fsp.migrations");
        Flyway.configure().dataSource(pg.getJdbcUrl(), "fsp_core_owner", "owner-pw").defaultSchema("public")
            .locations("filesystem:" + db + "/migration", "filesystem:" + db + "/seed/system")
            .placeholders(Map.of("fspBootstrapPassword", "test-bootstrap")).load().migrate();
        return new PlaneDatabase(pg);
    }

    /** A connection as one of the platform roles, with the search_path the roles script gives it. */
    public JdbcTemplate as(String role) {
        return new JdbcTemplate(new DriverManagerDataSource(pg.getJdbcUrl(), role, PASSWORDS.get(role)));
    }

    public String jdbcUrl() {
        return pg.getJdbcUrl();
    }

    @Override
    public void close() {
        pg.stop();
    }

    /** A file of this repository, found by walking up from the module directory. */
    public static Path repoFile(String relative) {
        Path dir = Path.of("").toAbsolutePath();
        while (dir != null) {
            Path candidate = dir.resolve(relative);
            if (Files.isRegularFile(candidate)) return candidate;
            dir = dir.getParent();
        }
        throw new IllegalStateException(relative + " not found");
    }
}
