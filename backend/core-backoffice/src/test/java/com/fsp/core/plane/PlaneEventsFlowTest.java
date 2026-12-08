package com.fsp.core.plane;

import com.fsp.core.backoffice.MoneyApprovalNotifier;
import com.fsp.core.backoffice.PersonDirectory;
import com.fsp.core.backoffice.PersonDirectoryProjection;
import com.fsp.core.ledger.BookRepository;
import com.fsp.core.ledger.LedgerService;
import com.fsp.core.ledger.TenantBooksProvisioner;
import com.fsp.core.ledger.TenantRegistryProjection;
import com.fsp.core.testdb.PlaneDatabase;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * #21 Phase 3 (ADR-0001 §8.2): the two planes as separate services, each connected as its own
 * database role, exchanging events only through their outboxes. Real triggers, real dispatchers and
 * receivers, real Postgres. The transport is a direct call standing in for HTTP (same source name, so
 * inbox idempotency is what it is over the wire).
 *
 * <ul>
 *   <li>Engagement ({@code fsp_core_app}) → Back Office ({@code fsp_bo_app}): tenant registry, books,
 *       person directory; arrival order does not matter, redelivery applies nothing twice, stale
 *       events change nothing.</li>
 *   <li>Back Office → Engagement: money-approval notifications.</li>
 * </ul>
 */
class PlaneEventsFlowTest {

    static PlaneDatabase db;
    static JdbcTemplate engagement;   // fsp_core_app
    static JdbcTemplate backOffice;   // fsp_bo_app
    static LedgerService ledger = mock(LedgerService.class);
    static BookRepository books = mock(BookRepository.class);
    static PlaneEventReceiver boReceiver;
    static PlaneEventDispatcher toBackOffice;
    static UUID root;

    @BeforeAll
    static void start() {
        db = PlaneDatabase.migrated();
        engagement = db.as("fsp_core_app");
        backOffice = db.as("fsp_bo_app");
        boReceiver = new PlaneEventReceiver(backOffice, tx(backOffice), "back_office", List.of(
            new TenantRegistryProjection(backOffice, ledger), new TenantBooksProvisioner(backOffice, ledger, books),
            new PersonDirectoryProjection(backOffice)));
        toBackOffice = new PlaneEventDispatcher(engagement, tx(engagement), props("engagement", "engagement",
            List.of("Tenant.StateChanged", "Tenant.ChildCreated", "Person.StateChanged")),
            (source, batch) -> boReceiver.receive(source, batch));
        root = engagement.queryForObject("SELECT id FROM tenants WHERE parent_tenant_id IS NULL LIMIT 1", UUID.class);
        when(books.findByTenantIdOrderByCreatedAtAsc(org.mockito.ArgumentMatchers.any())).thenReturn(List.of());
    }

    @AfterAll
    static void stop() {
        if (db != null) db.close();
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

        engagement.update("UPDATE engagement.outbox_events SET plane_next_attempt_at = now() WHERE plane_delivered_at IS NULL");
        drain();
        verify(ledger).createBook(child, "Acme Ltd Operating Book", "NAD");
        verify(ledger, never()).openBooksForTenant(child);
        assertThat(pendingDeliveries()).isZero();

        // verification turns the tenant ACTIVE on the Engagement plane → the Back Office opens its books
        engagement.update("UPDATE tenants SET status = 'ACTIVE', version = version + 1 WHERE id = ?", child);
        drain();
        assertThat(registry(child)).isEqualTo("ACTIVE");
        verify(ledger).openBooksForTenant(child);
    }

    @Test
    void redeliveryAndStaleEventsChangeNothing() {
        UUID t = UUID.randomUUID();
        insertTenant(t, "PENDING");
        engagement.update("UPDATE tenants SET status = 'SUSPENDED', version = version + 1 WHERE id = ?", t);
        drain();
        assertThat(registry(t)).isEqualTo("SUSPENDED");

        List<PlaneEvent> sent = sentFor(t);
        assertThat(sent).hasSize(2);

        // the same events again, from the same source: recognised, not re-applied
        assertThat(boReceiver.receive("engagement", sent)).extracting(PlaneEventReceiver.Result::outcome)
            .containsOnly(PlaneEventReceiver.Outcome.DUPLICATE);
        // the OLD PENDING state arriving late (e.g. via a different route) does not roll the registry back
        PlaneEvent stale = new PlaneEvent(sent.getFirst().id(), sent.getFirst().aggregateType(), t,
            sent.getFirst().eventName(), sent.getFirst().payload(), null, null);
        assertThat(boReceiver.receive("replay", List.of(stale))).extracting(PlaneEventReceiver.Result::outcome)
            .containsExactly(PlaneEventReceiver.Outcome.APPLIED);
        assertThat(registry(t)).isEqualTo("SUSPENDED");
    }

    @Test
    void unreachablePeerLosesNothing() {
        UUID t = UUID.randomUUID();
        insertTenant(t, "PENDING");
        var down = new PlaneEventDispatcher(engagement, tx(engagement),
            props("engagement", "engagement", List.of("Tenant.StateChanged")),
            (s, b) -> { throw new IllegalStateException("connection refused"); });
        assertThat(down.dispatchOnce()).isZero();
        assertThat(engagement.queryForObject("SELECT plane_last_error FROM engagement.outbox_events "
            + "WHERE aggregate_id = ? AND event_name = 'Tenant.StateChanged'", String.class, t)).isEqualTo("UNREACHABLE");

        engagement.update("UPDATE engagement.outbox_events SET plane_next_attempt_at = now() WHERE plane_delivered_at IS NULL");
        drain();
        assertThat(registry(t)).isEqualTo("PENDING");
    }

    @Test
    void theBackOfficeKnowsPeopleOnlyFromEvents() {
        UUID t = UUID.randomUUID();
        insertTenant(t, "ACTIVE");
        UUID p = UUID.randomUUID();
        engagement.update("INSERT INTO persons (id, tenant_id, username, full_name, password_hash, status) "
            + "VALUES (?, ?, ?, 'Ama Checker', 'x', 'ACTIVE')", p, t, "ama-" + p);
        drain();
        PersonDirectory directory = new PersonDirectory(backOffice);
        assertThat(directory.username(p)).isEqualTo("ama-" + p);
        assertThat(directory.fullName(p)).contains("Ama Checker");
        assertThat(directory.isChecker(p)).isFalse();

        // a password change is not the Back Office's business: no event at all
        long before = sentFor(p).size();
        engagement.update("UPDATE persons SET password_hash = 'y', version = version + 1 WHERE id = ?", p);
        assertThat(sentFor(p)).hasSize((int) before);

        engagement.update("UPDATE persons SET is_checker = true, version = version + 1 WHERE id = ?", p);
        drain();
        assertThat(directory.isChecker(p)).isTrue();

        // the older "not a checker" event replayed late does not take the flag back
        PlaneEvent first = sentFor(p).getFirst();
        assertThat(boReceiver.receive("replay", List.of(first))).extracting(PlaneEventReceiver.Result::outcome)
            .containsExactly(PlaneEventReceiver.Outcome.APPLIED);
        assertThat(directory.isChecker(p)).isTrue();

        // disabled on the Engagement plane → no longer a checker for money
        engagement.update("UPDATE persons SET status = 'DISABLED', version = version + 1 WHERE id = ?", p);
        drain();
        assertThat(directory.isChecker(p)).isFalse();
    }

    @Test
    void theIdpActivatingAPersonStillReachesTheBackOffice() {
        // the IdP has no grant on the outbox; the trigger appends as the schema owner
        UUID t = UUID.randomUUID();
        insertTenant(t, "ACTIVE");
        UUID p = UUID.randomUUID();
        engagement.update("INSERT INTO persons (id, tenant_id, username, full_name, password_hash, status) "
            + "VALUES (?, ?, ?, 'Invited', 'x', 'INVITED')", p, t, "inv-" + p);
        db.as("fsp_idp_app").update("UPDATE engagement.persons SET status = 'ACTIVE', version = version + 1 WHERE id = ?", p);
        drain();
        assertThat(backOffice.queryForObject("SELECT status FROM back_office.person_directory WHERE id = ?", String.class, p))
            .isEqualTo("ACTIVE");
    }

    @Test
    void moneyApprovalNotificationsTravelBackOfficeToEngagement() {
        List<String> delivered = new ArrayList<>();
        PlaneEventHandler inbox = new PlaneEventHandler() {
            @Override public Set<String> eventNames() {
                return Set.of(MoneyApprovalNotifier.CHECKERS_NEEDED, MoneyApprovalNotifier.RESOLVED);
            }
            @Override public void handle(PlaneEvent e) { delivered.add(e.eventName() + ":" + e.aggregateId()); }
        };
        var engagementReceiver = new PlaneEventReceiver(engagement, tx(engagement), "engagement", List.of(inbox));
        var toEngagement = new PlaneEventDispatcher(backOffice, tx(backOffice), props("backoffice", "back_office",
            List.of(MoneyApprovalNotifier.CHECKERS_NEEDED, MoneyApprovalNotifier.RESOLVED)),
            (source, batch) -> engagementReceiver.receive(source, batch));

        UUID approval = UUID.randomUUID();
        backOffice.update("INSERT INTO back_office.outbox_events (aggregate_type, aggregate_id, event_name, payload, correlation_id) "
            + "VALUES ('MoneyApproval', ?, ?, '{}'::jsonb, 't'), ('MoneyApproval', ?, ?, '{}'::jsonb, 't')",
            approval, MoneyApprovalNotifier.CHECKERS_NEEDED, approval, MoneyApprovalNotifier.RESOLVED);
        while (toEngagement.dispatchOnce() > 0) { /* drain */ }

        assertThat(delivered).containsExactly(MoneyApprovalNotifier.CHECKERS_NEEDED + ":" + approval,
            MoneyApprovalNotifier.RESOLVED + ":" + approval);
        assertThat(engagement.queryForObject("SELECT count(*) FROM engagement.plane_event_inbox WHERE source_plane = 'backoffice'",
            Long.class)).isEqualTo(2);
    }

    // ------------------------------------------------------------------ helpers

    static PlaneProperties props(String name, String schema, List<String> exports) {
        return new PlaneProperties(name, schema, exports, "", "", "", null, 500L);
    }

    static DataSourceTransactionManager tx(JdbcTemplate jdbc) {
        return new DataSourceTransactionManager(jdbc.getDataSource());
    }

    static void drain() {
        while (toBackOffice.dispatchOnce() > 0) { /* until nothing more can be delivered now */ }
    }

    static List<PlaneEvent> sentFor(UUID aggregate) {
        return engagement.query("SELECT id, aggregate_type, aggregate_id, event_name, payload::text, correlation_id, created_at "
                + "FROM engagement.outbox_events WHERE aggregate_id = ? ORDER BY id",
            (rs, i) -> new PlaneEvent(rs.getLong(1), rs.getString(2), rs.getObject(3, UUID.class), rs.getString(4),
                rs.getString(5), rs.getString(6), rs.getTimestamp(7).toInstant()), aggregate);
    }

    static void insertTenant(UUID id, String status) {
        engagement.update("INSERT INTO tenants (id, parent_tenant_id, hierarchy_path, depth, type, sub_type, status, legal_name) "
            + "VALUES (?, ?, ?, 1, 'ORGANIZATION', 'CUSTOMER', ?, 'Org')", id, root, "p." + id, status);
    }

    static void outbox(String event, UUID aggregate, String payload) {
        engagement.update("INSERT INTO engagement.outbox_events (aggregate_type, aggregate_id, event_name, payload, correlation_id) "
            + "VALUES ('Tenant', ?, ?, ?::jsonb, 'test')", aggregate, event, payload);
    }

    static String registry(UUID id) {
        return backOffice.queryForList("SELECT status FROM back_office.tenant_registry WHERE id = ?", String.class, id)
            .stream().findFirst().orElse(null);
    }

    static long pendingDeliveries() {
        return engagement.queryForObject("SELECT count(*) FROM engagement.outbox_events WHERE plane_delivered_at IS NULL "
            + "AND event_name IN ('Tenant.StateChanged', 'Tenant.ChildCreated')", Long.class);
    }
}
