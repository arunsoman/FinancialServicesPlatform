-- Break-glass undo of V46__plane_events.sql (issue #21 Phase 3 step 2). Tested by PlaneSchemaSplitTest.
-- Run as fsp_core_owner with core STOPPED, BEFORE V45's undo if that is wanted too:
--   psql -v ON_ERROR_STOP=1 -U fsp_core_owner -d fsp -f V46__plane_events.undo.sql
-- Puts back V45's state: the synchronous registry trigger, no inboxes, no delivery columns.

BEGIN;

DROP TRIGGER IF EXISTS tenants_emit_state ON engagement.tenants;
DROP FUNCTION IF EXISTS engagement.emit_tenant_state();

-- bring the registry up to date before the synchronous trigger takes over again
INSERT INTO back_office.tenant_registry (id, parent_tenant_id, hierarchy_path, type, sub_type, status)
SELECT id, parent_tenant_id, hierarchy_path, type, sub_type, status FROM engagement.tenants
ON CONFLICT (id) DO UPDATE SET parent_tenant_id = EXCLUDED.parent_tenant_id, hierarchy_path = EXCLUDED.hierarchy_path,
    type = EXCLUDED.type, sub_type = EXCLUDED.sub_type, status = EXCLUDED.status, projected_at = now();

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
       SET parent_tenant_id = EXCLUDED.parent_tenant_id, hierarchy_path = EXCLUDED.hierarchy_path,
           type = EXCLUDED.type, sub_type = EXCLUDED.sub_type, status = EXCLUDED.status, projected_at = now()
     WHERE (r.parent_tenant_id, r.hierarchy_path, r.type, r.sub_type, r.status)
           IS DISTINCT FROM
           (EXCLUDED.parent_tenant_id, EXCLUDED.hierarchy_path, EXCLUDED.type, EXCLUDED.sub_type, EXCLUDED.status);
    RETURN NEW;
END $$;
CREATE TRIGGER tenants_project_to_back_office
    AFTER INSERT OR UPDATE OR DELETE ON engagement.tenants
    FOR EACH ROW EXECUTE FUNCTION back_office.project_tenant();

ALTER TABLE back_office.tenant_registry DROP COLUMN IF EXISTS source_version, DROP COLUMN IF EXISTS legal_name;
DROP TABLE IF EXISTS back_office.plane_event_inbox;
DROP TABLE IF EXISTS engagement.plane_event_inbox;
DROP INDEX IF EXISTS engagement.idx_outbox_plane_pending;
ALTER TABLE engagement.outbox_events
    DROP COLUMN IF EXISTS plane_delivered_at, DROP COLUMN IF EXISTS plane_attempts,
    DROP COLUMN IF EXISTS plane_next_attempt_at, DROP COLUMN IF EXISTS plane_last_error;

DELETE FROM public.flyway_schema_history WHERE version = '46';

COMMIT;
