package com.fsp.core.approval;

import java.util.UUID;

/**
 * What the approval framework needs to know about people (ADR-0001 §8.2 step 1): whether a person
 * carries the checker flag, and the name to show in the queue. Each plane answers from its own data.
 */
public interface ApprovalPeople {

    /** Checker flag (docs/checker-flag.md): only flagged persons may resolve approvals. */
    boolean isChecker(UUID personId);

    /** Display name for the queue, or {@code null} when unknown. */
    String username(UUID personId);
}
