package com.fsp.core.manufacturer;

import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Claims provisioning commands briefly, calls the service outside the transaction, then settles them. */
@Slf4j
@Component
public class ManufacturerUboProvisioningDispatcher {

    private static final String RETURNING = """
        RETURNING p.id, p.case_id, p.tenant_id, p.person_id, p.username, p.role_key, p.full_name, p.email, p.phone,
                  p.actor_person_id, p.actor_tenant_id, p.actor_username, p.actor_client_id, p.correlation_id,
                  p.attempts
        """;

    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final ManufacturerManagementClient client;

    public ManufacturerUboProvisioningDispatcher(JdbcTemplate jdbc, TransactionTemplate tx,
                                                 ManufacturerManagementClient client) {
        this.jdbc = jdbc;
        this.tx = tx;
        this.client = client;
    }

    @Scheduled(fixedDelayString = "${fsp.manufacturer-management.dispatch-delay:2000}",
        initialDelayString = "${fsp.manufacturer-management.dispatch-initial-delay:2000}")
    public void sweep() {
        dispatchBatch(null, 50);
    }

    public void dispatchNow(UUID provisioningId) {
        dispatchBatch(provisioningId, 1);
    }

    private void dispatchBatch(UUID requestedId, int limit) {
        List<Delivery> claimed = tx.execute(status -> claim(requestedId, limit));
        if (claimed == null) return;
        for (Delivery delivery : claimed) {
            try {
                client.provision(delivery);
                Instant now = Instant.now();
                jdbc.update("""
                    UPDATE back_office.manufacturer_ubo_provisioning
                       SET status = 'DELIVERED', delivered_at = ?, full_name = NULL, email = NULL, phone = NULL,
                           last_error_code = NULL, updated_at = ?, version = version + 1
                     WHERE id = ? AND status = 'IN_FLIGHT' AND attempts = ?
                    """, now, now, delivery.id(), delivery.attempts());
                log.info("manufacturer_ubo_provisioned caseId={} tenantId={} personId={}",
                    delivery.caseId(), delivery.tenantId(), delivery.personId());
            } catch (RuntimeException e) {
                settleFailure(delivery, e);
            }
        }
    }

    private List<Delivery> claim(UUID requestedId, int limit) {
        Instant now = Instant.now();
        Instant staleBefore = now.minusSeconds(120);
        jdbc.update("""
            UPDATE back_office.manufacturer_ubo_provisioning
               SET status = 'FAILED_TERMINAL', full_name = NULL, email = NULL, phone = NULL,
                   last_error_code = 'PROVISIONING_TIMEOUT', updated_at = ?, version = version + 1
             WHERE status = 'IN_FLIGHT' AND attempts >= 3 AND last_attempt_at < ?
            """, now, staleBefore);

        if (requestedId != null) {
            String sql = """
                UPDATE back_office.manufacturer_ubo_provisioning p
                   SET status = 'IN_FLIGHT', attempts = attempts + 1, last_attempt_at = ?, updated_at = ?,
                       version = version + 1
                 WHERE id = ? AND status = 'PENDING' AND attempts < 3 AND next_attempt_at <= ?
                """ + RETURNING;
            return jdbc.query(sql, ManufacturerUboProvisioningDispatcher::delivery, now, now, requestedId, now);
        }

        String sql = """
            WITH candidates AS (
                SELECT id
                  FROM back_office.manufacturer_ubo_provisioning
                 WHERE attempts < 3 AND (
                       (status = 'PENDING' AND next_attempt_at <= ?)
                    OR (status = 'IN_FLIGHT' AND last_attempt_at < ?))
                 ORDER BY id
                 LIMIT ? FOR UPDATE SKIP LOCKED
            )
            UPDATE back_office.manufacturer_ubo_provisioning p
               SET status = 'IN_FLIGHT', attempts = p.attempts + 1, last_attempt_at = ?, updated_at = ?,
                   version = p.version + 1
              FROM candidates c
             WHERE p.id = c.id
            """ + RETURNING;
        return jdbc.query(sql, ManufacturerUboProvisioningDispatcher::delivery,
            now, staleBefore, limit, now, now);
    }

    private void settleFailure(Delivery delivery, RuntimeException error) {
        Instant now = Instant.now();
        boolean terminal = delivery.attempts() >= 3;
        Instant nextAttempt = now.plusSeconds(delivery.attempts() == 1 ? 2 : 4);
        String errorCode = error instanceof ManufacturerManagementClient.ManufacturerManagementFailure failure
            ? failure.code() : "MANUFACTURER_MANAGEMENT_FAILURE";
        jdbc.update("""
            UPDATE back_office.manufacturer_ubo_provisioning
               SET status = ?, next_attempt_at = ?, last_error_code = ?,
                   full_name = CASE WHEN ? THEN NULL ELSE full_name END,
                   email = CASE WHEN ? THEN NULL ELSE email END,
                   phone = CASE WHEN ? THEN NULL ELSE phone END,
                   updated_at = ?, version = version + 1
             WHERE id = ? AND status = 'IN_FLIGHT' AND attempts = ?
            """, terminal ? "FAILED_TERMINAL" : "PENDING", nextAttempt, errorCode,
            terminal, terminal, terminal, now, delivery.id(), delivery.attempts());
        log.warn("manufacturer_ubo_provisioning_failed caseId={} tenantId={} attempt={} terminal={} code={}",
            delivery.caseId(), delivery.tenantId(), delivery.attempts(), terminal, errorCode);
    }

    private static Delivery delivery(ResultSet rs, int row) throws SQLException {
        return new Delivery(rs.getObject("id", UUID.class), rs.getObject("case_id", UUID.class),
            rs.getObject("tenant_id", UUID.class), rs.getObject("person_id", UUID.class), rs.getString("username"),
            rs.getString("role_key"), rs.getString("full_name"), rs.getString("email"), rs.getString("phone"),
            rs.getObject("actor_person_id", UUID.class),
            rs.getObject("actor_tenant_id", UUID.class), rs.getString("actor_username"),
            rs.getString("actor_client_id"), rs.getString("correlation_id"), rs.getInt("attempts"));
    }

    public record Delivery(UUID id, UUID caseId, UUID tenantId, UUID personId, String username, String roleKey,
                           String fullName, String email, String phone, UUID actorPersonId, UUID actorTenantId,
                           String actorUsername, String actorClientId, String correlationId, int attempts) {}
}