package com.fsp.core.backoffice;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.Immutable;

import java.util.UUID;

/**
 * A row of {@code back_office.tenant_registry}: the Back Office's own view of a tenant, written only by
 * {@link com.fsp.core.ledger.TenantRegistryProjection} from Engagement's events. Read-only here.
 */
@Entity
@Immutable
@Table(name = "tenant_registry", schema = "back_office")
public class RegisteredTenant {

    @Id
    public UUID id;
    @Column(name = "parent_tenant_id")
    public UUID parentTenantId;
    @Column(name = "hierarchy_path")
    public String hierarchyPath;
    public String type;
    @Column(name = "sub_type")
    public String subType;
    public String status;
    @Column(name = "legal_name")
    public String legalName;
}
