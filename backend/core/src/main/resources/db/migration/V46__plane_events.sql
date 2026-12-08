-- Issue #21 Phase 3 step 2 — the planes talk through their outboxes (ADR-0001 §8.2).
--
-- * engagement.outbox_events gets its own delivery-tracking columns for the plane dispatcher
--   (published_at belongs to the plugin event feed). Existing events are history: marked delivered,
--   never replayed (V45 already back-filled the tenant registry).
-- * Each plane gets an inbox that makes delivery idempotent: (source plane, event id).
-- * The V45 trigger wrote straight into back_office.tenant_registry: a write across planes. It is
--   replaced by one that only writes Engagement's own outbox (Tenant.StateChanged, versioned); the
--   Back Office applies it to its registry when the event arrives.
--
-- Undo (break-glass, tested): infrastructure/db/rollback/V46__plane_events.undo.sql

ALTER TABLE engagement.outbox_events
    ADD COLUMN plane_delivered_at    timestamptz,
    ADD COLUMN plane_attempts        integer NOT NULL DEFAULT 0,
    ADD COLUMN plane_next_attempt_at timestamptz,
    ADD COLUMN plane_last_error      text;
UPDATE engagement.outbox_events SET plane_delivered_at = created_at;
CREATE INDEX idx_outbox_plane_pending ON engagement.outbox_events (id) WHERE plane_delivered_at IS NULL;

CREATE TABLE engagement.plane_event_inbox (
    source_plane text        NOT NULL,
    event_id     bigint      NOT NULL,
    event_name   text        NOT NULL,
    received_at  timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (source_plane, event_id)
);
CREATE TABLE back_office.plane_event_inbox (
    source_plane text        NOT NULL,
    event_id     bigint      NOT NULL,
    event_name   text        NOT NULL,
    received_at  timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (source_plane, event_id)
);

ALTER TABLE back_office.tenant_registry
    ADD COLUMN source_version bigint NOT NULL DEFAULT 0,
    ADD COLUMN legal_name     text;
UPDATE back_office.tenant_registry r
   SET source_version = t.version, legal_name = t.legal_name
  FROM engagement.tenants t WHERE t.id = r.id;

DROP TRIGGER IF EXISTS tenants_project_to_back_office ON engagement.tenants;
DROP FUNCTION IF EXISTS back_office.project_tenant();

CREATE FUNCTION engagement.emit_tenant_state() RETURNS trigger
    LANGUAGE plpgsql SET search_path = pg_catalog AS $$
DECLARE
    t engagement.tenants;
BEGIN
    IF TG_OP = 'DELETE' THEN
        t := OLD;
    ELSE
        t := NEW;
    END IF;
    IF TG_OP = 'UPDATE'
       AND (OLD.parent_tenant_id, OLD.hierarchy_path, OLD.type, OLD.sub_type, OLD.status, OLD.legal_name)
           IS NOT DISTINCT FROM
           (NEW.parent_tenant_id, NEW.hierarchy_path, NEW.type, NEW.sub_type, NEW.status, NEW.legal_name) THEN
        RETURN NULL;   -- nothing the Back Office projects has changed
    END IF;
    INSERT INTO engagement.outbox_events (aggregate_type, aggregate_id, event_name, payload, correlation_id)
    VALUES ('Tenant', t.id, 'Tenant.StateChanged',
            jsonb_build_object('op', TG_OP, 'tenantId', t.id, 'parentTenantId', t.parent_tenant_id,
                               'hierarchyPath', t.hierarchy_path, 'type', t.type, 'subType', t.sub_type,
                               'status', t.status, 'legalName', t.legal_name, 'version', t.version),
            coalesce(nullif(current_setting('fsp.correlation_id', true), ''), 'tenant-state-trigger'));
    RETURN NULL;
END $$;

CREATE TRIGGER tenants_emit_state
    AFTER INSERT OR UPDATE OR DELETE ON engagement.tenants
    FOR EACH ROW EXECUTE FUNCTION engagement.emit_tenant_state();
