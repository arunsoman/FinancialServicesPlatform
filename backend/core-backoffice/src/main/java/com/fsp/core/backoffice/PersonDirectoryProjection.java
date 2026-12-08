package com.fsp.core.backoffice;

import com.fsp.core.plane.PlaneEvent;
import com.fsp.core.plane.PlaneEventHandler;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.Set;
import java.util.UUID;

/**
 * Applies {@code Person.StateChanged} (V47 trigger on engagement.persons) to
 * {@code back_office.person_directory}. Order-safe by outbox event id: a person's row lock serialises
 * their updates, so a later change always has a larger id; an older event is ignored. A deleted
 * person stays in the directory as DELETED, because approvals and audit still name them.
 */
@Slf4j
@Component
public class PersonDirectoryProjection implements PlaneEventHandler {

    static final String STATE_CHANGED = "Person.StateChanged";
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final JdbcTemplate jdbc;

    public PersonDirectoryProjection(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Set<String> eventNames() {
        return Set.of(STATE_CHANGED);
    }

    @Override
    public void handle(PlaneEvent event) {
        JsonNode p = MAPPER.readTree(event.payload());
        UUID id = UUID.fromString(p.path("personId").asString());
        boolean deleted = "DELETE".equals(p.path("op").asString());
        int changed = jdbc.update("""
            INSERT INTO back_office.person_directory AS d
                   (id, tenant_id, username, full_name, is_checker, status, source_event, projected_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, now())
            ON CONFLICT (id) DO UPDATE
               SET tenant_id = EXCLUDED.tenant_id, username = EXCLUDED.username, full_name = EXCLUDED.full_name,
                   is_checker = EXCLUDED.is_checker, status = EXCLUDED.status,
                   source_event = EXCLUDED.source_event, projected_at = now()
             WHERE d.source_event < EXCLUDED.source_event""",
            id, UUID.fromString(p.path("tenantId").asString()), p.path("username").asString(),
            p.path("fullName").isNull() ? null : p.path("fullName").asString(),
            !deleted && p.path("isChecker").asBoolean(false),
            deleted ? "DELETED" : p.path("status").asString(), event.id());
        if (changed == 0) {
            log.info("person_directory_stale_event_ignored personId={} event={}", id, event.id());
        } else {
            log.debug("person_directory_projected personId={} event={}", id, event.id());
        }
    }
}
