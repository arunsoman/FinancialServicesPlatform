package com.fsp.core.plane;

import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;

import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * #21 ADR-0001 §2.6 / §8.2 step 5: a service refuses to start in the wrong trust plane.
 *
 * <p>Checked once at start-up, before any request or scheduled dispatch runs (a failed check fails
 * the Spring context, so nothing is served):
 * <ol>
 *   <li><b>Build plane.</b> The jar carries exactly one {@code META-INF/fsp-plane} marker (also in the
 *       manifest as {@code FSP-Plane}), and it equals {@code fsp.plane.name}. A jar built for one plane
 *       cannot be configured into the other; a classpath holding both planes' code is refused.</li>
 *   <li><b>Database role.</b> Not a superuser, no BYPASSRLS, cannot CREATE in any plane schema
 *       (owners and their members can — migrations run as the owner, never the app), and cannot even
 *       USE the other plane's schemas.</li>
 *   <li><b>Trust.</b> The planes' identity sources today are shared secrets: the gateway hop credential
 *       and the two plane credentials. Each must open exactly one door, so any two that are set must
 *       differ. (The workload certificate joins in Phase 5; the customer IdP issuer in Phase 4.)</li>
 * </ol>
 */
@Slf4j
public final class PlaneGuard {

    public static final String MARKER = "META-INF/fsp-plane";

    /** Schemas each plane may use; everything in {@link #ALL} outside its own set is the other plane's. */
    static final Map<String, List<String>> OWN = Map.of(
        "engagement", List.of("engagement", "idp_customer", "fsp_notifications"),
        "backoffice", List.of("back_office"));
    static final List<String> ALL = List.of("engagement", "idp_customer", "fsp_notifications", "back_office", "idp_workforce");

    private PlaneGuard() {}

    /** The credentials the service holds: gateway → me, me → peer, peer → me. Blank = not configured. */
    public record Credentials(String gateway, String peerOutbound, String peerInbound) {}

    /** Runs every check; throws {@link IllegalStateException} listing every violation. */
    public static void enforce(PlaneProperties plane, JdbcTemplate db, Credentials creds, ClassLoader loader) {
        List<String> violations = new ArrayList<>();
        violations.addAll(buildPlane(plane.name(), markers(loader)));
        violations.addAll(database(plane.name(), db));
        violations.addAll(credentials(creds));
        if (!violations.isEmpty()) {
            violations.forEach(v -> log.error("msg=plane_guard_refused plane={} violation=\"{}\"", plane.name(), v));
            throw new IllegalStateException("plane guard refused start-up of the " + plane.name()
                + " plane: " + String.join("; ", violations));
        }
        log.info("msg=plane_guard_ok plane={}", plane.name());
    }

    static List<String> buildPlane(String configured, List<String> markers) {
        if (markers.isEmpty()) return List.of("no " + MARKER + " on the classpath — this jar was not built for a plane");
        if (markers.size() > 1) return List.of("more than one plane on the classpath " + markers + " — a jar holds one plane");
        String built = markers.getFirst();
        return built.equals(configured) ? List.of()
            : List.of("jar built for the " + built + " plane but configured as fsp.plane.name=" + configured);
    }

    static List<String> markers(ClassLoader loader) {
        List<String> out = new ArrayList<>();
        try {
            for (URL u : Collections.list(loader.getResources(MARKER))) {
                try (InputStream in = u.openStream()) {
                    out.add(new String(in.readAllBytes(), StandardCharsets.UTF_8).trim());
                }
            }
        } catch (IOException e) {
            throw new IllegalStateException("cannot read " + MARKER, e);
        }
        return out;
    }

    static List<String> database(String planeName, JdbcTemplate db) {
        List<String> v = new ArrayList<>();
        Map<String, Object> role = db.queryForMap(
            "select current_user as name, rolsuper, rolbypassrls from pg_roles where rolname = current_user");
        String name = String.valueOf(role.get("name"));
        if (Boolean.TRUE.equals(role.get("rolsuper"))) v.add("database role " + name + " is a superuser");
        if (Boolean.TRUE.equals(role.get("rolbypassrls"))) v.add("database role " + name + " bypasses row-level security");
        String[] all = ALL.toArray(String[]::new);
        List<String> creates = db.queryForList(
            "select nspname from pg_namespace where nspname = any(?) and has_schema_privilege(nspname, 'CREATE') order by 1",
            String.class, (Object) all);
        if (!creates.isEmpty()) v.add("database role " + name + " can create objects in " + creates + " (an owner, not an app role)");
        List<String> own = OWN.get(planeName);
        List<String> foreign = ALL.stream().filter(s -> !own.contains(s)).toList();
        List<String> reaches = db.queryForList(
            "select nspname from pg_namespace where nspname = any(?) and has_schema_privilege(nspname, 'USAGE') order by 1",
            String.class, (Object) foreign.toArray(String[]::new));
        if (!reaches.isEmpty()) v.add("database role " + name + " can use the other plane's schemas " + reaches);
        return v;
    }

    static List<String> credentials(Credentials c) {
        List<String> v = new ArrayList<>();
        String[][] pairs = {
            {"gateway", c.gateway(), "outbound peer", c.peerOutbound()},
            {"gateway", c.gateway(), "inbound peer", c.peerInbound()},
            {"outbound peer", c.peerOutbound(), "inbound peer", c.peerInbound()},
        };
        for (String[] p : pairs) {
            if (!blank(p[1]) && Objects.equals(p[1], p[3])) {
                v.add("the " + p[0] + " credential equals the " + p[2] + " credential — one secret would open two doors");
            }
        }
        return v;
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }
}
