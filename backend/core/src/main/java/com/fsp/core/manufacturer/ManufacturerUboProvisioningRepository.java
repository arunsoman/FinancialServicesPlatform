package com.fsp.core.manufacturer;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

public interface ManufacturerUboProvisioningRepository extends JpaRepository<ManufacturerUboProvisioning, UUID> {}