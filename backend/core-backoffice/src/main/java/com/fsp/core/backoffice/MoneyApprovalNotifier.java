package com.fsp.core.backoffice;

import com.fsp.core.approval.ApprovalNotifier;
import com.fsp.core.outbox.OutboxService;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Notifications are an Engagement concern (ADR-0001 §8.2 step 2): the Back Office writes an event to
 * its own outbox, in the approval's transaction, and Engagement delivers it to the checkers' inboxes
 * when it arrives. The event carries ids only: no amounts, no payees.
 */
@Component
public class MoneyApprovalNotifier implements ApprovalNotifier {

    public static final String CHECKERS_NEEDED = "MoneyApproval.CheckersNeeded";
    public static final String RESOLVED = "MoneyApproval.Resolved";
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final OutboxService outbox;

    public MoneyApprovalNotifier(OutboxService outbox) {
        this.outbox = outbox;
    }

    @Override
    public void checkersNeeded(UUID tenantId, String operationType, String checkerPermission,
                               UUID approvalId, UUID makerPersonId) {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("approvalId", approvalId);
        p.put("tenantId", tenantId);
        p.put("operationType", operationType);
        p.put("checkerPermission", checkerPermission);
        p.put("makerPersonId", makerPersonId);
        outbox.record("MoneyApproval", approvalId, CHECKERS_NEEDED, MAPPER.writeValueAsString(p));
    }

    @Override
    public void resolved(UUID approvalId) {
        outbox.record("MoneyApproval", approvalId, RESOLVED, MAPPER.writeValueAsString(Map.of("approvalId", approvalId)));
    }
}
