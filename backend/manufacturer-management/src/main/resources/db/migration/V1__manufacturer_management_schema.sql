CREATE SCHEMA IF NOT EXISTS manufacturer_management;

CREATE TABLE manufacturer_management.manufacturer_ubos (
    id                    UUID PRIMARY KEY,
    case_id               UUID NOT NULL UNIQUE,
    tenant_id             UUID NOT NULL,
    person_id             UUID NOT NULL UNIQUE,
    username              TEXT NOT NULL,
    role_key              TEXT NOT NULL,
    full_name             TEXT NOT NULL,
    email                 TEXT NOT NULL,
    phone                 TEXT NOT NULL,
    created_by_person_id  UUID NOT NULL,
    created_by_tenant_id  UUID NOT NULL,
    created_by_username   TEXT NOT NULL,
    created_by_client_id  TEXT NOT NULL,
    correlation_id        TEXT NOT NULL,
    created_at            TIMESTAMPTZ NOT NULL DEFAULT now(),
    version               BIGINT NOT NULL DEFAULT 0
);

CREATE INDEX ix_manufacturer_ubos_tenant_created
    ON manufacturer_management.manufacturer_ubos (tenant_id, created_at DESC, id);

CREATE TABLE manufacturer_management.manufacturer_ubo_audit (
    id                UUID PRIMARY KEY,
    ubo_id            UUID NOT NULL REFERENCES manufacturer_management.manufacturer_ubos(id),
    tenant_id         UUID NOT NULL,
    actor_person_id   UUID NOT NULL,
    actor_tenant_id   UUID NOT NULL,
    actor_username    TEXT NOT NULL,
    actor_client_id   TEXT NOT NULL,
    action            VARCHAR(32) NOT NULL CHECK (action = 'UBO_PROVISIONED'),
    correlation_id    TEXT NOT NULL,
    created_at        TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX ix_manufacturer_ubo_audit_tenant_created
    ON manufacturer_management.manufacturer_ubo_audit (tenant_id, created_at DESC, id);

CREATE FUNCTION manufacturer_management.prevent_ubo_audit_mutation() RETURNS trigger
    LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'manufacturer_ubo_audit is append-only';
END;
$$;

CREATE TRIGGER trg_manufacturer_ubo_audit_append_only
    BEFORE UPDATE OR DELETE ON manufacturer_management.manufacturer_ubo_audit
    FOR EACH ROW EXECUTE FUNCTION manufacturer_management.prevent_ubo_audit_mutation();

CREATE TABLE manufacturer_management.outbox_events (
    id             UUID PRIMARY KEY,
    aggregate_type VARCHAR(64) NOT NULL,
    aggregate_id   UUID NOT NULL,
    event_type     VARCHAR(128) NOT NULL,
    payload        JSONB NOT NULL,
    correlation_id TEXT NOT NULL,
    created_at     TIMESTAMPTZ NOT NULL DEFAULT now(),
    published_at   TIMESTAMPTZ
);

CREATE INDEX ix_manufacturer_outbox_pending
    ON manufacturer_management.outbox_events (created_at, id)
    WHERE published_at IS NULL;