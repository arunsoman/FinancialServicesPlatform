package com.fsp.core.ledger;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import com.fsp.core.plane.PlaneEvent;
import com.fsp.core.plane.PlaneEventHandler;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.Set;
import java.util.UUID;

/**
 * Back Office: keeps {@code back_office.tenant_registry} — its own view of tenants — from the
 * Engagement plane's {@code Tenant.StateChanged} events (ADR-0001 §5.1, §8.2). Order-safe: an event
 * older than what the registry holds is ignored. A tenant turning ACTIVE opens its SUSPENDED books
 * (docs §7.3: "the book auto-opens on verdict").
 */
@Slf4j
@Component
public class TenantRegistryProjection implements PlaneEventHandler {

    static final String STATE_CHANGED = "Tenant.StateChanged";
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final JdbcTemplate jdbc;
    private final LedgerService ledger;

    public TenantRegistryProjection(JdbcTemplate jdbc, LedgerService ledger) {
        this.jdbc = jdbc;
        this.ledger = ledger;
    }

    @Override
    public Set<String> eventNames() {
        return Set.of(STATE_CHANGED);
    }

    @Override
    public void handle(PlaneEvent event) {
        JsonNode p = read(event.payload());
        UUID id = UUID.fromString(p.path("tenantId").asString());
        long version = p.path("version").asLong(0);

        if ("DELETE".equals(p.path("op").asString())) {
            int gone = jdbc.update("""
                DELETE FROM back_office.tenant_registry r WHERE r.id = ?
                   AND NOT EXISTS (SELECT 1 FROM back_office.books b WHERE b.tenant_id = r.id)
                   AND NOT EXISTS (SELECT 1 FROM back_office.bank_accounts a WHERE a.tenant_id = r.id)
                   AND NOT EXISTS (SELECT 1 FROM back_office.invoices i WHERE r.id IN (i.seller_tenant_id, i.buyer_tenant_id))
                   AND NOT EXISTS (SELECT 1 FROM back_office.invoice_number_seq s WHERE s.seller_tenant_id = r.id)""", id);
            if (gone == 0) {
                // money still refers to it: the Back Office keeps the tenant, marked gone
                jdbc.update("UPDATE back_office.tenant_registry SET status = 'DELETED', projected_at = now() WHERE id = ?", id);
            }
            log.info("tenant_registry_deleted tenantId={} removed={}", id, gone > 0);
            return;
        }

        String status = p.path("status").asString();
        int changed = jdbc.update("""
            INSERT INTO back_office.tenant_registry AS r
                   (id, parent_tenant_id, hierarchy_path, type, sub_type, status, legal_name, source_version, projected_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, now())
            ON CONFLICT (id) DO UPDATE
               SET parent_tenant_id = EXCLUDED.parent_tenant_id, hierarchy_path = EXCLUDED.hierarchy_path,
                   type = EXCLUDED.type, sub_type = EXCLUDED.sub_type, status = EXCLUDED.status,
                   legal_name = EXCLUDED.legal_name, source_version = EXCLUDED.source_version, projected_at = now()
             WHERE r.source_version <= EXCLUDED.source_version""",
            id, uuidOrNull(p.path("parentTenantId")), p.path("hierarchyPath").asString(), p.path("type").asString(),
            textOrNull(p.path("subType")), status, textOrNull(p.path("legalName")), version);
        if (changed == 0) {
            log.info("tenant_registry_stale_event_ignored tenantId={} version={}", id, version);
            return;
        }
        log.debug("tenant_registry_projected tenantId={} status={} version={}", id, status, version);
        if ("ACTIVE".equals(status)) ledger.openBooksForTenant(id);
    }

    static JsonNode read(String json) {
        try {
            return MAPPER.readTree(json);
        } catch (Exception e) {
            throw new IllegalArgumentException("unreadable event payload", e);
        }
    }

    static UUID uuidOrNull(JsonNode n) {
        return n == null || n.isNull() || n.isMissingNode() || n.asString().isBlank() ? null : UUID.fromString(n.asString());
    }

    static String textOrNull(JsonNode n) {
        return n == null || n.isNull() || n.isMissingNode() ? null : n.asString();
    }
}
