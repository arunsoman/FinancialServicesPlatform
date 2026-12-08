package com.fsp.core.manufacturer;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.time.Instant;
import java.util.UUID;

/** Durable cross-service command; contact values are cleared after delivery or terminal failure. */
@Entity
@Table(name = "manufacturer_ubo_provisioning", schema = "back_office")
public class ManufacturerUboProvisioning {

    @Id
    public UUID id;

    @Column(name = "case_id", nullable = false, unique = true)
    public UUID caseId;

    @Column(name = "tenant_id", nullable = false)
    public UUID tenantId;

    @Column(name = "person_id", nullable = false)
    public UUID personId;

    @Column(nullable = false)
    public String username;

    @Column(name = "role_key", nullable = false)
    public String roleKey;

    @Column(name = "full_name")
    public String fullName;

    @Column
    public String email;

    @Column
    public String phone;

    @Column(name = "actor_person_id", nullable = false)
    public UUID actorPersonId;

    @Column(name = "actor_tenant_id", nullable = false)
    public UUID actorTenantId;

    @Column(name = "actor_username", nullable = false)
    public String actorUsername;

    @Column(name = "actor_client_id", nullable = false)
    public String actorClientId;

    @Column(name = "correlation_id", nullable = false)
    public String correlationId;

    @Column(nullable = false)
    public String status = "PENDING";

    @Column(nullable = false)
    public int attempts;

    @Column(name = "next_attempt_at", nullable = false)
    public Instant nextAttemptAt = Instant.now();

    @Column(name = "last_attempt_at")
    public Instant lastAttemptAt;

    @Column(name = "delivered_at")
    public Instant deliveredAt;

    @Column(name = "last_error_code")
    public String lastErrorCode;

    @Column(name = "created_at", nullable = false, updatable = false)
    public Instant createdAt = Instant.now();

    @Column(name = "updated_at", nullable = false)
    public Instant updatedAt = Instant.now();

    @Version
    public long version;

    public ManufacturerUboProvisioning() {}
}