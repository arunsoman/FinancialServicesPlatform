-- Break-glass undo of V47__back_office_kernel_tables.sql (issue #21 Phase 3 step 3). Tested by PlaneSchemaSplitTest.
-- Run as fsp_core_owner with core AND core-backoffice STOPPED, before V46's undo if that is wanted too:
--   psql -v ON_ERROR_STOP=1 -U fsp_core_owner -d fsp -f V47__back_office_kernel_tables.undo.sql
-- Puts back V46's state: one set of kernel tables (engagement), no person directory.
-- Nothing recorded by the Back Office is lost: its approvals move back (decided ones included) and
-- its audit rows are appended to engagement.audit_log. Its idempotency records are transient and its
-- outbox only carried notifications, so both are dropped.

BEGIN;

DROP TRIGGER IF EXISTS persons_emit_state ON engagement.persons;
DROP FUNCTION IF EXISTS engagement.emit_person_state();
DROP TABLE IF EXISTS back_office.person_directory;

ALTER TABLE back_office.bank_accounts DROP CONSTRAINT IF EXISTS bank_accounts_approval_id_fkey;
ALTER TABLE back_office.invoices DROP CONSTRAINT IF EXISTS invoices_void_approval_id_fkey;

INSERT INTO engagement.approval_requests
       (id, tenant_id, operation_type, target_resource_id, payload_hash, maker_id, checker_id, status,
        reason, requested_at, decided_at, version, payload, client_id)
SELECT id, tenant_id, operation_type, target_resource_id, payload_hash, maker_id, checker_id, status,
       reason, requested_at, decided_at, version, payload, client_id
  FROM back_office.approval_requests;

INSERT INTO engagement.audit_log
       (actor_id, checker_id, tenant_id, book_id, action_type, resource_type, resource_id, before_state_hash,
        after_state_hash, correlation_id, ip_address, client_id, simulated, timestamp_utc, acting_tenant_id, act_session_id)
SELECT actor_id, checker_id, tenant_id, book_id, action_type, resource_type, resource_id, before_state_hash,
       after_state_hash, correlation_id, ip_address, client_id, simulated, timestamp_utc, acting_tenant_id, act_session_id
  FROM back_office.audit_log ORDER BY id;

DROP TABLE back_office.approval_requests;
DROP TABLE back_office.audit_log;
DROP TABLE back_office.outbox_events;
DROP TABLE back_office.idempotency_records;

DELETE FROM public.flyway_schema_history WHERE version = '47';

COMMIT;
