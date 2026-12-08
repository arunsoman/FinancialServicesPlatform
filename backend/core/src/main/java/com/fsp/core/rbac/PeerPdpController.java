package com.fsp.core.rbac;

import com.fsp.core.common.Actor;
import com.fsp.core.common.ApiException;
import com.fsp.core.plugin.authz.ActorAssertionService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.UUID;

/**
 * Core's PDP as the Back Office asks it (#21 ADR-0001 §8.2, "Authorization in Phase 3"). AGENTS.md
 * makes core the platform's sole PDP; the Back Office has no RBAC tables of its own, so every
 * permission and on-behalf (Path D) decision it needs is made here, uncached (revocation hits the
 * next call, invariant I7).
 *
 * <p>Reachable only with the peer plane's credential ({@code fsp.plane.inbound-credential}); the
 * gateway's credential does not open {@code /internal/pdp/**} and these routes are never in the
 * public catalog.
 *
 * <p>Act-as is not honoured for the Back Office (ADR-0001 §5.1 act_as_sessions): an {@code ACTING}
 * subject is refused, so a sudo session can never decide money.
 */
@Slf4j
@RestController
public class PeerPdpController {

    public record Subject(String type, UUID personId, String username, UUID activeTenantId, String clientId) {}

    public record Check(Subject actor, String kind, List<String> permissions, UUID tenantId) {}

    public record Delegate(String clientId, UUID tenantId, String assertion) {}

    private final PermissionService permissions;
    private final ActorAssertionService assertions;

    public PeerPdpController(PermissionService permissions, ActorAssertionService assertions) {
        this.permissions = permissions;
        this.assertions = assertions;
    }

    @PostMapping("/internal/pdp/v1/check")
    public Map<String, Object> check(@RequestBody Check in) {
        if (in == null || in.kind() == null || in.tenantId() == null) {
            throw ApiException.badRequest("PDP_INVALID", "kind and tenantId are required");
        }
        List<String> perms = in.permissions() == null ? List.of() : in.permissions();
        Map<String, Object> out = new LinkedHashMap<>();
        try {
            switch (in.kind()) {
                case "require" -> permissions.require(person(in.actor()), single(perms), in.tenantId());
                case "requireAny" -> permissions.requireAny(person(in.actor()), perms, in.tenantId());
                case "requireClient" -> permissions.requireClient(client(in.actor()), single(perms), in.tenantId());
                case "effectiveKeys" -> out.put("keys", new TreeSet<>(permissions.effectiveKeys(person(in.actor()), in.tenantId())));
                case "effectiveKeysForClient" ->
                    out.put("keys", new TreeSet<>(permissions.effectiveKeysForClient(client(in.actor()), in.tenantId())));
                default -> throw ApiException.badRequest("PDP_INVALID", "unknown kind " + in.kind());
            }
            out.put("allow", true);
        } catch (ApiException e) {
            if (e.getStatus().value() != 403) throw e;
            log.info("peer_pdp_denied kind={} code={} permissions={} tenant={}", in.kind(), e.getCode(), perms, in.tenantId());
            out.put("allow", false);
            out.put("code", e.getCode());
            out.put("detail", e.getMessage());
        }
        return out;
    }

    /** Path D for the Back Office: verify a plugin's actor assertion here, where the replay budget lives. */
    @PostMapping("/internal/pdp/v1/delegate")
    public Map<String, Object> delegate(@RequestBody Delegate in) {
        if (in == null || in.clientId() == null || in.tenantId() == null || in.assertion() == null) {
            throw ApiException.badRequest("PDP_INVALID", "clientId, tenantId and assertion are required");
        }
        Actor machine = new Actor(null, null, in.tenantId(), Actor.ActorType.MACHINE, in.clientId());
        Actor d = assertions.delegate(machine, in.assertion());
        if (com.fsp.core.common.RequestCorrelation.actSessionId() != null) {
            throw ApiException.forbidden("ACT_AS_NOT_HONOURED", "The Back Office does not accept act-as sessions");
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("personId", d.personId());
        out.put("username", d.username());
        out.put("tenantId", d.activeTenantId());
        out.put("clientId", d.clientId());
        return out;
    }

    private static String single(List<String> perms) {
        if (perms.size() != 1) throw ApiException.badRequest("PDP_INVALID", "exactly one permission");
        return perms.getFirst();
    }

    private static Actor person(Subject s) {
        if (s == null || s.personId() == null || s.activeTenantId() == null) {
            throw ApiException.badRequest("PDP_INVALID", "a person subject needs personId and activeTenantId");
        }
        Actor.ActorType type = switch (s.type() == null ? "PERSON" : s.type()) {
            case "PERSON" -> Actor.ActorType.PERSON;
            case "DELEGATED" -> Actor.ActorType.DELEGATED;
            case "ACTING" -> throw ApiException.forbidden("ACT_AS_NOT_HONOURED",
                "The Back Office does not accept act-as sessions");
            default -> throw ApiException.badRequest("PDP_INVALID", "unknown subject type " + s.type());
        };
        return new Actor(s.personId(), s.username(), s.activeTenantId(), type, s.clientId());
    }

    private static String client(Subject s) {
        if (s == null || s.clientId() == null || s.clientId().isBlank()) {
            throw ApiException.badRequest("PDP_INVALID", "a client subject needs clientId");
        }
        return s.clientId();
    }
}
