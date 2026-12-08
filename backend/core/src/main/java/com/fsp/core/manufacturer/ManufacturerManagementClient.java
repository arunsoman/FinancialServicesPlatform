package com.fsp.core.manufacturer;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.http.client.SimpleClientHttpRequestFactory;

import java.util.UUID;

/** Core's authenticated internal hop to the isolated Manufacturer Management service. */
@Component
public class ManufacturerManagementClient {

    private final RestClient rest;
    private final String baseUrl;
    private final String internalCredential;

    public ManufacturerManagementClient(
            @Value("${fsp.manufacturer-management.base-url:http://localhost:8088}") String baseUrl,
            @Value("${fsp.security.manufacturer-internal-credential:}") String internalCredential) {
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(3_000);
        requestFactory.setReadTimeout(10_000);
        this.rest = RestClient.builder().requestFactory(requestFactory).build();
        this.baseUrl = baseUrl;
        this.internalCredential = internalCredential;
    }

    public void provision(ManufacturerUboProvisioningDispatcher.Delivery delivery) {
        try {
            rest.put()
                .uri(baseUrl + "/internal/v1/tenants/" + delivery.tenantId() + "/ubos/" + delivery.caseId())
                .contentType(MediaType.APPLICATION_JSON)
                .header("X-FSP-Internal-Credential", internalCredential)
                .header("X-FSP-User-Id", delivery.actorPersonId().toString())
                .header("X-FSP-Tenant-Id", delivery.actorTenantId().toString())
                .header("X-FSP-Username", delivery.actorUsername())
                .header("X-FSP-Client-Id", delivery.actorClientId())
                .header("X-Correlation-Id", delivery.correlationId())
                .body(new UboProvisionRequest(delivery.personId(), delivery.username(), delivery.roleKey(),
                    delivery.fullName(), delivery.email(), delivery.phone()))
                .retrieve()
                .toBodilessEntity();
        } catch (RestClientResponseException e) {
            throw new ManufacturerManagementFailure("MANUFACTURER_MANAGEMENT_REJECTED", e);
        } catch (RestClientException e) {
            throw new ManufacturerManagementFailure("MANUFACTURER_MANAGEMENT_UNAVAILABLE", e);
        }
    }

    public record UboProvisionRequest(UUID personId, String username, String roleKey,
                                     String fullName, String email, String phone) {}

    public static final class ManufacturerManagementFailure extends RuntimeException {
        private final String code;

        public ManufacturerManagementFailure(String code, Throwable cause) {
            super(code, cause);
            this.code = code;
        }

        public String code() { return code; }
    }
}