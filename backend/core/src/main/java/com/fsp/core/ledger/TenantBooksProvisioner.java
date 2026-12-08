package com.fsp.core.ledger;

import com.fasterxml.jackson.databind.JsonNode;
import com.fsp.core.plane.PlaneEvent;
import com.fsp.core.plane.PlaneEventDeferred;
import com.fsp.core.plane.PlaneEventHandler;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.Set;
import java.util.UUID;

/**
 * Back Office: an organisation onboarded on the Engagement plane ({@code Tenant.ChildCreated}) is
 * born with a SUSPENDED operating book; the Back Office opens it when the tenant turns ACTIVE
 * ({@link TenantRegistryProjection}). Before #21 the Engagement code created the book itself.
 * Idempotent: one operating book per tenant, however often the event arrives.
 */
@Slf4j
@Component
public class TenantBooksProvisioner implements PlaneEventHandler {

    static final String CHILD_CREATED = "Tenant.ChildCreated";

    private final JdbcTemplate jdbc;
    private final LedgerService ledger;
    private final BookRepository books;

    public TenantBooksProvisioner(JdbcTemplate jdbc, LedgerService ledger, BookRepository books) {
        this.jdbc = jdbc;
        this.ledger = ledger;
        this.books = books;
    }

    @Override
    public Set<String> eventNames() {
        return Set.of(CHILD_CREATED);
    }

    @Override
    public void handle(PlaneEvent event) {
        JsonNode p = TenantRegistryProjection.read(event.payload());
        UUID tenantId = UUID.fromString(p.path("tenantId").asText());
        var registered = jdbc.queryForList(
            "SELECT status FROM back_office.tenant_registry WHERE id = ? FOR UPDATE", String.class, tenantId);
        if (registered.isEmpty()) {
            // its Tenant.StateChanged has not arrived yet; the book needs the registry row (FK)
            throw new PlaneEventDeferred("tenant " + tenantId + " not yet in the Back Office registry");
        }
        if (!books.findByTenantIdOrderByCreatedAtAsc(tenantId).isEmpty()) {
            log.info("tenant_book_exists tenantId={}", tenantId);
            return;
        }
        String legalName = p.path("legalName").asText("Organisation");
        ledger.createBook(tenantId, legalName + " Operating Book", "NAD");
        if ("ACTIVE".equals(registered.getFirst())) ledger.openBooksForTenant(tenantId);
        log.info("tenant_book_provisioned tenantId={} tenantStatus={}", tenantId, registered.getFirst());
    }
}
