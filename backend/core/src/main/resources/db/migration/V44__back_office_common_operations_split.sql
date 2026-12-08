CREATE SCHEMA IF NOT EXISTS back_office;
CREATE SCHEMA IF NOT EXISTS common_operations;

-- fsp_notifications intentionally remains isolated (V29 / architecture chapter 12).
-- The portal/business tables below are moved to Common Operations; identity/config data to Back Office.

CREATE TABLE back_office.schema_split_table_counts (
    table_name    TEXT PRIMARY KEY,
    target_schema TEXT NOT NULL CHECK (target_schema IN ('back_office','common_operations')),
    row_count     BIGINT NOT NULL CHECK (row_count >= 0),
    captured_at   TIMESTAMPTZ NOT NULL DEFAULT now()
);

DO $$
DECLARE
    move RECORD;
    row_total BIGINT;
    table_found BOOLEAN;
BEGIN
    FOR move IN
        SELECT * FROM (VALUES
            ('tenants', 'back_office', TRUE),
            ('persons', 'back_office', TRUE),
            ('permissions', 'back_office', TRUE),
            ('roles', 'back_office', TRUE),
            ('role_permissions', 'back_office', TRUE),
            ('user_roles', 'back_office', TRUE),
            ('approval_requests', 'back_office', TRUE),
            ('audit_log', 'back_office', TRUE),
            ('outbox_events', 'back_office', TRUE),
            ('idempotency_records', 'back_office', TRUE),
            ('idp_configs', 'back_office', TRUE),
            ('idp_identities', 'back_office', TRUE),
            ('oauth_clients', 'back_office', TRUE),
            ('client_grants', 'back_office', TRUE),
            ('plugin_types', 'back_office', TRUE),
            ('plugin_installations', 'back_office', TRUE),
            ('plugin_installation_gates', 'back_office', TRUE),
            ('plugin_opt_choices', 'back_office', TRUE),
            ('plugin_event_subscriptions', 'back_office', TRUE),
            ('plugin_event_feed', 'back_office', TRUE),
            ('plugin_event_cursors', 'back_office', TRUE),
            ('act_as_sessions', 'back_office', TRUE),
            ('branches', 'back_office', TRUE),
            ('departments', 'back_office', TRUE),
            ('role_menu_grants', 'back_office', TRUE),
            ('password_resets', 'back_office', TRUE),
            ('user_mfa', 'back_office', TRUE),
            ('mfa_challenges', 'back_office', TRUE),
            ('idp_refresh_tokens', 'back_office', TRUE),
            ('spring_session', 'back_office', FALSE),
            ('spring_session_attributes', 'back_office', FALSE),
            ('books', 'common_operations', TRUE),
            ('gl_accounts', 'common_operations', TRUE),
            ('accounting_periods', 'common_operations', TRUE),
            ('journal_entries', 'common_operations', TRUE),
            ('journal_lines', 'common_operations', TRUE),
            ('bank_accounts', 'common_operations', TRUE),
            ('sku_order', 'common_operations', TRUE),
            ('invoices', 'common_operations', TRUE),
            ('invoice_lines', 'common_operations', TRUE),
            ('invoice_payments', 'common_operations', TRUE),
            ('invoice_number_seq', 'common_operations', TRUE),
            ('ui_widgets', 'common_operations', TRUE),
            ('ui_layouts', 'common_operations', TRUE)
        ) AS tables(table_name, target_schema, required)
    LOOP
        SELECT to_regclass(format('public.%I', move.table_name)) IS NOT NULL INTO table_found;
        IF NOT table_found THEN
            IF move.required THEN
                RAISE EXCEPTION 'Required schema-split table public.% is missing', move.table_name;
            END IF;
            CONTINUE;
        END IF;

        EXECUTE format('SELECT count(*) FROM public.%I', move.table_name) INTO row_total;
        INSERT INTO back_office.schema_split_table_counts(table_name, target_schema, row_count)
        VALUES (move.table_name, move.target_schema, row_total);
        EXECUTE format('ALTER TABLE public.%I SET SCHEMA %I', move.table_name, move.target_schema);
    END LOOP;

    IF to_regclass('public.branch_code_seq') IS NOT NULL THEN
        ALTER SEQUENCE public.branch_code_seq SET SCHEMA back_office;
    END IF;
END $$;