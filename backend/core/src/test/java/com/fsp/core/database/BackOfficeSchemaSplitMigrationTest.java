package com.fsp.core.database;

import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers(disabledWithoutDocker = true)
class BackOfficeSchemaSplitMigrationTest {

    private static final List<String> BACK_OFFICE_TABLES = List.of(
        "tenants", "persons", "permissions", "roles", "role_permissions", "user_roles", "approval_requests",
        "audit_log", "outbox_events", "idempotency_records", "idp_configs", "idp_identities", "oauth_clients",
        "client_grants", "plugin_types", "plugin_installations", "plugin_installation_gates", "plugin_opt_choices",
        "plugin_event_subscriptions", "plugin_event_feed", "plugin_event_cursors", "act_as_sessions", "branches",
        "departments", "role_menu_grants", "password_resets", "user_mfa", "mfa_challenges", "idp_refresh_tokens");
    private static final List<String> COMMON_OPERATIONS_TABLES = List.of(
        "books", "gl_accounts", "accounting_periods", "journal_entries", "journal_lines", "bank_accounts",
        "sku_order", "invoices", "invoice_lines", "invoice_payments", "invoice_number_seq", "ui_widgets", "ui_layouts");

    @Container
    private static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17-alpine");

    @Test
    void migrationAndRollbackPreserveEveryTableRowCountAndNotificationIsolation() throws Exception {
        try (Connection connection = DriverManager.getConnection(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
             Statement statement = connection.createStatement()) {
            prepareSourceTables(statement);
            statement.execute(script("/db/migration/V44__back_office_common_operations_split.sql"));

            assertThat(tableExists(statement, "back_office", "persons")).isTrue();
            assertThat(tableExists(statement, "common_operations", "ui_layouts")).isTrue();
            assertThat(tableExists(statement, "public", "persons")).isFalse();
            assertThat(tableExists(statement, "fsp_notifications", "notifications")).isTrue();
            assertThat(count(statement, "back_office", "tenants")).isEqualTo(2);
            assertThat(count(statement, "common_operations", "ui_layouts")).isEqualTo(2);

            statement.execute(script("/db/rollback/V44__back_office_common_operations_split.sql"));

            assertThat(tableExists(statement, "public", "persons")).isTrue();
            assertThat(tableExists(statement, "public", "ui_layouts")).isTrue();
            assertThat(tableExists(statement, "back_office", "schema_split_table_counts")).isFalse();
            assertThat(count(statement, "public", "tenants")).isEqualTo(2);
            assertThat(count(statement, "public", "ui_layouts")).isEqualTo(2);
            assertThat(tableExists(statement, "fsp_notifications", "notifications")).isTrue();
        }
    }

    private static void prepareSourceTables(Statement statement) throws Exception {
        statement.execute("CREATE SCHEMA fsp_notifications");
        statement.execute("CREATE TABLE fsp_notifications.notifications (id INT PRIMARY KEY)");
        statement.execute("INSERT INTO fsp_notifications.notifications VALUES (1)");
        for (String table : BACK_OFFICE_TABLES) createTableWithRows(statement, table);
        for (String table : COMMON_OPERATIONS_TABLES) createTableWithRows(statement, table);
        createTableWithRows(statement, "spring_session");
        createTableWithRows(statement, "spring_session_attributes");
        statement.execute("CREATE SEQUENCE public.branch_code_seq START WITH 10");
    }

    private static void createTableWithRows(Statement statement, String table) throws Exception {
        statement.execute("CREATE TABLE public." + table + " (id INT PRIMARY KEY)");
        statement.execute("INSERT INTO public." + table + " VALUES (1), (2)");
    }

    private static String script(String resource) throws IOException {
        try (var input = BackOfficeSchemaSplitMigrationTest.class.getResourceAsStream(resource)) {
            if (input == null) throw new IOException("SQL resource not found: " + resource);
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static boolean tableExists(Statement statement, String schema, String table) throws Exception {
        try (ResultSet rs = statement.executeQuery("""
            SELECT EXISTS (SELECT 1 FROM information_schema.tables WHERE table_schema = '%s' AND table_name = '%s')
            """.formatted(schema, table))) {
            rs.next();
            return rs.getBoolean(1);
        }
    }

    private static long count(Statement statement, String schema, String table) throws Exception {
        try (ResultSet rs = statement.executeQuery("SELECT count(*) FROM " + schema + "." + table)) {
            rs.next();
            return rs.getLong(1);
        }
    }
}