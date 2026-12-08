package com.fsp.core.plane;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.List;

/**
 * {@code fsp.plane.*} — which trust plane this service is and how it reaches the other one
 * (ADR-0001 §2 rules 2–3, §8.2).
 *
 * @param name          {@code engagement} or {@code backoffice}
 * @param schema        the database schema holding this plane's outbox and inbox
 * @param exportEvents  outbox event names this plane sends to the other plane; nothing else leaves
 * @param peerUrl       the other plane's internal base URL; blank = the other plane runs in this
 *                      same process (until the split), so delivery is a direct call
 * @param peerCredential internal credential presented to the other plane
 * @param dispatchDelayMs pause between dispatcher runs
 */
@ConfigurationProperties(prefix = "fsp.plane")
public record PlaneProperties(String name, String schema, List<String> exportEvents, String peerUrl,
                              String peerCredential, Long dispatchDelayMs) {

    public PlaneProperties {
        if (name == null || name.isBlank()) name = "engagement";
        if (schema == null || schema.isBlank()) schema = "engagement";
        if (!schema.matches("[a-z_]+")) throw new IllegalArgumentException("fsp.plane.schema: " + schema);
        exportEvents = exportEvents == null ? List.of() : List.copyOf(exportEvents);
        if (peerUrl == null) peerUrl = "";
        if (peerCredential == null) peerCredential = "";
        if (dispatchDelayMs == null) dispatchDelayMs = 500L;
    }

    public boolean peerInProcess() {
        return peerUrl.isBlank();
    }
}
