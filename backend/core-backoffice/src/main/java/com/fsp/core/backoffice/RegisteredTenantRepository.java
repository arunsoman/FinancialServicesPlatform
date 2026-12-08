package com.fsp.core.backoffice;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

public interface RegisteredTenantRepository extends JpaRepository<RegisteredTenant, UUID> {

    Page<RegisteredTenant> findByParentTenantId(UUID parentTenantId, Pageable pageable);
}
