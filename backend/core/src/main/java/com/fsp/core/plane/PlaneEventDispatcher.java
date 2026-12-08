package com.fsp.core.plane;

import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Timestamp;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Sends this plane's exported outbox events to the other plane (ADR-0001 §8.2 step 2). Delivery is
 * at least once and never inside a database transaction (AGENTS.md §2d):
 * <ol>
 *   <li>a short transaction leases a batch ({@code FOR UPDATE SKIP LOCKED}, so several instances
 *       never send the same row at once);</li>
 *   <li>the batch is delivered with no transaction open;</li>
 *   <li>a short transaction records each outcome — delivered, or back-off for a retry.</li>
 * </ol>
 * Tracks delivery in its own columns: {@code published_at} belongs to the plugin event feed.
 */
@Slf4j
public class PlaneEventDispatcher {

    static final Duration LEASE = Duration.ofSeconds(30);
    static final Duration MAX_BACKOFF = Duration.ofMinutes(5);
    static final int BATCH = 50;

    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final PlaneProperties props;
    private final PlaneEventTransport transport;
    private final String outbox;

    public PlaneEventDispatcher(JdbcTemplate jdbc, PlatformTransactionManager txManager, PlaneProperties props,
                                PlaneEventTransport transport) {
        this.jdbc = jdbc;
        this.tx = new TransactionTemplate(txManager);
        this.props = props;
        this.transport = transport;
        this.outbox = props.schema() + ".outbox_events";
    }

    /** One run: lease, deliver, record. Returns the number of events delivered (applied, duplicate or ignored). */
    public int dispatchOnce() {
        if (props.exportEvents().isEmpty()) return 0;
        List<PlaneEvent> batch = lease();
        if (batch.isEmpty()) return 0;

        Map<Long, PlaneEventReceiver.Result> results = new HashMap<>();
        try {
            for (PlaneEventReceiver.Result r : transport.deliver(props.name(), batch)) results.put(r.id(), r);
        } catch (RuntimeException e) {
            log.warn("plane_dispatch_unreachable plane={} batch={} error={}", props.name(), batch.size(), e.toString());
        }

        int delivered = 0;
        for (PlaneEvent e : batch) {
            PlaneEventReceiver.Result r = results.get(e.id());
            boolean done = r != null && switch (r.outcome()) {
                case APPLIED, DUPLICATE, IGNORED -> true;
                case DEFERRED, FAILED -> false;
            };
            if (done) delivered++;
            record(e.id(), done, r == null ? "UNREACHABLE" : r.outcome() + (r.detail() == null ? "" : ": " + r.detail()));
        }
        return delivered;
    }

    private List<PlaneEvent> lease() {
        return tx.execute(status -> jdbc.query(
            "UPDATE " + outbox + " o SET plane_next_attempt_at = now() + make_interval(secs => ?) "
                + "WHERE o.id IN (SELECT id FROM " + outbox
                + "  WHERE plane_delivered_at IS NULL AND event_name = ANY (?) "
                + "    AND (plane_next_attempt_at IS NULL OR plane_next_attempt_at <= now()) "
                + "  ORDER BY id LIMIT ? FOR UPDATE SKIP LOCKED) "
                + "RETURNING o.id, o.aggregate_type, o.aggregate_id, o.event_name, o.payload::text, o.correlation_id, o.created_at",
            (rs, i) -> new PlaneEvent(rs.getLong(1), rs.getString(2), rs.getObject(3, UUID.class), rs.getString(4),
                rs.getString(5), rs.getString(6), rs.getTimestamp(7).toInstant()),
            (double) LEASE.toSeconds(), props.exportEvents().toArray(String[]::new), BATCH))
            .stream().sorted((a, b) -> Long.compare(a.id(), b.id())).toList();
    }

    private void record(long id, boolean delivered, String outcome) {
        tx.executeWithoutResult(status -> {
            if (delivered) {
                jdbc.update("UPDATE " + outbox + " SET plane_delivered_at = now(), plane_last_error = NULL WHERE id = ?", id);
            } else {
                Integer attempts = jdbc.queryForObject(
                    "UPDATE " + outbox + " SET plane_attempts = plane_attempts + 1 WHERE id = ? RETURNING plane_attempts",
                    Integer.class, id);
                long backoff = Math.min(MAX_BACKOFF.toSeconds(), 1L << Math.min(attempts == null ? 1 : attempts, 16));
                jdbc.update("UPDATE " + outbox + " SET plane_next_attempt_at = ?, plane_last_error = ? WHERE id = ?",
                    Timestamp.from(java.time.Instant.now().plusSeconds(backoff)), outcome, id);
                log.info("plane_dispatch_retry plane={} id={} attempts={} backoffSeconds={} outcome={}",
                    props.name(), id, attempts, backoff, outcome);
            }
        });
    }
}
