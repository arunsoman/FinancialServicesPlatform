package com.fsp.core.plane;

import com.fsp.core.database.LeastPrivilegeRolesTest;
import com.fsp.core.ledger.BookRepository;
import com.fsp.core.ledger.LedgerService;
import com.fsp.core.ledger.TenantBooksProvisioner;
import com.fsp.core.ledger.TenantRegistryProjection;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.MountableFile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * #21 Phase 3 step 2 (ADR-0001 §8.2): a tenant change made on the Engagement plane reaches the Back
 * Office only through Engagement's outbox — real trigger, real dispatcher and receiver, real Postgres
 * as the runtime role. Arrival order does not matter, redelivery applies nothing twice, a stale event
 * changes nothing, and activation opens the books.
 */
class PlaneEventsFlowTest {

    static PostgreSQLContainer pg;
    static JdbcTemplate jdbc;
    static LedgerService ledger = mock(LedgerService.class);
    static BookRepository books = mock(BookRepository.class);
    static PlaneEventReceiver receiver;
    static PlaneEventDispatcher dispatcher;
    static UUID root;

    @BeforeAll
    static void start() throws Exception {
        assumeTrue(DockerClientFactory.instance().isDockerAvailable(), "Docker is required");
        pg = new PostgreSQLContainer("postgres:17-alpine").withDatabaseName("fsp").withUsername("fsp").withPassword("fsp")
            .withCopyFileToContainer(MountableFile.forHostPath(LeastPrivilegeRolesTest.rolesScript()),
                "/opt/fsp/db/fsp-platform-roles.sql");
        pg.start();
        var r = pg.execInContainer("psql", "-v", "ON_ERROR_STOP=1", "-q", "-U", "fsp", "-d", "fsp",
            "-v", "core_owner_pw=owner-pw", "-v", "core_app_pw=core-pw", "-v", "idp_app_pw=idp-pw",
            "-f", "/opt/fsp/db/fsp-platform-roles.sql");
        assertThat(r.getExitCode()).as(r.getStderr()).isZero();
        String url = pg.getJdbcUrl();
        Flyway.configure().dataSource(url, "fsp_core_owner", "owner-pw").defaultSchema("public")
            .locations("classpath:db/migration", "classpath:db/seed/system")
            .placeholders(Map.of("fspBootstrapPassword", "test-bootstrap")).load().migrate();

        var ds = new DriverManagerDataSource(url, "fsp_core_app", "core-pw");   // core's runtime role
        jdbc = new JdbcTemplate(ds);
        var txm = new DataSourceTransactionManager(ds);
        receiver = new PlaneEventReceiver(jdbc, txm, "back_office", List.of(
            new TenantRegistryProjection(jdbc, ledger), new TenantBooksProvisioner(jdbc, ledger, books)));
        var props = new PlaneProperties("engagement", "engagement",
            List.of("Tenant.StateChanged", "Tenant.ChildCreated"), "", "", 500L);
        dispatcher = new PlaneEventDispatcher(jdbc, txm, props, (source, batch) -> receiver.receive(source, batch));
        root = jdbc.queryForObject("SELECT id FROM tenants WHERE parent_tenant_id IS NULL LIMIT 1", UUID.class);
        when(books.findByTenantIdOrderByCreatedAtAsc(org.mockito.ArgumentMatchers.any())).thenReturn(List.of());
    }

    @AfterAll
    static void stop() {
        if (pg != null) pg.stop();
    }

    @Test
    void onboardedOrganisationReachesTheBackOfficeWhateverTheArrivalOrder() {
        UUID child = UUID.randomUUID();
        // Tenant.ChildCreated written BEFORE the tenant row exists: it arrives first and must wait
        outbox("Tenant.ChildCreated", child, "{\"tenantId\":\"" + child + "\",\"legalName\":\"Acme Ltd\"}");
        insertTenant(child, "PENDING");

        drain();
        assertThat(registry(child)).isEqualTo("PENDING");
        assertThat(pendingDeliveries()).as("the deferred event is waiting for its retry").isEqualTo(1);

        jdbc.update("UPDATE engagement.outbox_events SET plane_next_attempt_at = now() WHERE plane_delivered_at IS NULL");
        drain();
        verify(ledger).createBook(child, "Acme Ltd Operating Book", "NAD");
        verify(ledger, never()).openBooksForTenant(child);
        assertThat(pendingDeliveries()).isZero();

        // verification turns the tenant ACTIVE on the Engagement plane → the Back Office opens its books
        jdbc.update("UPDATE tenants SET status = 'ACTIVE', version = version + 1 WHERE id = ?", child);
        drain();
        assertThat(registry(child)).isEqualTo("ACTIVE");
        verify(ledger).openBooksForTenant(child);
    }

    @Test
    void redeliveryAndStaleEventsChangeNothing() {
        UUID t = UUID.randomUUID();
        insertTenant(t, "PENDING");
        jdbc.update("UPDATE tenants SET status = 'SUSPENDED', version = version + 1 WHERE id = ?", t);
        drain();
        assertThat(registry(t)).isEqualTo("SUSPENDED");

        List<PlaneEvent> sent = jdbc.query("SELECT id, aggregate_type, aggregate_id, event_name, payload::text, correlation_id, created_at "
                + "FROM engagement.outbox_events WHERE aggregate_id = ? ORDER BY id",
            (rs, i) -> new PlaneEvent(rs.getLong(1), rs.getString(2), rs.getObject(3, UUID.class), rs.getString(4),
                rs.getString(5), rs.getString(6), rs.getTimestamp(7).toInstant()), t);
        assertThat(sent).hasSize(2);

        // the same events again, from the same source: recognised, not re-applied
        assertThat(receiver.receive("engagement", sent)).extracting(PlaneEventReceiver.Result::outcome)
            .containsOnly(PlaneEventReceiver.Outcome.DUPLICATE);
        // the OLD PENDING state arriving late (e.g. via a different route) does not roll the registry back
        PlaneEvent stale = new PlaneEvent(sent.getFirst().id(), sent.getFirst().aggregateType(), t,
            sent.getFirst().eventName(), sent.getFirst().payload(), null, null);
        assertThat(receiver.receive("replay", List.of(stale))).extracting(PlaneEventReceiver.Result::outcome)
            .containsExactly(PlaneEventReceiver.Outcome.APPLIED);
        assertThat(registry(t)).isEqualTo("SUSPENDED");
    }

    @Test
    void unreachablePeerLosesNothing() {
        UUID t = UUID.randomUUID();
        insertTenant(t, "PENDING");
        var props = new PlaneProperties("engagement", "engagement", List.of("Tenant.StateChanged"), "", "", 500L);
        var down = new PlaneEventDispatcher(jdbc, new DataSourceTransactionManager(jdbc.getDataSource()), props,
            (s, b) -> { throw new IllegalStateException("connection refused"); });
        assertThat(down.dispatchOnce()).isZero();
        assertThat(jdbc.queryForObject("SELECT plane_last_error FROM engagement.outbox_events "
            + "WHERE aggregate_id = ? AND event_name = 'Tenant.StateChanged'", String.class, t)).isEqualTo("UNREACHABLE");

        jdbc.update("UPDATE engagement.outbox_events SET plane_next_attempt_at = now() WHERE plane_delivered_at IS NULL");
        drain();
        assertThat(registry(t)).isEqualTo("PENDING");
    }

    // ------------------------------------------------------------------ helpers

    static void drain() {
        while (dispatcher.dispatchOnce() > 0) { /* until nothing more can be delivered now */ }
    }

    static void insertTenant(UUID id, String status) {
        jdbc.update("INSERT INTO tenants (id, parent_tenant_id, hierarchy_path, depth, type, sub_type, status, legal_name) "
            + "VALUES (?, ?, ?, 1, 'ORGANIZATION', 'CUSTOMER', ?, 'Org')", id, root, "p." + id, status);
    }

    static void outbox(String event, UUID aggregate, String payload) {
        jdbc.update("INSERT INTO engagement.outbox_events (aggregate_type, aggregate_id, event_name, payload, correlation_id) "
            + "VALUES ('Tenant', ?, ?, ?::jsonb, 'test')", aggregate, event, payload);
    }

    static String registry(UUID id) {
        return jdbc.queryForList("SELECT status FROM back_office.tenant_registry WHERE id = ?", String.class, id)
            .stream().findFirst().orElse(null);
    }

    static long pendingDeliveries() {
        return jdbc.queryForObject("SELECT count(*) FROM engagement.outbox_events WHERE plane_delivered_at IS NULL "
            + "AND event_name IN ('Tenant.StateChanged', 'Tenant.ChildCreated')", Long.class);
    }
}
