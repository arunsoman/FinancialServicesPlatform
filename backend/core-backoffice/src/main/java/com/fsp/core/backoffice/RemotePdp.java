package com.fsp.core.backoffice;

import com.fsp.core.common.Actor;
import com.fsp.core.common.ActorContextFilter;
import com.fsp.core.common.ApiException;
import com.fsp.core.common.Pdp;
import com.fsp.core.common.RequestCorrelation;
import com.fsp.core.plane.PlaneProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * The Back Office's PDP: it asks core, the platform's sole PDP (AGENTS.md; ADR-0001 §8.2
 * "Authorization in Phase 3"), at {@code POST /internal/pdp/v1/check}, uncached. It also verifies
 * plugins' on-behalf assertions there (Path D), where their replay budget lives.
 *
 * <p>Fail-closed: if core cannot be reached or answers anything unexpected, the request is refused
 * (503 {@code AUTHZ_UNAVAILABLE}), never allowed.
 */
@Slf4j
public class RemotePdp implements Pdp, ActorContextFilter.Delegation {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final RestClient rest;
    private final String credential;

    public RemotePdp(String baseUrl, String credential, int timeoutMs) {
        if (baseUrl == null || baseUrl.isBlank()) {
            throw new IllegalStateException("fsp.pdp.url (or fsp.plane.peer-url) must name core: the Back Office has no PDP of its own");
        }
        SimpleClientHttpRequestFactory f = new SimpleClientHttpRequestFactory();
        f.setConnectTimeout(Duration.ofMillis(timeoutMs));
        f.setReadTimeout(Duration.ofMillis(timeoutMs));
        this.rest = RestClient.builder().baseUrl(baseUrl).requestFactory(f).build();
        this.credential = credential;
    }

    static RemotePdp from(BackOfficeProperties bo, PlaneProperties plane) {
        String url = bo.getPdp().getUrl().isBlank() ? plane.peerUrl() : bo.getPdp().getUrl();
        return new RemotePdp(url, plane.peerCredential(), bo.getPdp().getTimeoutMs());
    }

    @Override
    public Set<String> effectiveKeys(Actor actor, UUID targetTenantId) {
        return keys(ask(actor, "effectiveKeys", List.of(), targetTenantId));
    }

    @Override
    public Set<String> effectiveKeysForClient(String clientId, UUID targetTenantId) {
        return keys(ask(client(clientId), "effectiveKeysForClient", List.of(), targetTenantId));
    }

    @Override
    public void require(Actor actor, String permission, UUID targetTenantId) {
        enforce(ask(actor, "require", List.of(permission), targetTenantId));
    }

    @Override
    public void requireAny(Actor actor, List<String> anyOf, UUID targetTenantId) {
        enforce(ask(actor, "requireAny", anyOf, targetTenantId));
    }

    @Override
    public void requireClient(String clientId, String permission, UUID targetTenantId) {
        enforce(ask(client(clientId), "requireClient", List.of(permission), targetTenantId));
    }

    @Override
    public Actor delegate(Actor machine, String assertion) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("clientId", machine.clientId());
        body.put("tenantId", machine.activeTenantId());
        body.put("assertion", assertion);
        JsonNode r = post("/internal/pdp/v1/delegate", body);
        return new Actor(UUID.fromString(r.path("personId").asString()), r.path("username").asString(null),
            UUID.fromString(r.path("tenantId").asString()), Actor.ActorType.DELEGATED, machine.clientId());
    }

    private JsonNode ask(Actor actor, String kind, List<String> permissions, UUID tenantId) {
        if (actor.type() == Actor.ActorType.ACTING) {
            throw ApiException.forbidden("ACT_AS_NOT_HONOURED", "The Back Office does not accept act-as sessions");
        }
        Map<String, Object> subject = new LinkedHashMap<>();
        subject.put("type", actor.type().name());
        subject.put("personId", actor.personId());
        subject.put("username", actor.username());
        subject.put("activeTenantId", actor.activeTenantId());
        subject.put("clientId", actor.clientId());
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("actor", subject);
        body.put("kind", kind);
        body.put("permissions", permissions);
        body.put("tenantId", tenantId);
        return post("/internal/pdp/v1/check", body);
    }

    private JsonNode post(String path, Map<String, Object> body) {
        try {
            String res = rest.post().uri(path)
                .contentType(MediaType.APPLICATION_JSON)
                .header("X-FSP-Internal-Credential", credential)
                .header("X-Correlation-Id", traceId())
                .body(MAPPER.writeValueAsString(body))
                .retrieve().body(String.class);
            return MAPPER.readTree(res == null ? "{}" : res);
        } catch (RestClientResponseException e) {
            JsonNode p = parse(e.getResponseBodyAsString());
            String code = p.path("code").asString("AUTHZ_UNAVAILABLE");
            int status = e.getStatusCode().value();
            log.warn("remote_pdp_refused path={} status={} code={}", path, status, code);
            if (status == 401 && path.endsWith("/delegate")) throw ApiException.unauthorized(code, "actor assertion rejected");
            if (status == 403) throw ApiException.forbidden(code, p.path("detail").asString("Refused by the PDP"));
            throw unavailable();
        } catch (ApiException e) {
            throw e;
        } catch (RuntimeException e) {
            log.error("remote_pdp_unavailable path={} error={}", path, e.toString());
            throw unavailable();
        }
    }

    private static void enforce(JsonNode r) {
        if (r.path("allow").isBoolean() && r.path("allow").asBoolean()) return;
        if (r.path("allow").isBoolean()) {
            throw ApiException.forbidden(r.path("code").asString("PERMISSION_DENIED"),
                r.path("detail").asString("Permission denied"));
        }
        throw unavailable();
    }

    private static Set<String> keys(JsonNode r) {
        enforce(r);
        Set<String> out = new LinkedHashSet<>();
        r.path("keys").forEach(k -> out.add(k.asString()));
        return out;
    }

    private static Actor client(String clientId) {
        return new Actor(null, null, null, Actor.ActorType.MACHINE, clientId);
    }

    private static JsonNode parse(String s) {
        try {
            return MAPPER.readTree(s == null || s.isBlank() ? "{}" : s);
        } catch (RuntimeException e) {
            return MAPPER.createObjectNode();
        }
    }

    private static String traceId() {
        String c = RequestCorrelation.currentCorrelation();
        return c == null ? UUID.randomUUID().toString() : c.substring(0, Math.max(0, c.indexOf(':') < 0 ? c.length() : c.indexOf(':')));
    }

    private static ApiException unavailable() {
        return new ApiException(org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE, "AUTHZ_UNAVAILABLE",
            "Authorization decision unavailable");
    }
}
