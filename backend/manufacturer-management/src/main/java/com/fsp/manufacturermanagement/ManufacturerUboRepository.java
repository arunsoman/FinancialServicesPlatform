package com.fsp.manufacturermanagement;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface ManufacturerUboRepository extends JpaRepository<ManufacturerUbo, UUID> {

    Optional<ManufacturerUbo> findByCaseId(UUID caseId);
}