package com.fsp.idp;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Start-up guard for the two IdP builds (#21 Phase 4, ADR-0001 §2.6). Runs after every bean is
 * built and before the web server opens its port. Any violation stops the process:
 * <ul>
 *   <li>the jar carries exactly one plane marker ({@link IdpPlane#current()});</li>
 *   <li>the database role is not a superuser, has no BYPASSRLS and cannot CREATE in any schema
 *       (owners and their members are refused);</li>
 *   <li>the role can use its own plane's schemas and none of the others: the staff IdP cannot
 *       see {@code idp_customer} or {@code engagement}, the customer IdP cannot see
 *       {@code idp_workforce} or {@code back_office};</li>
 *   <li>the configured issuer differs between planes: the staff IdP never signs as the customer
 *       issuer.</li>
 * </ul>
 */
@Component
public class IdpPlaneGuard implements SmartInitializingSingleton {

    private static final Logger log = LoggerFactory.getLogger(IdpPlaneGuard.class);
    /** The customer IdP's default issuer; the staff IdP must never use it. */
    static final String CUSTOMER_DEFAULT_ISSUER = "https://idp.fsp.local";

    private final JdbcTemplate jdbc;
    private final IdpProperties props;

    public IdpPlaneGuard(JdbcTemplate jdbc, IdpProperties props) {
        this.jdbc = jdbc;
        this.props = props;
    }

    @Override
    public void afterSingletonsInstantiated() {
        IdpPlane plane = IdpPlane.current();
        List<String> violations = check(plane, jdbc, props.getIssuer());
        if (!violations.isEmpty()) {
            log.error("idp_plane_guard_refused plane={} violations=\"{}\"", plane, String.join("; ", violations));
            throw new IllegalStateException("idp plane guard refused start-up: " + violations);
        }
        log.info("idp_plane_guard_ok plane={} issuer={}", plane, props.getIssuer());
    }

    static List<String> check(IdpPlane plane, JdbcTemplate jdbc, String issuer) {
        List<String> out = new ArrayList<>();
        Map<String, Object> role = jdbc.queryForMap(
            "SELECT current_user AS name, rolsuper, rolbypassrls FROM pg_roles WHERE rolname = current_user");
        if (Boolean.TRUE.equals(role.get("rolsuper"))) out.add("role " + role.get("name") + " is a superuser");
        if (Boolean.TRUE.equals(role.get("rolbypassrls"))) out.add("role " + role.get("name") + " has BYPASSRLS");
        for (String schema : IdpPlane.ALL_SCHEMAS) {
            Boolean exists = jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM pg_namespace WHERE nspname = ?)", Boolean.class, schema);
            if (!Boolean.TRUE.equals(exists)) {
                if (plane.schemas().contains(schema)) out.add("own schema " + schema + " is missing");
                continue;
            }
            boolean usage = Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT has_schema_privilege(?, 'USAGE')", Boolean.class, schema));
            boolean create = Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT has_schema_privilege(?, 'CREATE')", Boolean.class, schema));
            if (create) out.add("role can CREATE in " + schema + " (owner or member of the owner)");
            if (usage && !plane.mayUse(schema)) out.add("role can use the other plane's schema " + schema);
            if (!usage && plane.schemas().contains(schema)) out.add("role cannot use its own schema " + schema);
        }
        if (plane.workforce() && (issuer == null || issuer.isBlank() || CUSTOMER_DEFAULT_ISSUER.equals(issuer))) {
            out.add("staff IdP must have its own issuer, not '" + issuer + "'");
        }
        return out;
    }
}
