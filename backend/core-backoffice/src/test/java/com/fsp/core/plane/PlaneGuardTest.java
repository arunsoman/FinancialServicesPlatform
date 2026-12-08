package com.fsp.core.plane;

import com.fsp.core.testdb.PlaneDatabase;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * #21 Phase 3.5 — the plane guard against real roles on a migrated database: each plane starts with
 * its own role, and refuses the other plane's role, an owner, a superuser, a mismatched build, and
 * a credential that would open two doors.
 */
class PlaneGuardTest {

    static PlaneDatabase db;

    @BeforeAll
    static void start() {
        db = PlaneDatabase.migrated();
    }

    @AfterAll
    static void stop() {
        if (db != null) db.close();
    }

    static PlaneProperties plane(String name) {
        return new PlaneProperties(name, name.equals("backoffice") ? "back_office" : "engagement", List.of(),
            null, "out-" + name, "in-" + name, null, null);
    }

    static PlaneGuard.Credentials creds(String name) {
        return new PlaneGuard.Credentials("gw-" + name, "out-" + name, "in-" + name);
    }

    /** A class loader that serves exactly the given plane markers. */
    static ClassLoader built(String... planes) throws Exception {
        java.nio.file.Path root = java.nio.file.Files.createTempDirectory("plane");
        List<java.net.URL> urls = new java.util.ArrayList<>();
        for (int i = 0; i < planes.length; i++) {
            java.nio.file.Path dir = root.resolve("cp" + i);
            java.nio.file.Files.createDirectories(dir.resolve("META-INF"));
            java.nio.file.Files.writeString(dir.resolve(PlaneGuard.MARKER), planes[i] + "\n");
            urls.add(dir.toUri().toURL());
        }
        return new java.net.URLClassLoader(urls.toArray(java.net.URL[]::new), null);
    }

    @Test
    void eachPlaneStartsWithItsOwnRole() throws Exception {
        assertThatCode(() -> PlaneGuard.enforce(plane("engagement"), db.as("fsp_core_app"), creds("e"), built("engagement")))
            .doesNotThrowAnyException();
        assertThatCode(() -> PlaneGuard.enforce(plane("backoffice"), db.as("fsp_bo_app"), creds("b"), built("backoffice")))
            .doesNotThrowAnyException();
    }

    @Test
    void theOtherPlanesRoleIsRefused() throws Exception {
        assertThatThrownBy(() -> PlaneGuard.enforce(plane("backoffice"), db.as("fsp_core_app"), creds("b"), built("backoffice")))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("can use the other plane's schemas [engagement, fsp_notifications, idp_customer]");
        assertThatThrownBy(() -> PlaneGuard.enforce(plane("engagement"), db.as("fsp_bo_app"), creds("e"), built("engagement")))
            .hasMessageContaining("can use the other plane's schemas [back_office]");
    }

    @Test
    void anOwnerOrSuperuserIsRefused() throws Exception {
        assertThatThrownBy(() -> PlaneGuard.enforce(plane("engagement"), db.as("fsp_core_owner"), creds("e"), built("engagement")))
            .hasMessageContaining("can create objects in");
        JdbcTemplate superuser = new JdbcTemplate(new DriverManagerDataSource(db.jdbcUrl(), "fsp", "fsp"));
        assertThatThrownBy(() -> PlaneGuard.enforce(plane("backoffice"), superuser, creds("b"), built("backoffice")))
            .hasMessageContaining("is a superuser");
    }

    @Test
    void theBuildDecidesThePlane() throws Exception {
        assertThatThrownBy(() -> PlaneGuard.enforce(plane("engagement"), db.as("fsp_core_app"), creds("e"), built("backoffice")))
            .hasMessageContaining("jar built for the backoffice plane but configured as fsp.plane.name=engagement");
        assertThatThrownBy(() -> PlaneGuard.enforce(plane("engagement"), db.as("fsp_core_app"), creds("e"), built()))
            .hasMessageContaining("was not built for a plane");
        assertThatThrownBy(() -> PlaneGuard.enforce(plane("engagement"), db.as("fsp_core_app"), creds("e"), built("engagement", "backoffice")))
            .hasMessageContaining("more than one plane on the classpath");
    }

    @Test
    void oneSecretMayOpenOnlyOneDoor() {
        assertThat(PlaneGuard.credentials(new PlaneGuard.Credentials("same", "same", "in")))
            .containsExactly("the gateway credential equals the outbound peer credential — one secret would open two doors");
        assertThat(PlaneGuard.credentials(new PlaneGuard.Credentials("gw", "same", "same"))).hasSize(1);
        assertThat(PlaneGuard.credentials(new PlaneGuard.Credentials("", "", "in"))).isEmpty(); // unset ≠ equal
    }
}
