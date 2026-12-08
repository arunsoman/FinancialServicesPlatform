# Architecture Chapter 2 — Identity & Security Model

**Parent Document:** [docs/architecture.md](../architecture.md)

---

## 1. Three Actor Types (`common/Actor`)

```mermaid
flowchart LR
    A[Actor record] --> P["PERSON<br/>human, roles from user_roles"]
    A --> M["MACHINE<br/>OAuth client (plugin), roles always EMPTY"]
    A --> D["DELEGATED<br/>machine acting for a person (Path D)"]
    A --> X["ACTING<br/>person acting as a tenant below home (act-as)"]
```

| Invariant | PERSON | MACHINE | DELEGATED | ACTING (act-as) |
|---|---|---|---|---|
| Can be maker of an approval | ✅ | ❌ | ❌ | ✅ — maker = the real `person_id` |
| Can be checker (four-eyes) | ✅ | ❌ | ❌ — service precondition in `ApprovalService`/`JournalService` | ✅ at real `person_id`; never on `PLUGIN:` rows |
| Permissions resolved from | RBAC rows | `client_grants` | min(person RBAC, plugin grants) | (person RBAC at home ∪ at target) ∩ target ceiling |
| Token carries | `sub`,`tid`,`uname`,`clid` | `clid`,`tid` | both + actor assertion | the person's own token; BFF adds `X-Act-As` (gateway forwards on the person plane) |
| Admitted on operations | `actors` incl. PERSON | `actors` incl. MACHINE | `actors` incl. DELEGATED | wherever PERSON is admitted |
| Audit row | `actor_id` | client | person + client | `actor_id` = real person, `acting_tenant_id` = home, `act_session_id` = session |

---

## 2. Token & Key Inventory

| Artifact | Signer | Verifier | Notes |
|---|---|---|---|
| Access JWT (RS256, aud `fsp-financial-api`) | IdP | gateway | claims `sub/tid/uname/clid/roles`, optional `cnf.jkt` for DPoP |
| DPoP proof (ES256, RFC 9449) | client (BFF / plugin) | gateway | binds htm+htu+iat+jti; gateway compares `jkt` to token's `cnf.jkt` |
| `private_key_jwt` client assertion (ES256) | BFF / plugins | IdP | FAPI 2.0 client auth |
| Actor assertion (`typ: fsp-actor+jwt`, ES256, 60 s) | **gateway** (audience `plugin:<code>`) | plugins, core | single-use `jti` budget; htm/htu bound; key `gateway-assertion.pem` |
| Internal credential | env `FSP_INTERNAL_CREDENTIAL` | core `ActorContextFilter` | static in Phase-0; replaced by short-lived audience-bound workload credentials in the FAPI2 slice |
| IdP signing key | — | — | mounted file, never in image |
| Catalog descriptor | ES256 by `CatalogDescriptorSigner` (portal-builder trust store) | gateway/CI | boot gate |

All cryptographic signing and verification utilities live in `backend/shared` (pure JCA, zero third-party crypto dependencies).

---

## 3. The Operation Catalog

- Every domain endpoint is annotated `@FspOperation(id = "journal.entry.create", permission = "je.create", risk = …)`.
- `OperationCatalog` inventories them **at boot**: duplicates, unclassified routes, or missing handlers fail startup.
- The catalog is published as an ES256-signed descriptor (`/internal/ops/catalog`).
- The gateway (`CatalogRouteTable`) watches it (60 s) and routes **only** published operations; an unknown path → `404 ROUTE_NOT_IN_CATALOG`. New plugin operations need zero RBAC migrations — they reuse catalog IDs; only grant rows change.

```mermaid
flowchart LR
    subgraph coreS["core at boot"]
        AN["@FspOperation annotations"] --> OP[OperationCatalog<br/>inventory + boot gate]
        OP --> DESC["/internal/ops/catalog<br/>ES256-signed descriptor"]
    end
    DESC -->|60 s watch| GW2["gateway CatalogRouteTable<br/>(the only routable set)"]
    GW2 -->|enforce| REQ[per-request routing]
```

---

## 4. Headers & the Trusted Hop

Inbound to BFF: all `x-fsp-*`, `authorization`, `cookie`, `forwarded` headers are stripped (`NEVER_PASSED`) and identity is re-issued *only* from the verified session/token. Gateway→core strips and re-issues `X-FSP-User-Id/Tenant-Id/Username/Client-Id` plus the internal credential. `ActorContextFilter` in core is the last line of defense and sets the MDC (`traceId/tenantId/userId`, cleared in `finally`).

```mermaid
flowchart LR
    subgraph BFFH["BFF ingress"]
        S1[strip x-fsp-*/Authorization/Cookie/Forwarded] --> S2[re-issue from session: Bearer + DPoP]
    end
    subgraph GWH["Gateway ingress"]
        S3[verify JWT + DPoP + catalog route] --> S4[strip client headers<br/>re-issue X-FSP-* + internal credential]
    end
    subgraph COREH["core admission"]
        S5[ActorContextFilter<br/>credential + headers → Actor<br/>MDC traceId/tenantId/userId]
    end
    S1 --> S2 --> S3 --> S4 --> S5
```

---

## 5. Per-Tenant IdP Policy

A tenant admin can override the default native IdP by setting `idp_configs.provider = THIRD_PARTY` (issuer URL etc.). Third-party identities federate via `idp_identities(issuer, subject) → person_id`; until the federation client lands, external logins surface `503 IDP_EXTERNAL_FEDERATION_PENDING`. Entitlements never move — RBAC stays in core.

## 6. Invited-user activation and legacy password change (F-8)

New invited identities — including the organization’s first-listed UBO, admin/checker,
and KYC customers — are created with a random 256-bit unusable secret whose only stored
form is a BCrypt hash. The IdP blocks sign-in until the person completes a one-time
activation at the hosted IdP page. For organization onboarding the UBO receives the
`TENANT_ADMIN` role and a single activation email containing the generated username and
activation link; no generated password or credential PDF is sent.

Legacy/bootstrap identities with `persons.password_must_change = true` use the separate
hosted password-change ticket below; this is not an OAuth password grant.

```mermaid
sequenceDiagram
    participant P as Person (browser)
    participant B as BFF (:8080 PAR)
    participant I as IdP (:8082)
    participant DB as persons table

    P->>B: GET /bff/auth/login
    B->>I: PAR (authorization_code, PKCE S256, state)
    I-->>P: /idp/login form
    P->>I: POST hosted /idp/authorize/callback (credentials stay at IdP)
    I->>DB: verify BCrypt + password_must_change = true
    I-->>P: hosted change form (short-lived ticket parks the PAR data)
    P->>I: POST /idp/password/complete (new password + confirm)
    I->>I: policy: 10–128 chars, ≠ current, confirm match
    I->>DB: password_hash ← bcrypt(new), password_must_change ← false
    I-->>P: 302 /bff/auth/callback?code&state&iss
    B->>I: authorization_code exchange (PKCE + DPoP + private_key_jwt)
    I-->>B: sender-constrained token; BFF stores it server-side
    B-->>P: HttpOnly SameSite=Lax session cookie
```

- **Invited accounts:** `PersonProvisioning.createInvitedPerson` generates a random secret,
  BCrypt-hashes it, and relies on activation/contact verification; no plaintext password
  column is populated and `FSP_PERSON_PASSWORD` is not used for these accounts.
- **Legacy bootstrap flag:** `persons.password_must_change` remains the explicit gate for
  older seeded/bootstrap users; the hosted IdP owns the password check and change.
- **No ROPC:** `/idp/token` rejects `grant_type=password`; hosted credentials are verified
  only in the IdP authorization flow. Core and the BFF never receive the password.
- **Ticket semantics:** the change ticket (`ParService.PasswordChangeTicket`) parks the PAR
  request for 10 minutes, is re-readable across validation failures (policy / mismatch /
  same-as-current re-render the form), and is strictly consumed once on success.
- **FAPI 2.0 note:** the hosted change surface is pre-authentication; it carries no bearer
  material and issues the standard authorization code through the existing PAR/PKCE/DPoP
  pipeline afterwards — the FAPI2 slice does not need to special-case it.

## 7. Self-service password reset & MFA codes through the notification channels (V30)

Both features deliver through the notification EMAIL/SMS transports (chapter 12 §12.9
owns the transport contract; this section owns the IDENTITY semantics). Split:

* **Auth logic + secrets live at the IdP** (core-migrated `public` tables, like V6):
  `password_resets` (hashed single-use token, 15 min, ≤5 confirm attempts, one live
  reset per person), `mfa_challenges` (hashed OTP, 5 min, ≤3 attempts, 60 s issuance
  cooldown), `user_mfa` (the enrolment itself — no row = MFA off).
* **Transports live at the notify plane**: the IdP never renders or sends — it renders
  the message and parks one row on `fsp_notifications.auth_dispatches` (+ one
  `Notification.AuthDispatchRequired` outbox evidence row, same transaction); core's
  `AuthDispatchDispatcher` delivers via the same SMTP/SMS beans as F-12 and purges the
  secret-bearing text on claim. Contacts are read from the canonical `persons` row at
  send time — the dispatch row never stores them.

Flows:

```mermaid
sequenceDiagram
    participant P as Person (browser)
    participant B as BFF (:8080)
    participant I as IdP (:8082)
    participant N as Notify core (:8081)
    P->>B: forgot password
    B->>I: POST /idp/password/reset-request {username}
    I->>DB: password_resets row (token SHA-256) + auth_dispatches + outbox — 204 ALWAYS
    N->>N: AuthDispatchDispatcher → SMTP (reset link, 15 min, SMS deliberately NOT used)
    P->>I: POST /idp/password/reset-confirm {token, newPassword}
    I->>DB: bcrypt(new), password_must_change=false, token consumed
```

MFA is part of the hosted authorization flow; there is no native password grant:

* After the hosted IdP form verifies the password, an enrolled `user_mfa` factor causes
  an OTP challenge to be dispatched to the enrolled channel (EMAIL or SMS). Re-requests
  inside the 60 s cooldown reuse the live challenge (no SMS pumping).
* The IdP parks the PAR in an `MfaTicket` and renders a code-entry page; successful
  `POST /idp/mfa/verify` resumes the PAR and issues an authorization code.
* Enrolment (authenticated self-service through the BFF session): `GET /idp/mfa` →
  `{channel, hasEmail, hasPhone}` (never raw contacts); `PUT /idp/mfa {channel}` sends
  a confirmation code TO the chosen channel (possession proof);
  `POST /idp/mfa/confirm {code}` writes the row; `DELETE /idp/mfa {password}` requires
  the current password (knowledge proof for removing the factor).

FAPI/SCA posture: secrets only as SHA-256 hashes at rest; all codes/links single-use
with bounded attempts; reset requests answer 204 regardless of account existence (RFC
9700 anti-enumeration); the sweepers log purpose/person/outcome only — never addresses,
codes or message text (AGENTS §2c). The browser remains on the hosted IdP for password
and MFA entry; the BFF receives only the authorization callback and owns the resulting
server-side token/session. Remaining work: the `/#/reset` convenience route, distributed
rate-limit hardening beyond per-challenge caps, and TOTP/WebAuthn as additional factors.
