CREATE TABLE back_office.manufacturer_ubo_provisioning (
    id                 UUID PRIMARY KEY,
    case_id            UUID NOT NULL UNIQUE,
    tenant_id          UUID NOT NULL REFERENCES back_office.tenants(id),
    person_id          UUID NOT NULL REFERENCES back_office.persons(id),
    username           TEXT NOT NULL,
    role_key           TEXT NOT NULL,
    full_name          TEXT,
    email              TEXT,
    phone              TEXT,
    actor_person_id    UUID NOT NULL REFERENCES back_office.persons(id),
    actor_tenant_id    UUID NOT NULL REFERENCES back_office.tenants(id),
    actor_username     TEXT NOT NULL,
    actor_client_id    TEXT NOT NULL,
    correlation_id     TEXT NOT NULL,
    status             VARCHAR(16) NOT NULL DEFAULT 'PENDING'
                       CHECK (status IN ('PENDING','IN_FLIGHT','DELIVERED','FAILED_TERMINAL')),
    attempts           INT NOT NULL DEFAULT 0 CHECK (attempts BETWEEN 0 AND 3),
    next_attempt_at    TIMESTAMPTZ NOT NULL DEFAULT now(),
    last_attempt_at    TIMESTAMPTZ,
    delivered_at       TIMESTAMPTZ,
    last_error_code    VARCHAR(64),
    created_at         TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at         TIMESTAMPTZ NOT NULL DEFAULT now(),
    version            BIGINT NOT NULL DEFAULT 0,
    CHECK ((status = 'DELIVERED' OR status = 'FAILED_TERMINAL')
        OR (full_name IS NOT NULL AND email IS NOT NULL AND phone IS NOT NULL))
);

CREATE INDEX ix_manufacturer_ubo_pending
    ON back_office.manufacturer_ubo_provisioning (next_attempt_at, created_at, id)
    WHERE status IN ('PENDING','IN_FLIGHT');