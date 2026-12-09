-- Break-glass undo of V48__idp_workforce.sql (issue #21 Phase 4a). Tested by PlaneSchemaSplitTest.
-- Run as fsp_core_owner with idp-workforce STOPPED, before V47's undo if that is wanted too:
--   psql -v ON_ERROR_STOP=1 -U fsp_core_owner -d fsp -f V48__idp_workforce.undo.sql
-- Puts back V47's state: staff sign in at the customer IdP again, with the password they last set
-- at the staff desk. Their passkeys are dropped (the customer IdP has none). The staff desk's audit
-- rows are appended to engagement.audit_log, so no sign-in record is lost.

BEGIN;

UPDATE engagement.persons e
   SET password_hash = w.password_hash,
       password_must_change = w.password_must_change
  FROM idp_workforce.persons w
 WHERE w.id = e.id;

INSERT INTO engagement.audit_log
       (actor_id, checker_id, tenant_id, book_id, action_type, resource_type, resource_id, before_state_hash,
        after_state_hash, correlation_id, ip_address, client_id, simulated, timestamp_utc)
SELECT actor_id, checker_id, tenant_id, book_id, action_type, resource_type, resource_id, before_state_hash,
       after_state_hash, correlation_id, ip_address, client_id, simulated, timestamp_utc
  FROM idp_workforce.audit_log ORDER BY id;

DROP SCHEMA idp_workforce CASCADE;

DELETE FROM public.flyway_schema_history WHERE version = '48';

COMMIT;
