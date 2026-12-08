package com.fsp.core.identity;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fsp.core.approval.ApprovalService;
import com.fsp.core.audit.AuditService;
import com.fsp.core.common.Actor;
import com.fsp.core.config.FspProperties;
import com.fsp.core.outbox.OutboxService;
import com.fsp.core.rbac.PermissionService;
import com.fsp.core.rbac.RbacRepository;
import com.fsp.core.rbac.Role;
import com.fsp.core.rbac.RoleRepository;
import com.fsp.core.tenant.TenantRepository;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;

import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class UserRoleOptionsPaginationTest {

    @Test
    void roleOptionsSearchInDatabaseUsesAllowlistedSortAndCapsPageSize() {
        UUID tenantId = UUID.randomUUID();
        UUID personId = UUID.randomUUID();
        Actor actor = new Actor(personId, "tenant-admin", tenantId);
        Role role = new Role();
        role.id = UUID.randomUUID();
        role.tenantId = tenantId;
        role.key = "TENANT_CHECKER";
        role.name = "Tenant Checker";
        role.scope = "TENANT";

        RoleRepository roles = mock(RoleRepository.class);
        RbacRepository rbac = mock(RbacRepository.class);
        PermissionService permissions = mock(PermissionService.class);
        TenantRepository tenants = mock(TenantRepository.class);
        when(tenants.existsById(tenantId)).thenReturn(true);
        doNothing().when(permissions).require(actor, UserAdminService.PERMISSION, tenantId);
        when(permissions.effectiveKeys(actor, tenantId)).thenReturn(Set.of("user.manage"));
        when(roles.searchByTenantId(eq(tenantId), eq("checker"), any(Pageable.class)))
            .thenReturn(new PageImpl<>(List.of(role), PageRequest.of(0, 100), 150));
        when(rbac.permissionKeysForRoles(List.of(role.id)))
            .thenReturn(Collections.singletonList(new Object[]{role.id, "kyc.approve"}));

        UserAdminService service = new UserAdminService(mock(PersonRepository.class), mock(PersonProvisioning.class),
            roles, rbac, tenants, permissions, mock(AuditService.class), mock(OutboxService.class),
            mock(ApprovalService.class), mock(UserManagementAuditService.class), new ObjectMapper(), new FspProperties());

        UserDtos.RoleOptionPage result = service.roleOptions(tenantId, actor, null, 500, " Checker ", "key,desc");

        assertThat(result.items()).singleElement().satisfies(option -> {
            assertThat(option.key()).isEqualTo("TENANT_CHECKER");
            assertThat(option.permissionCount()).isEqualTo(1);
            assertThat(option.assignable()).isTrue();
        });
        assertThat(result.page()).isZero();
        assertThat(result.size()).isEqualTo(100);
        assertThat(result.totalElements()).isEqualTo(150);
        assertThat(result.hasNext()).isTrue();
        assertThat(result.sort()).isEqualTo("key,desc");
        assertThat(result.q()).isEqualTo("checker");
        verify(roles).searchByTenantId(eq(tenantId), eq("checker"), any(Pageable.class));
    }

    @Test
    void roleOptionsRejectsUnlistedSortFields() {
        UUID tenantId = UUID.randomUUID();
        Actor actor = new Actor(UUID.randomUUID(), "tenant-admin", tenantId);
        TenantRepository tenants = mock(TenantRepository.class);
        when(tenants.existsById(tenantId)).thenReturn(true);
        PermissionService permissions = mock(PermissionService.class);
        doNothing().when(permissions).require(actor, UserAdminService.PERMISSION, tenantId);
        UserAdminService service = new UserAdminService(mock(PersonRepository.class), mock(PersonProvisioning.class),
            mock(RoleRepository.class), mock(RbacRepository.class), tenants, permissions, mock(AuditService.class),
            mock(OutboxService.class), mock(ApprovalService.class), mock(UserManagementAuditService.class),
            new ObjectMapper(), new FspProperties());

        org.assertj.core.api.Assertions.assertThatThrownBy(() ->
            service.roleOptions(tenantId, actor, 0, 10, null, "internalField,asc"))
            .isInstanceOf(com.fsp.core.common.ApiException.class)
            .hasMessageContaining("Role sort");
    }
}