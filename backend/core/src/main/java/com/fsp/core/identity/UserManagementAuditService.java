package com.fsp.core.identity;

import com.fsp.core.common.RequestCorrelation;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.UUID;

/** Queryable, append-only role assignment evidence for successful user provisioning. */
@Service
public class UserManagementAuditService {

    private final JdbcTemplate jdbc;

    public UserManagementAuditService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void record(UUID tenantId, UUID actorPersonId, UUID targetPersonId, String targetUsername,
                       String roleKey, String operation) {
        String correlationId = RequestCorrelation.currentCorrelation();
        jdbc.update("""
            INSERT INTO back_office.user_management_audit
                (id, tenant_id, actor_person_id, target_person_id, target_username, role_key,
                 operation, correlation_id, created_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
            """, UUID.randomUUID(), tenantId, actorPersonId, targetPersonId, targetUsername, roleKey,
            operation, correlationId == null ? UUID.randomUUID().toString() : correlationId, Instant.now());
    }
}