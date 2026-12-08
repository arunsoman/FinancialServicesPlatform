package com.fsp.manufacturermanagement;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
public class ManufacturerUboController {

    private final ManufacturerUboService ubos;

    public ManufacturerUboController(ManufacturerUboService ubos) {
        this.ubos = ubos;
    }

    @PutMapping("/internal/v1/tenants/{tenantId}/ubos/{caseId}")
    public ResponseEntity<Void> provision(@PathVariable UUID tenantId, @PathVariable UUID caseId,
                                          @RequestBody ManufacturerUboService.ProvisionRequest body,
                                          HttpServletRequest request) {
        var actor = (ManufacturerUboService.VerifiedActor) request.getAttribute("manufacturer.actor");
        String correlationId = (String) request.getAttribute("manufacturer.correlation");
        boolean created = ubos.provision(tenantId, caseId, body, actor, correlationId);
        return ResponseEntity.status(created ? HttpStatus.CREATED : HttpStatus.NO_CONTENT).build();
    }
}