package com.fsp.core.notify;

import com.fsp.core.approval.ApprovalNotifier;
import org.springframework.stereotype.Component;

import java.util.UUID;

/** Engagement delivers approval notifications itself: straight into the checkers' inboxes. */
@Component
public class ApprovalNotifications implements ApprovalNotifier {

    private final NotificationService notifications;

    public ApprovalNotifications(NotificationService notifications) {
        this.notifications = notifications;
    }

    @Override
    public void checkersNeeded(UUID tenantId, String operationType, String checkerPermission,
                               UUID approvalId, UUID makerPersonId) {
        notifications.notifyCheckers(tenantId, operationType, checkerPermission, approvalId, makerPersonId);
    }

    @Override
    public void resolved(UUID approvalId) {
        notifications.resolveApproval(approvalId);
    }
}
