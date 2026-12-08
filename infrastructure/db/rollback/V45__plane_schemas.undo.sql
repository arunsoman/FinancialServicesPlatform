-- Break-glass undo of V45__plane_schemas.sql (issue #21 Phase 2). Tested by PlaneSchemaSplitTest.
--
-- Not needed for an ordinary tag rollback: the database search_path still finds every table, so
-- an older core runs on the split schema. Use this only to put the pre-Phase-2 layout back.
-- Run as fsp_core_owner (or the superuser) with core STOPPED, then start the core version you want:
--
--   psql -v ON_ERROR_STOP=1 -U fsp_core_owner -d fsp -f V45__plane_schemas.undo.sql
--
-- Restores the original foreign keys (same names and delete rule) and removes V45 from the
-- Flyway history, so the next start of a #21 core applies it again.

BEGIN;

DROP TRIGGER IF EXISTS tenants_project_to_back_office ON engagement.tenants;
ALTER TABLE back_office.books              DROP CONSTRAINT IF EXISTS books_tenant_id_fkey;
ALTER TABLE back_office.bank_accounts      DROP CONSTRAINT IF EXISTS bank_accounts_tenant_id_fkey;
ALTER TABLE back_office.invoices           DROP CONSTRAINT IF EXISTS invoices_seller_tenant_id_fkey;
ALTER TABLE back_office.invoices           DROP CONSTRAINT IF EXISTS invoices_buyer_tenant_id_fkey;
ALTER TABLE back_office.invoice_number_seq DROP CONSTRAINT IF EXISTS invoice_number_seq_seller_tenant_id_fkey;
DROP TABLE    IF EXISTS back_office.tenant_registry;
DROP FUNCTION IF EXISTS back_office.project_tenant();

DO $$
DECLARE t record;
BEGIN
    FOR t IN SELECT n.nspname AS s, c.relname AS r
               FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
              WHERE n.nspname IN ('back_office', 'engagement', 'idp_customer') AND c.relkind IN ('r', 'p')
    LOOP
        EXECUTE format('ALTER TABLE %I.%I SET SCHEMA public', t.s, t.r);
    END LOOP;
END $$;
ALTER SEQUENCE engagement.branch_code_seq SET SCHEMA public;

ALTER TABLE public.books ADD CONSTRAINT books_tenant_id_fkey
    FOREIGN KEY (tenant_id) REFERENCES public.tenants (id);
ALTER TABLE public.bank_accounts ADD CONSTRAINT bank_accounts_tenant_id_fkey
    FOREIGN KEY (tenant_id) REFERENCES public.tenants (id);
ALTER TABLE public.bank_accounts ADD CONSTRAINT bank_accounts_approval_id_fkey
    FOREIGN KEY (approval_id) REFERENCES public.approval_requests (id);
ALTER TABLE public.invoices ADD CONSTRAINT invoices_seller_tenant_id_fkey
    FOREIGN KEY (seller_tenant_id) REFERENCES public.tenants (id);
ALTER TABLE public.invoices ADD CONSTRAINT invoices_buyer_tenant_id_fkey
    FOREIGN KEY (buyer_tenant_id) REFERENCES public.tenants (id);
ALTER TABLE public.invoices ADD CONSTRAINT invoices_void_approval_id_fkey
    FOREIGN KEY (void_approval_id) REFERENCES public.approval_requests (id);
ALTER TABLE public.invoice_number_seq ADD CONSTRAINT invoice_number_seq_seller_tenant_id_fkey
    FOREIGN KEY (seller_tenant_id) REFERENCES public.tenants (id);

DROP SCHEMA back_office;
DROP SCHEMA engagement;
DROP SCHEMA idp_customer;

DELETE FROM public.flyway_schema_history WHERE version = '45';

COMMIT;
