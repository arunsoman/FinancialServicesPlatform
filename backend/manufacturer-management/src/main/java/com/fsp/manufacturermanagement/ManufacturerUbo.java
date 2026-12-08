package com.fsp.manufacturermanagement;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "manufacturer_ubos", schema = "manufacturer_management")
public class ManufacturerUbo {

    @Id
    public UUID id;

    @Column(name = "case_id", nullable = false, unique = true)
    public UUID caseId;

    @Column(name = "tenant_id", nullable = false)
    public UUID tenantId;

    @Column(name = "person_id", nullable = false, unique = true)
    public UUID personId;

    @Column(nullable = false)
    public String username;

    @Column(name = "role_key", nullable = false)
    public String roleKey;

    @Column(name = "full_name", nullable = false)
    public String fullName;

    @Column(nullable = false)
    public String email;

    @Column(nullable = false)
    public String phone;

    @Column(name = "created_by_person_id", nullable = false)
    public UUID createdByPersonId;

    @Column(name = "created_by_tenant_id", nullable = false)
    public UUID createdByTenantId;

    @Column(name = "created_by_username", nullable = false)
    public String createdByUsername;

    @Column(name = "created_by_client_id", nullable = false)
    public String createdByClientId;

    @Column(name = "correlation_id", nullable = false)
    public String correlationId;

    @Column(name = "created_at", nullable = false, updatable = false)
    public Instant createdAt;

    @Version
    public long version;

    protected ManufacturerUbo() {}
}