package com.fsp.manufacturermanagement;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ManufacturerUboServiceTest {

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final ManufacturerUboRepository ubos = mock(ManufacturerUboRepository.class);
    private final ManufacturerUboService service = new ManufacturerUboService(jdbc, ubos);

    @Test
    void storesTheExactContactValuesAndRoleFromCore() {
        when(jdbc.update(anyString(), any(Object[].class))).thenReturn(1);
        UUID tenant = UUID.randomUUID();
        UUID caseId = UUID.randomUUID();
        UUID person = UUID.randomUUID();
        UUID actor = UUID.randomUUID();
        String email = "Owner.Name@Example.test";
        String phone = "+264 81 123 4567";
        var body = new ManufacturerUboService.ProvisionRequest(person, "ubo.username", "TENANT_ADMIN",
            "Owner Name", email, phone);

        assertThat(service.provision(tenant, caseId, body,
            new ManufacturerUboService.VerifiedActor(actor, tenant, "maker", "plugin-kyc"), "correlation"))
            .isTrue();

        ArgumentCaptor<Object[]> bindings = ArgumentCaptor.forClass(Object[].class);
        verify(jdbc).update(startsWith("INSERT INTO manufacturer_management.manufacturer_ubos"), bindings.capture());
        assertThat(bindings.getValue()[7]).isEqualTo(email);
        assertThat(bindings.getValue()[8]).isEqualTo(phone);
        assertThat(bindings.getValue()[5]).isEqualTo("TENANT_ADMIN");
        verify(jdbc).update(startsWith("INSERT INTO manufacturer_management.manufacturer_ubo_audit"), any(Object[].class));
        verify(jdbc).update(startsWith("INSERT INTO manufacturer_management.outbox_events"), any(Object[].class));
    }

    @Test
    void aRepeatedIdenticalCaseIsIdempotentButChangedContactsConflict() {
        UUID tenant = UUID.randomUUID();
        UUID caseId = UUID.randomUUID();
        UUID person = UUID.randomUUID();
        var request = new ManufacturerUboService.ProvisionRequest(person, "ubo.username", "TENANT_ADMIN",
            "Owner Name", "owner@example.test", "+264811234567");
        ManufacturerUbo existing = new ManufacturerUbo();
        existing.tenantId = tenant;
        existing.caseId = caseId;
        existing.personId = person;
        existing.username = request.username();
        existing.roleKey = request.roleKey();
        existing.fullName = request.fullName();
        existing.email = request.email();
        existing.phone = request.phone();
        when(jdbc.update(anyString(), any(Object[].class))).thenReturn(0);
        when(ubos.findByCaseId(caseId)).thenReturn(Optional.of(existing));
        var actor = new ManufacturerUboService.VerifiedActor(UUID.randomUUID(), tenant, "maker", "plugin-kyc");

        assertThat(service.provision(tenant, caseId, request, actor, "correlation")).isFalse();
        verify(jdbc, org.mockito.Mockito.never()).update(
            startsWith("INSERT INTO manufacturer_management.manufacturer_ubo_audit"), any(Object[].class));
        verify(jdbc, org.mockito.Mockito.never()).update(
            startsWith("INSERT INTO manufacturer_management.outbox_events"), any(Object[].class));
        assertThatThrownBy(() -> service.provision(tenant, caseId,
            new ManufacturerUboService.ProvisionRequest(person, "ubo.username", "TENANT_ADMIN",
                "Owner Name", "changed@example.test", "+264811234567"), actor, "correlation"))
            .isInstanceOf(org.springframework.web.server.ResponseStatusException.class)
            .hasMessageContaining("already provisioned differently");
    }
}