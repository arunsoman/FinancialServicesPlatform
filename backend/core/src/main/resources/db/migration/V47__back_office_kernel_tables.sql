-- Issue #21 Phase 3 step 3 — the split (ADR-0001 §5.1, §8.2).
--
-- core-backoffice becomes its own service with its own database role (fsp_bo_app, back_office
-- only). It therefore needs its own copy of the four kernel tables §5.1 splits per plane, and its
-- own record of the people it shows and checks — it can no longer read engagement.persons.
--
-- * back_office.approval_requests / audit_log / outbox_events / idempotency_records: same shape as
--   Engagement's. No foreign key to persons or oauth_clients (other plane); tenant_id references
--   the Back Office's own tenant_registry.
-- * Money approvals (JE_POSTING, BANK_ACCOUNT_CREATE, INVOICE_VOID) move here, history included,
--   so bank_accounts.approval_id and invoices.void_approval_id get their foreign keys back (V45
--   had to drop them). Audit history stays where it was written: audit is append-only.
-- * back_office.person_directory: id, tenant, username, full name, checker flag, status — fed by
--   versioned Person.StateChanged events from Engagement's outbox, exactly like tenant_registry.
--   Phase 5 replaces "checker flag from Engagement" with money_actors + passkey signatures.
--
-- Undo (break-glass, tested): infrastructure/db/rollback/V47__back_office_kernel_tables.undo.sql

-- ---------------------------------------------------------------- kernel tables, Back Office copy
CREATE TABLE back_office.approval_requests (
    id                 uuid PRIMARY KEY,
    tenant_id          uuid        NOT NULL REFERENCES back_office.tenant_registry (id),
    operation_type     text        NOT NULL,
    target_resource_id uuid,
    payload_hash       text        NOT NULL,
    maker_id           uuid        NOT NULL,
    checker_id         uuid,
    status             text        NOT NULL DEFAULT 'PENDING_CHECKER',
    reason             text,
    requested_at       timestamptz NOT NULL DEFAULT now(),
    decided_at         timestamptz,
    version            bigint      NOT NULL DEFAULT 0,
    payload            text,
    client_id          varchar(128)
);
CREATE INDEX idx_bo_approvals_status ON back_office.approval_requests (tenant_id, status);
CREATE INDEX ix_bo_approvals_client_id ON back_office.approval_requests (client_id);
CREATE UNIQUE INDEX ux_bo_approvals_pending_target ON back_office.approval_requests (operation_type, target_resource_id)
    WHERE status = 'PENDING_CHECKER';

CREATE TABLE back_office.audit_log (
    id               bigserial PRIMARY KEY,
    actor_id         uuid,
    checker_id       uuid,
    tenant_id        uuid,
    book_id          uuid,
    action_type      text        NOT NULL,
    resource_type    text        NOT NULL,
    resource_id      text,
    before_state_hash text,
    after_state_hash text,
    correlation_id   text        NOT NULL,
    ip_address       text,
    client_id        text,
    simulated        boolean     NOT NULL DEFAULT false,
    timestamp_utc    timestamptz NOT NULL DEFAULT now(),
    acting_tenant_id uuid,
    act_session_id   varchar(36)
);
CREATE INDEX idx_bo_audit_correlation ON back_office.audit_log (correlation_id);
CREATE INDEX idx_bo_audit_resource ON back_office.audit_log (resource_type, resource_id);
CREATE INDEX idx_bo_audit_tenant_time ON back_office.audit_log (tenant_id, timestamp_utc DESC);

CREATE TABLE back_office.outbox_events (
    id                    bigserial PRIMARY KEY,
    aggregate_type        text        NOT NULL,
    aggregate_id          uuid        NOT NULL,
    event_name            text        NOT NULL,
    payload               jsonb       NOT NULL,
    correlation_id        text        NOT NULL,
    created_at            timestamptz NOT NULL DEFAULT now(),
    published_at          timestamptz,
    plane_delivered_at    timestamptz,
    plane_attempts        integer     NOT NULL DEFAULT 0,
    plane_next_attempt_at timestamptz,
    plane_last_error      text
);
CREATE INDEX idx_bo_outbox_plane_pending ON back_office.outbox_events (id) WHERE plane_delivered_at IS NULL;
CREATE INDEX idx_bo_outbox_unpublished ON back_office.outbox_events (published_at) WHERE published_at IS NULL;

CREATE TABLE back_office.idempotency_records (
    id            uuid PRIMARY KEY,
    user_id       uuid         NOT NULL,
    request_key   varchar(128) NOT NULL,
    method        varchar(10)  NOT NULL,
    path          varchar(255) NOT NULL,
    request_hash  varchar(64)  NOT NULL,
    state         varchar(16)  NOT NULL CONSTRAINT ck_bo_idem_state CHECK (state IN ('PENDING', 'DONE')),
    status_code   integer,
    content_type  varchar(100),
    response_body bytea,
    created_at    timestamptz  NOT NULL DEFAULT now(),
    completed_at  timestamptz
);
CREATE UNIQUE INDEX ux_bo_idempotency_user_key ON back_office.idempotency_records (user_id, request_key);
CREATE INDEX ix_bo_idempotency_created ON back_office.idempotency_records (created_at);

-- ---------------------------------------------------------------- money approvals move to the Back Office
-- The registry must know every tenant a money approval names (it does: V45 back-filled it, V46 keeps it fed).
INSERT INTO back_office.approval_requests
       (id, tenant_id, operation_type, target_resource_id, payload_hash, maker_id, checker_id, status,
        reason, requested_at, decided_at, version, payload, client_id)
SELECT id, tenant_id, operation_type, target_resource_id, payload_hash, maker_id, checker_id, status,
       reason, requested_at, decided_at, version, payload, client_id
  FROM engagement.approval_requests
 WHERE operation_type IN ('JE_POSTING', 'BANK_ACCOUNT_CREATE', 'INVOICE_VOID');

DELETE FROM engagement.approval_requests
 WHERE operation_type IN ('JE_POSTING', 'BANK_ACCOUNT_CREATE', 'INVOICE_VOID');

ALTER TABLE back_office.bank_accounts
    ADD CONSTRAINT bank_accounts_approval_id_fkey FOREIGN KEY (approval_id) REFERENCES back_office.approval_requests (id);
ALTER TABLE back_office.invoices
    ADD CONSTRAINT invoices_void_approval_id_fkey FOREIGN KEY (void_approval_id) REFERENCES back_office.approval_requests (id);

-- ---------------------------------------------------------------- the Back Office's own directory of people
CREATE TABLE back_office.person_directory (
    id             uuid PRIMARY KEY,
    tenant_id      uuid        NOT NULL,
    username       text        NOT NULL,
    full_name      text,
    is_checker     boolean     NOT NULL DEFAULT false,
    status         text        NOT NULL,
    source_event   bigint      NOT NULL DEFAULT 0,   -- id of the last applied Person.StateChanged
    projected_at   timestamptz NOT NULL DEFAULT now()
);
INSERT INTO back_office.person_directory (id, tenant_id, username, full_name, is_checker, status, source_event)
SELECT id, tenant_id, username, full_name, is_checker, status, 0 FROM engagement.persons;

-- Engagement writes only its own outbox; the Back Office applies the event when it arrives (as V46).
-- SECURITY DEFINER: the IdP updates persons (activation sets status) but has no grant on the outbox,
-- and must not get one. The function runs as the schema owner, with a fixed search_path, and can do
-- exactly one thing: append this event. The Back Office orders person events by outbox id (a
-- person's row lock serialises its updates, so ids grow in commit order per person).
CREATE FUNCTION engagement.emit_person_state() RETURNS trigger
    LANGUAGE plpgsql SECURITY DEFINER SET search_path = pg_catalog AS $$
DECLARE
    p engagement.persons;
BEGIN
    IF TG_OP = 'DELETE' THEN
        p := OLD;
    ELSE
        p := NEW;
    END IF;
    IF TG_OP = 'UPDATE'
       AND (OLD.tenant_id, OLD.username, OLD.full_name, OLD.is_checker, OLD.status)
           IS NOT DISTINCT FROM
           (NEW.tenant_id, NEW.username, NEW.full_name, NEW.is_checker, NEW.status) THEN
        RETURN NULL;   -- nothing the Back Office keeps has changed (password, MFA, contact...)
    END IF;
    INSERT INTO engagement.outbox_events (aggregate_type, aggregate_id, event_name, payload, correlation_id)
    VALUES ('Person', p.id, 'Person.StateChanged',
            jsonb_build_object('op', TG_OP, 'personId', p.id, 'tenantId', p.tenant_id, 'username', p.username,
                               'fullName', p.full_name, 'isChecker', p.is_checker, 'status', p.status,
                               'version', p.version),
            coalesce(nullif(current_setting('fsp.correlation_id', true), ''), 'person-state-trigger'));
    RETURN NULL;
END $$;

CREATE TRIGGER persons_emit_state
    AFTER INSERT OR UPDATE OR DELETE ON engagement.persons
    FOR EACH ROW EXECUTE FUNCTION engagement.emit_person_state();
