-- Issue #21 Phase 2 — schema split by plane (ADR-0001 §5.1).
--
-- Every core table leaves `public` for the schema of its plane:
--   back_office   money: ledger, journal, bank accounts (payees), invoices, SKU orders
--   engagement    people: tenants, persons, roles, menus, layouts, plugins, approvals/audit/outbox*
--   idp_customer  the customer IdP's own tables
-- (fsp_notifications stays as it is: it is already its own Engagement schema.)
--
-- * approval_requests, audit_log, outbox_events, idempotency_records are split per plane by the
--   ADR. Core is still one service until Phase 3, so they sit in `engagement` for now and the Back
--   Office gets its own copies when the Back Office service is cut out (Phase 3).
--
-- No foreign key crosses planes after this migration (LeastPrivilegeRolesTest /
-- PlaneSchemaSplitTest prove it from pg_constraint):
--   * money tables that referenced `tenants` now reference back_office.tenant_registry, the Back
--     Office's own projection of tenants (kept in step by a trigger until Phase 3 feeds it from
--     Tenant.* events);
--   * bank_accounts.approval_id and invoices.void_approval_id keep their value but lose the FK to
--     engagement.approval_requests (they will point at back_office.money_approvals in Phase 3).
--
-- Unqualified names keep resolving: infrastructure/db/fsp-platform-roles.sql sets search_path on
-- the database and per role, so running code — and an OLDER core after a tag rollback — is
-- unaffected. New migrations MUST schema-qualify what they create (the split test fails on any
-- table left in `public`).
--
-- Undo (break-glass, tested): infrastructure/db/rollback/V45__plane_schemas.undo.sql

CREATE SCHEMA IF NOT EXISTS back_office;
CREATE SCHEMA IF NOT EXISTS engagement;
CREATE SCHEMA IF NOT EXISTS idp_customer;

-- 1 · Cut the cross-plane foreign keys ---------------------------------------------------------------
ALTER TABLE public.books              DROP CONSTRAINT IF EXISTS books_tenant_id_fkey;
ALTER TABLE public.bank_accounts      DROP CONSTRAINT IF EXISTS bank_accounts_tenant_id_fkey;
ALTER TABLE public.bank_accounts      DROP CONSTRAINT IF EXISTS bank_accounts_approval_id_fkey;
ALTER TABLE public.invoices           DROP CONSTRAINT IF EXISTS invoices_seller_tenant_id_fkey;
ALTER TABLE public.invoices           DROP CONSTRAINT IF EXISTS invoices_buyer_tenant_id_fkey;
ALTER TABLE public.invoices           DROP CONSTRAINT IF EXISTS invoices_void_approval_id_fkey;
ALTER TABLE public.invoice_number_seq DROP CONSTRAINT IF EXISTS invoice_number_seq_seller_tenant_id_fkey;

-- 2 · Back Office (money) ------------------------------------------------------------------------------
ALTER TABLE public.books              SET SCHEMA back_office;
ALTER TABLE public.gl_accounts        SET SCHEMA back_office;
ALTER TABLE public.accounting_periods SET SCHEMA back_office;
ALTER TABLE public.journal_entries    SET SCHEMA back_office;
ALTER TABLE public.journal_lines      SET SCHEMA back_office;
ALTER TABLE public.bank_accounts      SET SCHEMA back_office;
ALTER TABLE public.invoices           SET SCHEMA back_office;
ALTER TABLE public.invoice_lines      SET SCHEMA back_office;
ALTER TABLE public.invoice_payments   SET SCHEMA back_office;
ALTER TABLE public.invoice_number_seq SET SCHEMA back_office;
ALTER TABLE public.sku_order          SET SCHEMA back_office;

-- 3 · Engagement (people) ------------------------------------------------------------------------------
ALTER TABLE public.tenants                    SET SCHEMA engagement;
ALTER TABLE public.persons                    SET SCHEMA engagement;
ALTER TABLE public.roles                      SET SCHEMA engagement;
ALTER TABLE public.permissions                SET SCHEMA engagement;
ALTER TABLE public.role_permissions           SET SCHEMA engagement;
ALTER TABLE public.user_roles                 SET SCHEMA engagement;
ALTER TABLE public.role_menu_grants           SET SCHEMA engagement;
ALTER TABLE public.branches                   SET SCHEMA engagement;
ALTER TABLE public.departments                SET SCHEMA engagement;
ALTER TABLE public.act_as_sessions            SET SCHEMA engagement;
ALTER TABLE public.ui_widgets                 SET SCHEMA engagement;
ALTER TABLE public.ui_layouts                 SET SCHEMA engagement;
ALTER TABLE public.plugin_types               SET SCHEMA engagement;
ALTER TABLE public.plugin_installations       SET SCHEMA engagement;
ALTER TABLE public.plugin_installation_gates  SET SCHEMA engagement;
ALTER TABLE public.plugin_opt_choices         SET SCHEMA engagement;
ALTER TABLE public.plugin_event_subscriptions SET SCHEMA engagement;
ALTER TABLE public.plugin_event_feed          SET SCHEMA engagement;
ALTER TABLE public.plugin_event_cursors       SET SCHEMA engagement;
ALTER TABLE public.approval_requests          SET SCHEMA engagement;
ALTER TABLE public.audit_log                  SET SCHEMA engagement;
ALTER TABLE public.outbox_events              SET SCHEMA engagement;
ALTER TABLE public.idempotency_records        SET SCHEMA engagement;
ALTER SEQUENCE public.branch_code_seq         SET SCHEMA engagement;

-- 4 · Customer IdP -------------------------------------------------------------------------------------
ALTER TABLE public.oauth_clients      SET SCHEMA idp_customer;
ALTER TABLE public.client_grants      SET SCHEMA idp_customer;
ALTER TABLE public.idp_configs        SET SCHEMA idp_customer;
ALTER TABLE public.idp_identities     SET SCHEMA idp_customer;
ALTER TABLE public.idp_refresh_tokens SET SCHEMA idp_customer;
ALTER TABLE public.password_resets    SET SCHEMA idp_customer;
ALTER TABLE public.user_mfa           SET SCHEMA idp_customer;
ALTER TABLE public.mfa_challenges     SET SCHEMA idp_customer;

-- 5 · The Back Office's own view of tenants ----------------------------------------------------------
-- The Back Office never reads engagement.tenants. It keeps this projection (ADR-0001 §5.1); #19 adds
-- money_active / bank_details_confirmed to it.
CREATE TABLE back_office.tenant_registry (
    id               uuid        PRIMARY KEY,
    parent_tenant_id uuid,
    hierarchy_path   text        NOT NULL,
    type             text        NOT NULL,
    sub_type         text,
    status           text        NOT NULL,
    projected_at     timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX idx_tenant_registry_path ON back_office.tenant_registry (hierarchy_path text_pattern_ops);

INSERT INTO back_office.tenant_registry (id, parent_tenant_id, hierarchy_path, type, sub_type, status)
SELECT id, parent_tenant_id, hierarchy_path, type, sub_type, status FROM engagement.tenants;

-- Transitional feed (Phase 3 replaces it with the Back Office consuming Tenant.* outbox events).
-- Synchronous on purpose: a tenant and its books are created in one transaction.
CREATE FUNCTION back_office.project_tenant() RETURNS trigger
    LANGUAGE plpgsql SET search_path = pg_catalog AS $$
BEGIN
    IF TG_OP = 'DELETE' THEN
        DELETE FROM back_office.tenant_registry WHERE id = OLD.id;
        RETURN OLD;
    END IF;
    INSERT INTO back_office.tenant_registry AS r
           (id, parent_tenant_id, hierarchy_path, type, sub_type, status, projected_at)
    VALUES (NEW.id, NEW.parent_tenant_id, NEW.hierarchy_path, NEW.type, NEW.sub_type, NEW.status, now())
    ON CONFLICT (id) DO UPDATE
       SET parent_tenant_id = EXCLUDED.parent_tenant_id,
           hierarchy_path   = EXCLUDED.hierarchy_path,
           type             = EXCLUDED.type,
           sub_type         = EXCLUDED.sub_type,
           status           = EXCLUDED.status,
           projected_at     = now()
     WHERE (r.parent_tenant_id, r.hierarchy_path, r.type, r.sub_type, r.status)
           IS DISTINCT FROM
           (EXCLUDED.parent_tenant_id, EXCLUDED.hierarchy_path, EXCLUDED.type, EXCLUDED.sub_type, EXCLUDED.status);
    RETURN NEW;
END $$;

CREATE TRIGGER tenants_project_to_back_office
    AFTER INSERT OR UPDATE OR DELETE ON engagement.tenants
    FOR EACH ROW EXECUTE FUNCTION back_office.project_tenant();

-- 6 · Money tables reference the Back Office projection (same delete rule as before: NO ACTION) --------
ALTER TABLE back_office.books ADD CONSTRAINT books_tenant_id_fkey
    FOREIGN KEY (tenant_id) REFERENCES back_office.tenant_registry (id);
ALTER TABLE back_office.bank_accounts ADD CONSTRAINT bank_accounts_tenant_id_fkey
    FOREIGN KEY (tenant_id) REFERENCES back_office.tenant_registry (id);
ALTER TABLE back_office.invoices ADD CONSTRAINT invoices_seller_tenant_id_fkey
    FOREIGN KEY (seller_tenant_id) REFERENCES back_office.tenant_registry (id);
ALTER TABLE back_office.invoices ADD CONSTRAINT invoices_buyer_tenant_id_fkey
    FOREIGN KEY (buyer_tenant_id) REFERENCES back_office.tenant_registry (id);
ALTER TABLE back_office.invoice_number_seq ADD CONSTRAINT invoice_number_seq_seller_tenant_id_fkey
    FOREIGN KEY (seller_tenant_id) REFERENCES back_office.tenant_registry (id);
