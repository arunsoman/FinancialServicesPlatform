-- #21 Phase 4a (ADR-0001 §8.5): the staff sign-in desk, idp-workforce, gets its own schema.
--
-- Same IdP code as the customer IdP, its own tables. Its role (fsp_idp_wf_app) can use this schema
-- and nothing else, and no other role can use this schema. A dump of the customer IdP or of
-- Engagement therefore holds no staff password hash and no staff passkey.
--
-- Plane: Back Office. No foreign key leaves the schema (ADR-0001 §2 rule 4).

CREATE SCHEMA IF NOT EXISTS idp_workforce;

-- Staff organisation(s): the platform root only. Same columns the IdP reads for the customer IdP.
CREATE TABLE idp_workforce.tenants (
    id               uuid PRIMARY KEY,
    parent_tenant_id uuid,
    hierarchy_path   text NOT NULL,
    type             text NOT NULL,
    sub_type         text,
    status           text NOT NULL,
    legal_name       text NOT NULL
);

-- Staff directory. person_id equals the person's Engagement id, so core's PDP and four-eyes see
-- one person; the credential lives only here.
CREATE TABLE idp_workforce.persons (
    id                   uuid PRIMARY KEY,
    tenant_id            uuid NOT NULL REFERENCES idp_workforce.tenants(id),
    username             text NOT NULL UNIQUE,
    full_name            text NOT NULL,
    password_hash        text NOT NULL,
    password_must_change boolean NOT NULL DEFAULT false,
    status               text NOT NULL,
    is_applicant         boolean NOT NULL DEFAULT false,
    email                text,
    phone                text,
    primary_contact      text,
    contact_verified_at  timestamptz,
    is_customer          boolean NOT NULL DEFAULT false,
    version              bigint NOT NULL DEFAULT 0,
    created_at           timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE idp_workforce.idp_configs (
    tenant_id      uuid PRIMARY KEY REFERENCES idp_workforce.tenants(id) ON DELETE CASCADE,
    provider       varchar(32) NOT NULL DEFAULT 'FSP_NATIVE',
    issuer_url     varchar(512),
    audience       varchar(255),
    client_id      varchar(255),
    jwks_uri       varchar(512),
    policy_version integer NOT NULL DEFAULT 0,
    updated_by     uuid,
    updated_at     timestamptz NOT NULL DEFAULT now(),
    -- staff never federate: the staff IdP is the only sign-in desk for the Back Office
    CONSTRAINT idp_wf_provider_native CHECK (provider = 'FSP_NATIVE')
);

CREATE TABLE idp_workforce.idp_identities (
    identity_id uuid PRIMARY KEY,
    issuer      varchar(512) NOT NULL,
    subject     varchar(512) NOT NULL,
    person_id   uuid NOT NULL REFERENCES idp_workforce.persons(id) ON DELETE CASCADE,
    tenant_id   uuid NOT NULL,
    created_at  timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT uq_idp_wf_identity UNIQUE (issuer, subject)
);

CREATE TABLE idp_workforce.idp_refresh_tokens (
    id           uuid PRIMARY KEY,
    token_hash   varchar(64) NOT NULL UNIQUE,
    person_id    uuid NOT NULL REFERENCES idp_workforce.persons(id),
    tenant_id    uuid NOT NULL REFERENCES idp_workforce.tenants(id),
    client_id    text NOT NULL,
    jkt          text NOT NULL,
    issued_at    timestamptz NOT NULL DEFAULT now(),
    expires_at   timestamptz NOT NULL,
    last_used_at timestamptz,
    revoked_at   timestamptz,
    revoke_reason text
);
CREATE INDEX ix_idp_wf_refresh_live ON idp_workforce.idp_refresh_tokens (person_id) WHERE revoked_at IS NULL;

-- Kept only so the shared IdP code maps the same entities; staff use passkeys, never these codes.
CREATE TABLE idp_workforce.mfa_challenges (
    id          uuid PRIMARY KEY,
    person_id   uuid NOT NULL REFERENCES idp_workforce.persons(id),
    purpose     varchar(12) NOT NULL CHECK (purpose IN ('LOGIN', 'ENROLMENT')),
    channel     varchar(5) NOT NULL CHECK (channel IN ('EMAIL', 'SMS')),
    code_hash   char(64) NOT NULL,
    expires_at  timestamptz NOT NULL,
    consumed_at timestamptz,
    attempts    integer NOT NULL DEFAULT 0,
    created_at  timestamptz NOT NULL DEFAULT now()
);
CREATE TABLE idp_workforce.user_mfa (
    person_id  uuid PRIMARY KEY REFERENCES idp_workforce.persons(id),
    channel    varchar(5) NOT NULL CHECK (channel IN ('EMAIL', 'SMS')),
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now()
);

-- Enrolment links (purpose ACTIVATION): set a password and register a passkey.
CREATE TABLE idp_workforce.password_resets (
    id          uuid PRIMARY KEY,
    person_id   uuid NOT NULL REFERENCES idp_workforce.persons(id),
    token_hash  char(64) NOT NULL,
    expires_at  timestamptz NOT NULL,
    consumed_at timestamptz,
    attempts    integer NOT NULL DEFAULT 0,
    created_at  timestamptz NOT NULL DEFAULT now(),
    purpose     varchar(10) NOT NULL DEFAULT 'RESET' CHECK (purpose IN ('RESET', 'ACTIVATION')),
    channel     varchar(5) NOT NULL DEFAULT 'EMAIL' CHECK (channel IN ('EMAIL', 'SMS'))
);
CREATE UNIQUE INDEX uq_idp_wf_reset_pending ON idp_workforce.password_resets (person_id) WHERE consumed_at IS NULL;

CREATE TABLE idp_workforce.oauth_clients (
    client_id       varchar(128) PRIMARY KEY,
    client_type     varchar(16) NOT NULL DEFAULT 'MACHINE' CHECK (client_type IN ('PERSON_APP', 'MACHINE')),
    jwks            jsonb NOT NULL,
    grant_types     jsonb NOT NULL DEFAULT '["client_credentials"]',
    status          varchar(16) NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE', 'SUSPENDED', 'DEACTIVATED')),
    owner_tenant_id uuid NOT NULL REFERENCES idp_workforce.tenants(id) ON DELETE CASCADE,
    token_ttl_s     integer NOT NULL DEFAULT 300,
    created_at      timestamptz NOT NULL DEFAULT now(),
    updated_at      timestamptz NOT NULL DEFAULT now()
);
CREATE TABLE idp_workforce.client_grants (
    client_id               varchar(128) NOT NULL REFERENCES idp_workforce.oauth_clients(client_id) ON DELETE CASCADE,
    owner_tenant_id         uuid NOT NULL REFERENCES idp_workforce.tenants(id) ON DELETE CASCADE,
    operation_or_permission varchar(128) NOT NULL,
    kind                    varchar(16) NOT NULL DEFAULT 'MACHINE',
    granted_by              uuid,
    created_at              timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (client_id, owner_tenant_id, operation_or_permission, kind)
);

-- Staff passkeys (WebAuthn). The public key is the only copy anywhere: no other role can read it.
CREATE TABLE idp_workforce.passkeys (
    id              uuid PRIMARY KEY,
    person_id       uuid NOT NULL REFERENCES idp_workforce.persons(id) ON DELETE CASCADE,
    credential_id   bytea NOT NULL UNIQUE,
    attested_credential_data bytea NOT NULL,   -- webauthn4j AttestedCredentialData: AAGUID + credential id + COSE public key
    aaguid          uuid NOT NULL,
    sign_count      bigint NOT NULL DEFAULT 0,
    transports      text,
    label           text NOT NULL,
    created_at      timestamptz NOT NULL DEFAULT now(),
    last_used_at    timestamptz,
    version         bigint NOT NULL DEFAULT 0
);
CREATE INDEX ix_idp_wf_passkeys_person ON idp_workforce.passkeys (person_id);

-- Staff sign-in audit, append-only (the role gets INSERT only).
CREATE TABLE idp_workforce.audit_log (
    id                bigserial PRIMARY KEY,
    actor_id          uuid,
    checker_id        uuid,
    tenant_id         uuid,
    book_id           uuid,
    action_type       text NOT NULL,
    resource_type     text NOT NULL,
    resource_id       text,
    before_state_hash text,
    after_state_hash  text,
    correlation_id    text NOT NULL,
    ip_address        text,
    client_id         text,
    simulated         boolean NOT NULL DEFAULT false,
    timestamp_utc     timestamptz NOT NULL DEFAULT now()
);

-- Bootstrap: today's staff are the persons of the platform root. They move to the staff desk with
-- their current password; they cannot sign in until they enrol a passkey through a one-time link.
INSERT INTO idp_workforce.tenants (id, parent_tenant_id, hierarchy_path, type, sub_type, status, legal_name)
SELECT t.id, t.parent_tenant_id, t.hierarchy_path, t.type, t.sub_type, t.status, coalesce(t.legal_name, 'Platform')
  FROM engagement.tenants t
 WHERE t.parent_tenant_id IS NULL;

INSERT INTO idp_workforce.persons (id, tenant_id, username, full_name, password_hash, password_must_change,
                                   status, email, phone, primary_contact, contact_verified_at)
SELECT p.id, p.tenant_id, p.username, p.full_name, p.password_hash, p.password_must_change,
       p.status, p.email, p.phone, p.primary_contact, p.contact_verified_at
  FROM engagement.persons p
  JOIN engagement.tenants t ON t.id = p.tenant_id
 WHERE t.parent_tenant_id IS NULL;

-- The customer IdP must not hold a usable staff password any more: an Engagement dump would
-- otherwise hand over the hash. '!' is not a bcrypt hash, so nothing can ever match it.
UPDATE engagement.persons p
   SET password_hash = '!staff-signs-in-at-idp-workforce'
  FROM engagement.tenants t
 WHERE t.id = p.tenant_id AND t.parent_tenant_id IS NULL;
