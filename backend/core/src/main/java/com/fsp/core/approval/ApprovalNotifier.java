package com.fsp.core.approval;

import java.util.UUID;

/**
 * Tells the people who can act on an approval (ADR-0001 §8.2 step 1). Notifications are an
 * Engagement concern: the Engagement plane writes them directly, the Back Office publishes an
 * event and lets Engagement deliver it. Both calls run inside the approval's transaction.
 */
public interface ApprovalNotifier {

    /** A request is waiting: point every holder of {@code checkerPermission} at it. */
    void checkersNeeded(UUID tenantId, String operationType, String checkerPermission,
                        UUID approvalId, UUID makerPersonId);

    /** Nobody needs to act any more: take it out of every checker's pending inbox. */
    void resolved(UUID approvalId);
}
