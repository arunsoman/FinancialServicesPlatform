package com.fsp.core.common;

import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * The policy decision point as the platform kernel sees it (ADR-0001 §8.2 step 1).
 *
 * <p>Kernel code (operation interceptor, audit, approval framework) asks this interface and never a
 * plane's own permission tables. The Engagement plane answers from its RBAC data
 * ({@code PermissionService}); the Back Office answers by asking core's PDP, the platform's sole
 * PDP (AGENTS.md), exactly as PSP and EMI do.
 */
public interface Pdp {

    /** Effective permission keys of a person relative to a target tenant (subtree- and act-as-aware). */
    Set<String> effectiveKeys(Actor actor, UUID targetTenantId);

    /** Effective permission keys of a machine client relative to a target tenant. */
    Set<String> effectiveKeysForClient(String clientId, UUID targetTenantId);

    /** 403 {@code PERMISSION_DENIED} unless the person holds the permission at the target tenant. */
    void require(Actor actor, String permission, UUID targetTenantId);

    /** 403 unless the person holds at least one of the permissions at the target tenant. */
    void requireAny(Actor actor, List<String> anyOf, UUID targetTenantId);

    /** 403 unless the machine client holds the permission at the target tenant. */
    void requireClient(String clientId, String permission, UUID targetTenantId);

    /** Four-eyes at person_id (AGENTS.md §2): the maker can never check their own request. */
    default void requireDistinctPerson(Actor checker, UUID makerId) {
        if (checker.personId() != null && checker.personId().equals(makerId)) {
            throw ApiException.forbidden("MAKER_CANNOT_APPROVE",
                "The person who submitted this operation cannot approve it (four-eyes at person_id)");
        }
    }
}
