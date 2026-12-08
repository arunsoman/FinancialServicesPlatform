package com.fsp.core.plane;

import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Applies events from the other plane, each in its own transaction together with an inbox row keyed
 * by (source plane, event id): a redelivered event is recognised and not applied twice.
 */
@Slf4j
public class PlaneEventReceiver {

    public enum Outcome { APPLIED, DUPLICATE, DEFERRED, IGNORED, FAILED }

    public record Result(long id, Outcome outcome, String detail) {}

    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final String inboxTable;
    private final Map<String, List<PlaneEventHandler>> handlers = new HashMap<>();

    public PlaneEventReceiver(JdbcTemplate jdbc, PlatformTransactionManager txManager, String schema,
                              List<PlaneEventHandler> handlerList) {
        this.jdbc = jdbc;
        this.tx = new TransactionTemplate(txManager);
        this.inboxTable = schema + ".plane_event_inbox";
        for (PlaneEventHandler h : handlerList) {
            for (String name : h.eventNames()) handlers.computeIfAbsent(name, k -> new ArrayList<>()).add(h);
        }
    }

    public List<Result> receive(String sourcePlane, List<PlaneEvent> events) {
        List<Result> out = new ArrayList<>(events.size());
        for (PlaneEvent e : events.stream().sorted((a, b) -> Long.compare(a.id(), b.id())).toList()) {
            out.add(receiveOne(sourcePlane, e));
        }
        return out;
    }

    private Result receiveOne(String sourcePlane, PlaneEvent e) {
        List<PlaneEventHandler> hs = handlers.getOrDefault(e.eventName(), List.of());
        if (hs.isEmpty()) {
            log.warn("plane_event_ignored source={} id={} event={}", sourcePlane, e.id(), e.eventName());
            return new Result(e.id(), Outcome.IGNORED, "no handler");
        }
        try {
            return tx.execute(status -> {
                int fresh = jdbc.update("INSERT INTO " + inboxTable + " (source_plane, event_id, event_name) "
                    + "VALUES (?, ?, ?) ON CONFLICT DO NOTHING", sourcePlane, e.id(), e.eventName());
                if (fresh == 0) return new Result(e.id(), Outcome.DUPLICATE, null);
                for (PlaneEventHandler h : hs) h.handle(e);
                log.info("plane_event_applied source={} id={} event={} aggregate={}",
                    sourcePlane, e.id(), e.eventName(), e.aggregateId());
                return new Result(e.id(), Outcome.APPLIED, null);
            });
        } catch (PlaneEventDeferred d) {
            log.info("plane_event_deferred source={} id={} event={} reason={}",
                sourcePlane, e.id(), e.eventName(), d.getMessage());
            return new Result(e.id(), Outcome.DEFERRED, d.getMessage());
        } catch (RuntimeException ex) {
            log.error("plane_event_failed source={} id={} event={} error={}",
                sourcePlane, e.id(), e.eventName(), ex.toString());
            return new Result(e.id(), Outcome.FAILED, ex.getClass().getSimpleName());
        }
    }
}
