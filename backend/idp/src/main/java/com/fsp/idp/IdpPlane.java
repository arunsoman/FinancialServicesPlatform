package com.fsp.idp;

import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Which identity provider this build is (#21 Phase 4, ADR-0001 §8.5). The same IdP code is built
 * twice: {@code idp} (marker {@code engagement}, the customer IdP for org users and customers) and
 * {@code idp-workforce} (marker {@code backoffice}, the staff IdP with mandatory passkeys).
 *
 * <p>The plane comes ONLY from the jar's {@code META-INF/fsp-plane} marker, baked at build time.
 * No property or environment variable can turn a customer build into a staff one, or back.
 */
public enum IdpPlane {
    /** idp-customer: org users and customers; schemas {@code idp_customer} + {@code engagement}. */
    CUSTOMER("engagement", List.of("idp_customer", "engagement"), List.of("fsp_notifications")),
    /** idp-workforce: back-office staff; schema {@code idp_workforce} only; passkey required. */
    WORKFORCE("backoffice", List.of("idp_workforce"), List.of());

    public static final String MARKER = "META-INF/fsp-plane";
    /** Every schema an IdP role could reach; a role may use only its own plane's entries. */
    static final List<String> ALL_SCHEMAS = List.of(
        "idp_customer", "engagement", "fsp_notifications", "idp_workforce", "back_office");

    private final String marker;
    private final List<String> schemas;
    private final List<String> optionalSchemas;

    IdpPlane(String marker, List<String> schemas, List<String> optionalSchemas) {
        this.marker = marker;
        this.schemas = schemas;
        this.optionalSchemas = optionalSchemas;
    }

    public String marker() { return marker; }

    /** Schemas this plane's database role must be able to use. */
    public List<String> schemas() { return schemas; }

    /** Schemas of this plane the role MAY use (the customer IdP's notification hand-off writes
     *  through its own grants); any schema in neither list is refused. */
    public boolean mayUse(String schema) { return schemas.contains(schema) || optionalSchemas.contains(schema); }

    public boolean workforce() { return this == WORKFORCE; }

    private static volatile IdpPlane current;

    /** The plane baked into this build; fails if the marker is missing, doubled or unknown. */
    public static IdpPlane current() {
        IdpPlane p = current;
        if (p == null) {
            p = fromMarkers(IdpPlane.class.getClassLoader());
            current = p;
        }
        return p;
    }

    static IdpPlane fromMarkers(ClassLoader loader) {
        List<String> found = new ArrayList<>();
        try {
            for (URL u : Collections.list(loader.getResources(MARKER))) {
                try (InputStream in = u.openStream()) {
                    found.add(new String(in.readAllBytes(), StandardCharsets.UTF_8).trim());
                }
            }
        } catch (IOException e) {
            throw new IllegalStateException("idp_plane_marker_unreadable", e);
        }
        if (found.size() != 1) {
            throw new IllegalStateException("idp_plane_marker expected exactly one " + MARKER + ", found " + found);
        }
        for (IdpPlane p : values()) {
            if (p.marker.equals(found.get(0))) return p;
        }
        throw new IllegalStateException("idp_plane_marker unknown plane '" + found.get(0) + "'");
    }
}
