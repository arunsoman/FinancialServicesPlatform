package com.fsp.manufacturermanagement;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.UUID;

@Service
public class ManufacturerUboService {

    private final JdbcTemplate jdbc;
    private final ManufacturerUboRepository ubos;

    public ManufacturerUboService(JdbcTemplate jdbc, ManufacturerUboRepository ubos) {
        this.jdbc = jdbc;
        this.ubos = ubos;
    }

    /** Idempotent by KYC case; exact contact strings are stored without normalization. */
    @Transactional
    public boolean provision(UUID tenantId, UUID caseId, ProvisionRequest body, VerifiedActor actor,
                             String correlationId) {
        validate(body);
        UUID uboId = UUID.randomUUID();
        int inserted;
        try {
            inserted = jdbc.update("""
                INSERT INTO manufacturer_management.manufacturer_ubos
                    (id, case_id, tenant_id, person_id, username, role_key, full_name, email, phone,
                     created_by_person_id, created_by_tenant_id, created_by_username, created_by_client_id,
                     correlation_id)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (case_id) DO NOTHING
                """, uboId, caseId, tenantId, body.personId(), body.username(), body.roleKey(),
                body.fullName(), body.email(), body.phone(), actor.personId(), actor.tenantId(), actor.username(),
                actor.clientId(), correlationId);
        } catch (DuplicateKeyException e) {
            throw conflict();
        }
        if (inserted == 1) {
            jdbc.update("""
                INSERT INTO manufacturer_management.manufacturer_ubo_audit
                    (id, ubo_id, tenant_id, actor_person_id, actor_tenant_id, actor_username,
                     actor_client_id, action, correlation_id)
                VALUES (?, ?, ?, ?, ?, ?, ?, 'UBO_PROVISIONED', ?)
                """, UUID.randomUUID(), uboId, tenantId, actor.personId(), actor.tenantId(),
                actor.username(), actor.clientId(), correlationId);
            jdbc.update("""
                INSERT INTO manufacturer_management.outbox_events
                    (id, aggregate_type, aggregate_id, event_type, payload, correlation_id)
                VALUES (?, 'MANUFACTURER_UBO', ?, 'ManufacturerUbo.Provisioned',
                        jsonb_build_object('uboId', ?, 'caseId', ?, 'tenantId', ?, 'personId', ?, 'roleKey', ?), ?)
                """, UUID.randomUUID(), uboId, uboId, caseId, tenantId, body.personId(), body.roleKey(), correlationId);
            return true;
        }

        ManufacturerUbo existing = ubos.findByCaseId(caseId).orElseThrow(ManufacturerUboService::conflict);
        if (existing.tenantId.equals(tenantId) && existing.personId.equals(body.personId())
            && existing.username.equals(body.username()) && existing.roleKey.equals(body.roleKey())
            && existing.fullName.equals(body.fullName()) && existing.email.equals(body.email())
            && existing.phone.equals(body.phone())) {
            return false;
        }
        throw conflict();
    }

    private static void validate(ProvisionRequest body) {
        if (body == null || body.personId() == null || blank(body.username()) || blank(body.roleKey())
            || blank(body.fullName()) || blank(body.email()) || blank(body.phone())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "UBO contact and login details are required");
        }
        String email = body.email().trim();
        if (!email.equals(body.email()) || email.length() > 254 || !email.matches("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "A valid UBO email is required");
        }
        String phone = body.phone().replaceAll("[\\s()\\-.]", "");
        if (phone.startsWith("00")) phone = "+" + phone.substring(2);
        if (!phone.matches("^\\+[1-9]\\d{7,14}$")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "A valid international UBO phone is required");
        }
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }

    private static ResponseStatusException conflict() {
        return new ResponseStatusException(HttpStatus.CONFLICT, "UBO case or login is already provisioned differently");
    }

    public record ProvisionRequest(UUID personId, String username, String roleKey,
                                   String fullName, String email, String phone) {}

    public record VerifiedActor(UUID personId, UUID tenantId, String username, String clientId) {
        public VerifiedActor {
            if (personId == null || tenantId == null || blank(username) || blank(clientId)) {
                throw new IllegalArgumentException("Verified internal actor headers are required");
            }
        }
    }
}