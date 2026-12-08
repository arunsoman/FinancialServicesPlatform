CREATE TABLE back_office.user_management_audit (
    id                UUID PRIMARY KEY,
    tenant_id         UUID NOT NULL REFERENCES back_office.tenants(id),
    actor_person_id   UUID NOT NULL REFERENCES back_office.persons(id),
    target_person_id  UUID NOT NULL REFERENCES back_office.persons(id),
    target_username   VARCHAR(64) NOT NULL,
    role_key          VARCHAR(64) NOT NULL,
    operation         VARCHAR(24) NOT NULL CHECK (operation IN ('USER_CREATE','TENANT_ONBOARD')),
    correlation_id    TEXT NOT NULL,
    created_at        TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX ix_user_management_audit_tenant_created
    ON back_office.user_management_audit (tenant_id, created_at DESC, id);
CREATE INDEX ix_user_management_audit_target
    ON back_office.user_management_audit (target_person_id, created_at DESC);

CREATE FUNCTION back_office.prevent_user_management_audit_mutation() RETURNS trigger
    LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'user_management_audit is append-only';
END;
$$;

CREATE TRIGGER trg_user_management_audit_append_only
    BEFORE UPDATE OR DELETE ON back_office.user_management_audit
    FOR EACH ROW EXECUTE FUNCTION back_office.prevent_user_management_audit_mutation();