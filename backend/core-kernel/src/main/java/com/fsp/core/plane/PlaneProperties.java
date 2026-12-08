package com.fsp.core.plane;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.List;

/**
 * {@code fsp.plane.*} — which trust plane this service is and how it reaches the other one
 * (ADR-0001 §2 rules 2–3, §8.2).
 *
 * @param name               {@code engagement} or {@code backoffice}
 * @param schema             the database schema holding this plane's outbox and inbox
 * @param exportEvents       outbox event names this plane sends to the other plane; nothing else leaves
 * @param peerUrl            the other plane's internal base URL; blank = not configured, events wait
 *                           in the outbox (retried with back-off) until it is
 * @param peerCredential     what this plane presents to the other plane (the peer's inbound credential)
 * @param inboundCredential  what the other plane must present here. It opens ONLY the peer paths
 *                           ({@link #PEER_PATHS}), never the gateway's /v1 or other /internal routes.
 * @param apiBase            where this plane serves the kernel's own business routes (approvals,
 *                           audit): {@code /v1} for Engagement, {@code /v1/backoffice} for the Back Office
 * @param dispatchDelayMs    pause between dispatcher runs
 */
@ConfigurationProperties(prefix = "fsp.plane")
public record PlaneProperties(String name, String schema, List<String> exportEvents, String peerUrl,
                              String peerCredential, String inboundCredential, String apiBase,
                              Long dispatchDelayMs) {

    /** Internal routes one plane calls on the other: event delivery and (Engagement only) the PDP. */
    public static final List<String> PEER_PATHS = List.of("/internal/v1/plane-events", "/internal/pdp/");

    public PlaneProperties {
        if (name == null || name.isBlank()) name = "engagement";
        if (!name.equals("engagement") && !name.equals("backoffice")) {
            throw new IllegalArgumentException("fsp.plane.name must be engagement or backoffice: " + name);
        }
        if (schema == null || schema.isBlank()) schema = "engagement";
        if (!schema.matches("[a-z_]+")) throw new IllegalArgumentException("fsp.plane.schema: " + schema);
        exportEvents = exportEvents == null ? List.of() : List.copyOf(exportEvents);
        if (peerUrl == null) peerUrl = "";
        if (peerCredential == null) peerCredential = "";
        if (inboundCredential == null) inboundCredential = "";
        if (apiBase == null || apiBase.isBlank()) apiBase = "/v1";
        if (dispatchDelayMs == null) dispatchDelayMs = 500L;
    }

    public boolean peerConfigured() {
        return !peerUrl.isBlank();
    }

    public static boolean isPeerPath(String path) {
        return PEER_PATHS.stream().anyMatch(path::startsWith);
    }
}
