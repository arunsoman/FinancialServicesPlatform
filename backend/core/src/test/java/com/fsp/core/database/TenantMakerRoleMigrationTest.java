package com.fsp.core.database;

import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers(disabledWithoutDocker = true)
class TenantMakerRoleMigrationTest {

    private static final List<String> MAKER_PERMISSIONS = List.of(
        "je.create", "je.view", "gl.account.create", "gl.account.view", "bank.account.create", "bank.account.view",
        "period.open", "period.close", "audit.view", "notification.view", "inventory.view", "inventory.sku.manage",
        "inventory.stock.upload", "digital.view", "digital.product.manage", "digital.voucher.upload",
        "digital.float.deposit", "digital.dispense", "je.post.immediate", "invoice.view", "invoice.create",
        "invoice.pay", "invoice.collect", "invoice.void", "kyc.review", "role.view", "org.onboard_child",
        "org.create", "screening.run");

    @Container
    private static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17-alpine");

    @Test
    void backfillsTenantMakerWithoutAdminOrCheckerPrivilegesAndRespectsLeafBoundary() throws Exception {
        try (Connection connection = DriverManager.getConnection(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
             Statement statement = connection.createStatement()) {
            prepareSchema(statement);
            statement.execute(script());

            UUID manufacturer = UUID.fromString("00000000-0000-0000-0000-000000000101");
            UUID merchant = UUID.fromString("00000000-0000-0000-0000-000000000102");
            assertThat(roleExists(statement, manufacturer)).isTrue();
            assertThat(roleExists(statement, merchant)).isTrue();
            assertThat(permissionKeys(statement, manufacturer)).contains("je.create", "org.onboard_child", "org.create");
            assertThat(permissionKeys(statement, merchant)).contains("je.create");
            assertThat(permissionKeys(statement, merchant)).doesNotContain("org.onboard_child", "org.create", "screening.run");
            for (UUID tenantId : List.of(manufacturer, merchant)) {
                assertThat(permissionKeys(statement, tenantId)).doesNotContain(
                    "user.manage", "role.manage", "je.approve", "kyc.approve", "invoice.void.approve");
            }
        }
    }

    private static void prepareSchema(Statement statement) throws Exception {
        statement.execute("CREATE SCHEMA back_office");
        statement.execute("CREATE TABLE back_office.tenants (id UUID PRIMARY KEY, type TEXT NOT NULL, sub_type TEXT)");
        statement.execute("""
            CREATE TABLE back_office.roles (
                id UUID PRIMARY KEY, tenant_id UUID NOT NULL REFERENCES back_office.tenants(id), key TEXT NOT NULL,
                name TEXT NOT NULL, scope TEXT NOT NULL, version BIGINT NOT NULL DEFAULT 0,
                created_at TIMESTAMPTZ NOT NULL DEFAULT now(), UNIQUE (tenant_id, key))
            """);
        statement.execute("CREATE TABLE back_office.permissions (key TEXT PRIMARY KEY)");
        statement.execute("""
            CREATE TABLE back_office.role_permissions (
                role_id UUID NOT NULL REFERENCES back_office.roles(id) ON DELETE CASCADE,
                permission_key TEXT NOT NULL REFERENCES back_office.permissions(key),
                PRIMARY KEY (role_id, permission_key))
            """);
        statement.execute("""
            INSERT INTO back_office.tenants(id, type, sub_type) VALUES
                ('00000000-0000-0000-0000-000000000101', 'PSP', 'MANUFACTURER'),
                ('00000000-0000-0000-0000-000000000102', 'TENANT', 'MERCHANT')
            """);
        for (String permission : MAKER_PERMISSIONS) {
            statement.execute("INSERT INTO back_office.permissions(key) VALUES ('" + permission + "')");
        }
    }

    private static String script() throws Exception {
        try (var input = TenantMakerRoleMigrationTest.class
                .getResourceAsStream("/db/migration/V47__tenant_maker_role.sql")) {
            if (input == null) throw new IllegalStateException("V47 maker role migration not found");
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static boolean roleExists(Statement statement, UUID tenantId) throws Exception {
        try (ResultSet rs = statement.executeQuery("""
            SELECT EXISTS (SELECT 1 FROM back_office.roles WHERE tenant_id = '%s' AND key = 'TENANT_MAKER')
            """.formatted(tenantId))) {
            rs.next();
            return rs.getBoolean(1);
        }
    }

    private static List<String> permissionKeys(Statement statement, UUID tenantId) throws Exception {
        try (ResultSet rs = statement.executeQuery("""
            SELECT rp.permission_key
              FROM back_office.role_permissions rp
              JOIN back_office.roles r ON r.id = rp.role_id
             WHERE r.tenant_id = '%s' AND r.key = 'TENANT_MAKER'
            """.formatted(tenantId))) {
            List<String> keys = new ArrayList<>();
            while (rs.next()) keys.add(rs.getString(1));
            return keys;
        }
    }
}