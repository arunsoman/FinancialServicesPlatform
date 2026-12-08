package com.fsp.core.notify;

import com.fsp.core.plane.PlaneEvent;
import com.fsp.core.plane.PlaneEventHandler;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.Set;
import java.util.UUID;

/**
 * Engagement delivers the Back Office's approval notifications (#21 ADR-0001 §8.2 step 2): a money
 * approval waiting for a checker, or no longer waiting. Same inbox entries, same "/approvals" link as
 * Engagement's own approvals; the inbox lists both planes.
 */
@Component
public class MoneyApprovalEvents implements PlaneEventHandler {

    static final String CHECKERS_NEEDED = "MoneyApproval.CheckersNeeded";
    static final String RESOLVED = "MoneyApproval.Resolved";
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final NotificationService notifications;

    public MoneyApprovalEvents(NotificationService notifications) {
        this.notifications = notifications;
    }

    @Override
    public Set<String> eventNames() {
        return Set.of(CHECKERS_NEEDED, RESOLVED);
    }

    @Override
    public void handle(PlaneEvent event) {
        JsonNode p = MAPPER.readTree(event.payload());
        UUID approvalId = UUID.fromString(p.path("approvalId").asString());
        if (RESOLVED.equals(event.eventName())) {
            notifications.resolveApproval(approvalId);
            return;
        }
        notifications.notifyCheckers(UUID.fromString(p.path("tenantId").asString()), p.path("operationType").asString(),
            p.path("checkerPermission").asString(), approvalId, UUID.fromString(p.path("makerPersonId").asString()));
    }
}
