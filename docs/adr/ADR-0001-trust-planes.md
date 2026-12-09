# ADR-0001 · Two trust planes: Back Office (money) and Engagement (people)

**Status:** Proposed. Phase 0 of issue #21.  
**Date:** 2026-12-09  
**Issue:** #21 (refines #17 §4, affects #19)  
**Code read at:** `staging` `34b803c`

## 1. Context

Today one PostgreSQL user, `fsp`, owns every core table. That user is also the database superuser (`infrastructure/docker-compose.yml`), and the IdP and the BFF use it too.

The consequence: an IdP or portal compromise gives read and write access to the ledger, journals, bank accounts and invoices (#21 §2, F1–F5).

**Goal:** money data stays safe even when a portal, the KYC data or the IdP is fully compromised.

## 2. Decision

The platform is split into two trust planes. Each table, service and endpoint belongs to **exactly one** of them.

| | **Back Office** (high trust) | **Engagement** (lower trust) |
|---|---|---|
| Holds | ledger, journals, books, GL accounts, accounting periods, bank accounts (payees), invoices and payments, money approvals, money audit, PSP, EMI, recon, TigerBeetle | org portals, KYC, customers and persons, users, roles, menus, notifications, plugins, the customer IdP |
| Who uses it | back-office staff (admin console) | org users, customers |
| Identity | `idp-workforce`: own keys, passkey (WebAuthn) required | `idp-customer` (today's IdP) |
| Can reach | its own database, TigerBeetle, PSP/EMI rails | its own database and the Back Office **command API only** |

Rules:

1. **Trust flows one way.** Back Office treats every inbound call as a request and decides on its own data.
2. **Engagement → Back Office:** commands only, through the command API, over mTLS with workload identity.
   - Money-moving commands carry a WebAuthn transaction signature. The public key is stored only in Back Office.
3. **Back Office → Engagement:** events only, through the outbox, into read models. Engagement never queries Back Office tables.
4. **No foreign key crosses a plane.** References are plain IDs, kept consistent by events.
5. **One database role per service per plane.**
   - No application uses a superuser or owns its tables.
   - Each schema has an owner role used only by Flyway at deploy time.
6. **The plane is fixed at build time.**
   - Set by `-Pfsp.plane=backoffice|engagement` and `VITE_FSP_PLANE`.
   - Written into the jar manifest (`FSP-Plane`).
   - Checked at start-up against the DB role, the workload certificate and the trusted issuer. Any mismatch stops the service.

## 3. Owner decisions (#21 §7)

The owner set the build order on 2026-12-09: #21 first, then #17 and #19. #21 §7's recommendations are adopted as written:

| # | Decision |
|---|---|
| 1 | Back-office staff identity: a **separate IdP instance** (same code, `plane=backoffice` build), with its own keys and its own database role |
| 2 | Database: strict roles now (Phase 1). **Separate Postgres cluster** for Back Office as the end state (Phase 6). |
| 3 | Transaction signing for org users: required for **new payees** and for **any amount above a per-tenant threshold**. Below that, limits and velocity checks apply. |
| 4 | Org users, roles and menus live in **Engagement**. Back-office staff, their roles and money approvals live in **Back Office**. |
| 5 | The admin console gets **its own origin**: separate cookies, CSP and session store. |

## 4. Services

| Service (today) | Plane | Artifact(s) after Phase 3 |
|---|---|---|
| `backend/core` | **split** | `core-backoffice` (ledger, journal, billing, bank accounts, money approvals) · `core-engagement` (everything else) |
| `backend/idp` | **split** | `idp-workforce` (Back Office) · `idp-customer` (Engagement) |
| `backend/bff` | **split** | `bff-backoffice` (admin console origin) · `bff-portal` (org portal origins) |
| `backend/gateway` | **split** | `gateway-backoffice` · `gateway-portal` |
| `backend/psp` | Back Office | `psp` |
| `backend/emi` | Back Office | `emi` |
| `backend/recon` | Back Office | `recon` |
| `backend/plugins/kyc` | Engagement | `plugin-kyc` |
| `backend/plugins/inventory` | Engagement | `plugin-inventory` (its money moves go through the command API) |
| `backend/manufacturer-management` (#17) | Engagement | `manufacturer-management` |
| TigerBeetle | Back Office | Reachable only from `core-backoffice`, `psp` and `emi` |
| `frontend` `admin.html` | Back Office | Its own origin through `bff-backoffice` |
| `frontend` org portals | Engagement | Through `bff-portal` |

## 5. Tables

### 5.1 core database (`fsp`): today all in `public`, owned by `fsp`

| Table | Plane | Target schema | Notes |
|---|---|---|---|
| `books` | Back Office | `back_office` | |
| `gl_accounts` | Back Office | `back_office` | |
| `accounting_periods` | Back Office | `back_office` | |
| `journal_entries` | Back Office | `back_office` | |
| `journal_lines` | Back Office | `back_office` | |
| `bank_accounts` | Back Office | `back_office` | Payees. Changed only by the Back Office staff four-eyes flow (#21 §5.5, #19). |
| `invoices` | Back Office | `back_office` | The portal requests through the command API and reads a projection. |
| `invoice_lines` | Back Office | `back_office` | |
| `invoice_payments` | Back Office | `back_office` | |
| `invoice_number_seq` | Back Office | `back_office` | |
| `sku_order` | Back Office | `back_office` | Drives an EMI money saga (`EmiMoneyClient`). |
| `approval_requests` | **split** | `back_office.money_approvals` · `engagement.approval_requests` | Money op types (JE, bank account, invoice, plugin money ops) move to Back Office. User, role, KYC and layout op types stay. |
| `audit_log` | **split** | `back_office.audit_log` · `engagement.audit_log` | One append-only audit per plane |
| `outbox_events` | **split** | `back_office.outbox_events` · `engagement.outbox_events` | One outbox per plane |
| `idempotency_records` | **split** | one per plane | |
| `tenants` | Engagement (owner) | `engagement` | Back Office keeps **its own projection** `back_office.tenant_registry`: id, parent, hierarchy_path, type, sub_type, status, `money_active`, `bank_details_confirmed` (#19). It is fed by `Tenant.*` events. |
| `persons` | Engagement | `engagement` | Back Office keeps `back_office.money_actors` (person_id, tenant_id, money roles, passkey credential IDs). It is fed by events and filled by a Back Office passkey sign-up step. |
| `roles` | Engagement | `engagement` | Money permissions become *request* rights only. Back Office decides from `money_actors`. |
| `permissions` | Engagement | `engagement` | |
| `role_permissions` | Engagement | `engagement` | |
| `user_roles` | Engagement | `engagement` | |
| `role_menu_grants` | Engagement | `engagement` | |
| `branches` | Engagement | `engagement` | |
| `departments` | Engagement | `engagement` | |
| `act_as_sessions` | Engagement | `engagement` | Back Office never honours act-as for money signing. |
| `ui_widgets` | Engagement | `engagement` | |
| `ui_layouts` | Engagement | `engagement` | |
| `notifications` | Engagement | `fsp_notifications` | Already in its own Engagement schema. |
| `push_subscriptions` | Engagement | `fsp_notifications` | Already in its own Engagement schema. |
| `fsp_notifications.auth_dispatches` | Engagement | `fsp_notifications` | |
| `fsp_notifications.notification_channel_prefs` | Engagement | `fsp_notifications` | |
| `plugin_types` | Engagement | `engagement` | PSP and EMI plugin rows are registry metadata only. Money happens in `psp`/`emi`. |
| `plugin_installations` | Engagement | `engagement` | |
| `plugin_installation_gates` | Engagement | `engagement` | |
| `plugin_opt_choices` | Engagement | `engagement` | |
| `plugin_event_subscriptions` | Engagement | `engagement` | |
| `plugin_event_feed` | Engagement | `engagement` | |
| `plugin_event_cursors` | Engagement | `engagement` | |
| `oauth_clients` | Engagement | `idp_customer` | Each IdP instance gets its own schema and role. |
| `client_grants` | Engagement | `idp_customer` | |
| `idp_configs` | Engagement | `idp_customer` | |
| `idp_identities` | Engagement | `idp_customer` | |
| `idp_refresh_tokens` | Engagement | `idp_customer` | |
| `password_resets` | Engagement | `idp_customer` | Replaced by the Secure Link Gateway (#17/#19 decisions). |
| `user_mfa` | Engagement | `idp_customer` | |
| `mfa_challenges` | Engagement | `idp_customer` | |
| `spring_session`, `spring_session_attributes` (BFF, PR #14) | per BFF | `bff_portal` · `bff_backoffice` | |
| `flyway_schema_history` | per schema owner | | |

`idp-workforce` gets its own schema `idp_workforce` with the same table set (staff only) and a passkey credentials table.

### 5.2 Separate databases

| Database | Plane | Owner role (Flyway) | App role |
|---|---|---|---|
| `fsp_psp` (all tables) | Back Office | `fsp_psp_owner` | `fsp_psp` |
| `fsp_emi` (all tables) | Back Office | `fsp_emi_owner` | `fsp_emi` |
| `fsp_plugin_kyc` (all tables) | Engagement | `fsp_plugin_kyc_owner` | `fsp_plugin_kyc` |
| `fsp_plugin_inventory` (all tables) | Engagement | `fsp_plugin_inventory_owner` | `fsp_plugin_inventory` |

## 6. Endpoints (core controllers)

| Controller | Plane | Notes |
|---|---|---|
| `LedgerController` | Back Office | |
| `JournalController` | Back Office | All POSTs are money commands. |
| `BankAccountController` | Back Office | |
| `InvoiceController` | Back Office | `issue`, `payments`, `confirm`, `void` are money commands. |
| `SkuOrderController` | Back Office | |
| `ApprovalController` | **split** | Money approvals → Back Office. The rest → Engagement. |
| `PluginApprovalController` | Engagement | |
| `AuditController` | **split** | One per plane |
| `CatalogController` | both | One route catalog per artifact |
| `TenantController` | Engagement | Emits `Tenant.*` events |
| `TenantChildrenController` | Engagement | |
| `TenantSubtreeController` | Engagement | |
| `TenantVerificationController` | Engagement | Emits `Tenant.Verified`. Back Office decides money activation (#19). |
| `CustomerController` | Engagement | |
| `UserAdminController` | Engagement | |
| `RbacController` | Engagement | |
| `RoleAdminController` | Engagement | |
| `OrgUnitController` | Engagement | |
| `ActAsController` | Engagement | |
| `InternalActAsController` | Engagement | |
| `NotificationController` | Engagement | |
| `ReconPageController` | Engagement | |
| `Plugin*Controller` | Engagement | |
| `AuthzDecisionController` | Engagement | |
| `UiHarnessController` | Engagement | |
| *new* Back Office command API | Back Office | The only inbound path from Engagement (Phase 5) |

Read paths that portals use today (balances, statements, invoice lists) move to Engagement read models fed by Back Office events (Phase 4b; see §8.5).

## 7. Threat model (STRIDE) for the four #21 scenarios

| Scenario | S | T | R | I | D | E | Control that stops it (phase) |
|---|---|---|---|---|---|---|---|
| **Portal RCE** (code execution in an Engagement service) | Forges actor headers | Tries to write ledger rows | — | Reads Engagement data | Floods the command API | Uses Engagement DB credentials | No Back Office DB grants (1); separate network (6); command API re-authorises on its own data, plus limits (5); a money command without a passkey signature fails (5) |
| **IdP database dump** | Forges org maker and checker tokens | — | — | Password hashes and refresh tokens exposed | — | Forged checker approves money | Back Office ignores customer-IdP claims for authorisation (4, 5); passkey keys live only in Back Office (5); staff use `idp-workforce` (4) |
| **Stolen Engagement DB credentials** | — | Edits `roles` / `persons` | Edits audit | Reads KYC | — | Grants self money permission | IdP role cannot see the ledger (1); Back Office decides from `money_actors`, not `roles` (5); audit is per plane and append-only (2) |
| **Forged org-checker token** | Impersonates a checker | — | — | — | — | Approves its own maker request | Back Office checks four-eyes at `person_id` plus a passkey signature from the real checker (5) |

## 8. Phases (from #21 §6) and proof

| Phase | Done when |
|---|---|
| 0 · This ADR | Merged; every table above is in exactly one plane |
| 1 · Database least privilege | A CI test connects as each app role: Engagement roles are denied `SELECT`/`UPDATE` on every Back Office table, and the IdP role cannot see the ledger |
| 2 · Schema split by plane | A `pg_constraint` test fails on any cross-plane foreign key; row-count snapshot and rollback test. **Done:** `V45__plane_schemas.sql`, proven by `PlaneSchemaSplitTest` (see §8.1) |
| 3 · Build-time plane | An Engagement jar contains no ledger classes; the wrong DB role, certificate or issuer stops start-up |
| 4 · Separate identities | A customer-IdP token is rejected by every Back Office endpoint; staff cannot sign in without a passkey |
| 5 · Command API + transaction signing | With a forged org maker+checker session and no signature, no money command succeeds |
| 6 · Network + secrets | Back Office Postgres and TigerBeetle are unreachable from every Engagement container |
| 7 · Red team | Every scenario in §7 fails to read or change transaction data |

### 8.1 Phase 2 as built

- `V45__plane_schemas.sql` moves every core table into `back_office`, `engagement` or `idp_customer` exactly as §5.1 says. The `fsp_notifications` tables stay where they are, and only `flyway_schema_history` stays in `public`.
- The four tables §5.1 splits per plane (`approval_requests`, `audit_log`, `outbox_events`, `idempotency_records`) sit in `engagement` until Phase 3. Core is still one service, so a second copy would have no writer. The Back Office gets its own copies when its service is cut out.
- **Cross-plane foreign keys removed.** The money tables that referenced `tenants` (`books`, `bank_accounts`, `invoices` buyer and seller, `invoice_number_seq`) now reference `back_office.tenant_registry`, with the same delete rule. `bank_accounts.approval_id` and `invoices.void_approval_id` keep their values but no longer have a foreign key; Phase 3 points them at `back_office.money_approvals`.
- **`back_office.tenant_registry`** is the Back Office's own copy of tenants. In V45 a trigger on `engagement.tenants` wrote it directly. **Since V46 (Phase 3 step 2) it is event-fed:** the trigger writes only a versioned `Tenant.StateChanged` into Engagement's own outbox, and the Back Office applies it when it arrives, ignoring stale versions. The Back Office also creates the operating book itself on `Tenant.ChildCreated`, deferring until the registry row exists, and opens books when the tenant turns ACTIVE. #19 adds `money_active` and `bank_details_confirmed`. `back_office.money_actors` arrives with passkey signing in Phase 5, the first time the Back Office needs its own record of people.
- **Unqualified table names still resolve.** `fsp-platform-roles.sql` sets `search_path` on the database and per role. The IdP's path leaves out `back_office`, where it has no access anyway. Running SQL therefore works unchanged, and an **older core after a tag rollback** finds every table. JPA entities name their schema explicitly, because Hibernate's `validate` only searches the first schema on the path. Flyway's history table is pinned to `public` with `spring.flyway.default-schema`.
- **Rule for new migrations:** schema-qualify every object you create. `PlaneSchemaSplitTest.everyTableIsInTheSchemaOfItsPlane` fails on any table left in `public` or missing from §5.1.
- **Break-glass undo:** `infrastructure/db/rollback/V45__plane_schemas.undo.sql` puts the old layout back, including the original foreign keys and Flyway history. It is tested both ways with row counts unchanged. An ordinary tag rollback does not need it.

### 8.2 Phase 3 design: build-time plane

Core becomes three Gradle modules:

| Module | Kind | Holds | Database role |
|---|---|---|---|
| `core-kernel` | library | Platform plumbing with no plane data: `common`, `audit`, `outbox`, `idempotency`, the approval *framework*, the operation catalog, and the plane guard | none |
| `core-backoffice` | Boot app, `FSP-Plane: backoffice` | `ledger`, `journal`, `billing`, `orders`, money approvals, `tenant_registry` | `fsp_bo_app`: `back_office` only |
| `core` | Boot app, `FSP-Plane: engagement` | everything else | `fsp_core_app`: no `back_office` access |

Steps (one commit each):

1. **Kernel seams.** The kernel stops importing plane code. It sees permissions through a `Pdp` interface, and the approval framework sees people and notifications through `ApprovalPeople` and `ApprovalNotifier`. Engagement implements these with today's services.
2. **Planes talk through outboxes.** Each plane's outbox dispatcher pushes events to the other plane's `/internal/v1/plane-events`, ordered by id, at least once, with idempotent consumers keyed by event id:
   - Engagement → Back Office: only the `Tenant.*` events that feed `tenant_registry`, and the book opening for a new or verified tenant. Today that is the direct `LedgerService` call from `TenantChildrenService` and `TenantVerificationService`.
   - Back Office → Engagement: `MoneyApproval.*` events feed the approvals-inbox read model and checker notifications.
3. **The split.** Back Office packages move to `core-backoffice`. A migration gives it its own `audit_log`, `outbox_events`, `approval_requests` and `idempotency_records` in `back_office`, and moves pending money approvals there. `fsp_bo_app` is granted `back_office` only, and `fsp_core_app` loses `back_office`.
4. **Edge.** The gateway routes the Back Office's catalog the way it routes PSP and EMI today, and compose, deploy and CI gain `core-backoffice`. The approvals inbox lists both planes and sends each decision to the plane that owns the approval (fsp-widget skill).
5. **Plane guard and proof.**
   - The jar manifest carries `FSP-Plane`. At start-up the service refuses to run if its database role, the schemas it can reach, the configured trusted issuer, or (once Phase 5 issues them) its workload certificate belong to the other plane.
   - A build test proves the Engagement jar has no `ledger`, `journal`, `billing` or `orders` classes.

### 8.3 Phase 3 step 3 as built: the split

- **Modules.** `backend/core-kernel` (library: `common`, `audit`, `outbox`, `idempotency`, `approval`, `catalog`, `plane`; package names unchanged), `backend/core` (Engagement) and `backend/core-backoffice` (Back Office: `ledger`, `journal`, `billing`, `orders`). Nothing in `core` imports Back Office code and nothing in `core-backoffice` depends on `:core`. The TigerBeetle client and the EMI money client exist only in `core-backoffice`.
- **Database.** `V47__back_office_kernel_tables.sql` gives the Back Office its own `approval_requests`, `audit_log`, `outbox_events` and `idempotency_records`. It moves every money approval there, history included: `JE_POSTING`, `BANK_ACCOUNT_CREATE` and `INVOICE_VOID`. That lets `bank_accounts.approval_id` and `invoices.void_approval_id` have foreign keys again. Audit history stays where it was written.
- **Roles.** The new role `fsp_bo_app` has `USAGE` on `back_office` only, and its `search_path` is `back_office`. `fsp_core_app` loses `back_office` entirely, so to core the ledger is not merely forbidden, it is not there (`42P01`). The kernel entities carry no schema; each app sets `hibernate.default_schema`. Migrations still run from core as `fsp_core_owner`, and core-backoffice runs no Flyway, until Phase 6 separates the clusters.
- **People in the Back Office.** `back_office.person_directory` (id, tenant, username, full name, checker flag, status) is fed by `Person.StateChanged` from a trigger on `engagement.persons`. The checker flag only counts while the person is `ACTIVE`, and changes are ordered by outbox id. The trigger function is `SECURITY DEFINER`, so that the IdP (activation) needs no outbox grant.
- **Notifications.** The Back Office's `ApprovalNotifier` writes `MoneyApproval.CheckersNeeded` and `MoneyApproval.Resolved` to its outbox, carrying ids only. Engagement delivers them to the checkers' inboxes with the usual `/approvals` link.
- **Authorization.** `RemotePdp` asks core at `POST /internal/pdp/v1/check` (require, requireAny, requireClient, effective keys) and `POST /internal/pdp/v1/delegate` (a plugin's Path D assertion, verified where its replay budget lives). It is uncached and fails closed: `503 AUTHZ_UNAVAILABLE`.
- **Act-as** is never honoured by the Back Office. An `X-Act-As` header is refused with `403 ACT_AS_NOT_HONOURED`, and core's PDP refuses an `ACTING` subject from the Back Office. A user who is acting as another tenant must leave the act-as session for money work.
- **Credentials, per caller.** The gateway presents `FSP_INTERNAL_CREDENTIAL_BO` to the Back Office. Each plane has an inbound credential (`fsp.plane.inbound-credential`: `FSP_PLANE_CREDENTIAL_ENGAGEMENT`, `FSP_PLANE_CREDENTIAL_BO`) that opens only the peer paths, `/internal/v1/plane-events` and `/internal/pdp/**`. The gateway's credential does not open the peer paths, and the peer's does not open `/v1`.
- **Routes.** The Back Office serves its kernel routes under `/v1/backoffice`: `/v1/backoffice/approvals/**` and `/v1/backoffice/tenants/{id}/audit`. Its money routes keep their paths (`/v1/tenants/{id}/books`, `…/journal-entries`, `…/bank-accounts`, `…/invoices`, `…/sku-orders`, `…/journal/intents`), so neither the portal nor the plugins change.
- **Undo:** `infrastructure/db/rollback/V47__back_office_kernel_tables.undo.sql` moves the approvals back and appends the Back Office's audit rows to `engagement.audit_log`. It is tested as a chain: V47, then V46, then V45.
- **Proof:**
  - `LeastPrivilegeRolesTest.coreAppRoleCannotReachTheBackOffice` and `backOfficeRoleSeesOnlyItsOwnSchema`.
  - `PlaneEventsFlowTest`, which runs each plane as its own role. It covers tenants, books, people, the IdP activating a person, and money-approval notifications.
  - A live boot of core, core-backoffice and the IdP, where filing a payee, refusing the maker's self-approval, and the checker's approval and notification all run over HTTP.

**Authorization in Phase 3.** The Back Office asks core's PDP (`/internal/authz/decide`), exactly as PSP and EMI do today; AGENTS.md makes core the sole PDP. Phase 4 adds the separate staff IdP. Phase 5 makes a PDP "allow" necessary but **not sufficient** for money: the Back Office also verifies a WebAuthn signature against a key that only it stores.

### 8.4 Phase 3 steps 4 and 5 as built: the edge, the inbox and the plane guard

- **Gateway.** The Back Office route family is a fixed pattern in code (`CatalogRouteTable.BACK_OFFICE_FAMILY`): `/v1/backoffice/**`, and `books`, `journal-entries`, `journal`, `bank-accounts`, `invoices` and `sku-orders` under a tenant. Inside the family, only core-backoffice's own catalog routes, with its own hop secret `FSP_INTERNAL_CREDENTIAL_BO`. Core's catalog entries inside the family are dropped, the Back Office can claim nothing outside it, and plugins and platform services cannot claim it either. If a Back Office catalog refresh fails, the last good table is kept.
- **Deploy.** `core-backoffice` is its own service in the pipeline and dev compose (role `fsp_bo_app`, TigerBeetle). Core no longer talks to TigerBeetle. `release.env` pins `FSP_IMAGE_CORE_BACKOFFICE`. The new secrets are `FSP_BO_DB_PASSWORD`, `FSP_INTERNAL_CREDENTIAL_BO`, `FSP_PLANE_CREDENTIAL_ENGAGEMENT` and `FSP_PLANE_CREDENTIAL_BO`.
- **Portal.**
  - The approvals inbox (`approvals.queue` 1.1.0) reads both planes and merges them newest first. Each decision goes to the plane its row came from.
  - The notification bell picks the plane from the operation type.
  - The audit trail (`audit.trail` 1.1.0) has an Organization tab and a Money tab, each paged by its own server.
  - If one plane is down, the inbox says so and does not present a partial list as the whole.
- **Plane guard** (`core-kernel` `PlaneGuard`, run before the web server or scheduler starts; any violation stops start-up):
  - *Build:* exactly one `META-INF/fsp-plane` marker, which must equal `fsp.plane.name`. The manifest also carries `FSP-Plane`. The plane is fixed per module (`core` = engagement, `core-backoffice` = backoffice) rather than by `-Pfsp.plane`: a module has one plane, so a flag would only add a way to get it wrong.
  - *Database role:* the role must not be a superuser or have BYPASSRLS. It must not be able to `CREATE` in any plane schema, which rules out owners and their members. It must not be able to `USE` the other plane's schemas.
  - *Trust:* until Phase 4 (customer issuer) and Phase 5 (workload certificate), a plane's identity sources are its gateway hop credential and its two plane credentials. Any two that are set must differ.
- **Jar proof.** `verifyPlaneJar`, part of `check` and of the release build, opens each boot jar. It fails if the Engagement jar holds `ledger`, `journal`, `billing`, `orders`, the Back Office app, `core-backoffice` or TigerBeetle. It fails if the Back Office jar holds any Engagement package, `:core` or migrations. It also checks the marker and the manifest.
- **Proof:**
  - `PlaneGuardTest` runs against real roles. Each plane starts with its own role. Each refuses the other plane's role, an owner, a superuser, a mismatched or doubled build marker, and a shared secret.
  - A ledger class smuggled into core fails `verifyPlaneJar`.
  - Live: both planes log `plane_guard_ok`. The Back Office started with `fsp_core_app` exits before Tomcat starts.
  - Gateway → Back Office routing works live.
  - The inbox and the audit trail pass the fsp-widget e2e lanes, including a real BFF session against both planes.

### 8.5 Phases 4 and 5: owner decisions of 2026-12-09

**Problem.** Phase 4's test says a customer-IdP token is rejected by every Back Office endpoint. But the four org portals read their ledger, journal, invoices, payments, bank accounts and periods from the Back Office with customer tokens. A strict cut would black out those screens until Phase 5. The owner rejected that: *orgs must always see their own invoices, payments and ledger.* The security goal is integrity: a hacked public portal, Engagement database or customer IdP must not be able to change money data.

**Options evaluated.**

| Option | Orgs see their money | Hacked portal changes money | Internet traffic runs Back Office code | Stolen customer-IdP keys | Verdict |
|---|---|---|---|---|---|
| A. Strict cut in Phase 4 | No, until Phase 5 | No | No | Nothing | Rejected: orgs cannot operate |
| B. Back Office open read-only to customer tokens | Yes, live | No | **Yes**: every org read executes in the vault, so a read-path bug is a way in | Forged logins read **every** org's money straight from the vault | Rejected |
| C. Engagement read models + one command window | Yes, about 1 s behind | No | No: the vault takes only narrow, schema-checked commands | Reach only the copies; the vault is untouched | **Chosen** (channel/core separation, as in core banking) |

Cost of C: a breach of Engagement can read the copies. Mitigation: project only what screens display, filter by tenant subtree, and mask bank account numbers to the last 4 digits.

**Decisions** (owner, 2026-12-09):

1. **Staff identity.** `idp-workforce` (same IdP code, own schema `idp_workforce`, own role, own signing keys). Staff sign in with password **plus a mandatory passkey** (WebAuthn), which replaces email/SMS OTP for staff. The first passkey is enrolled through the one-time activation link.
2. **Staff reach Engagement.** Engagement also trusts the workforce issuer, under its own audience, so one staff sign-in covers the whole admin console. Trust still flows one way: the Back Office never trusts the customer IdP.
3. **Admin console** on its own origin through `bff-backoffice` (own cookies, CSP and session store).
4. **Reads (freshness).** Org money screens read Engagement copies, about 1 s behind. The vault always decides on live figures at action time. After an action the screen shows the vault's own answer at once. Every money screen shows "Updated n s ago". Over 30 s behind: a "syncing, figures may be out of date" banner. Over 60 s: an operations alert. There is no live vault read for any org screen.
5. **Transaction signing** (refines §3 decision 3):

   | Rule | Setting |
   |---|---|
   | Payment to a new or changed payee | Always needs a passkey |
   | Platform default threshold | 10,000.00 in the org's book currency; above it needs a passkey |
   | Org lowers its threshold | Allowed, immediate, audited |
   | Org raises its threshold | Only up to the platform default, with Back Office four-eyes by two different staff |
   | Below-threshold total | Capped at 3× the threshold per day, then each payment needs a passkey (stops splitting) |
   | Where the rules live | Back Office only; all values are settings, not code |

**Build order, so no screen goes dark.**

1. **4a:** `idp-workforce` with passkeys, `bff-backoffice` and the admin origin; the Back Office accepts workforce tokens. Org access is unchanged.
2. **4b:** Engagement read models; org money screens switch to them and look the same.
3. **5:** command API and passkey signing; org money actions switch to it.
4. **Cut:** the Back Office rejects customer-IdP tokens everywhere. This is Phase 4's test, run once its replacement is live.

The phase tests in the table above are unchanged; only the order changed.

#### 8.5.1 Phase 4a as built (2026-12-09)

| Piece | What it is | Port (dev) |
|---|---|---|
| `idp-workforce` | The `idp` sources compiled a second time; jar marker `backoffice` (`META-INF/fsp-plane` + manifest). Role `fsp_idp_wf_app`, schema `idp_workforce` (V48), own issuer, signing key and audience `fsp-staff-api`. A start-up guard refuses a role that can use another plane's schema, and a customer issuer. | 8092 |
| gateway, profile `staff` | Same gateway jar; trusts only the staff issuer and audience; serves the staff desk's hosted pages under `/idp/**`. | 8190 |
| bff, profile `staff` | Same BFF jar; client `fsp-bff-backoffice`, deploy-provided P-256 key (the staff desk accepts registered keys only), cookie `FSPSTAFF`, admin origin only. | 8180 |
| admin console | `bun run dev:admin`: every portal entry through the staff BFF (admin, widget workbench). | 5174 |

Staff desk rules, all tested (`StaffDeskTest` on a real Postgres):

- A password alone never yields a code or a token. The code is minted only from a passkey proof (WebAuthn, user verification required, exact origin and RP id, signature counter compare-and-set). Five failed passkey attempts lock the sign-in, as five wrong passwords do.
- Enrolment: operations issue a one-time link (internal credential; the link is returned, never mailed). The staff member sets the password and registers the passkey in one step. Enrolling replaces earlier passkeys and revokes refresh tokens.
- No password grant, no `client_credentials`, no OTP, no self-service reset, no machine clients, no emailed activation on the staff desk.
- Staff tokens carry `amr` `[pwd, hwk, user, mfa]` and no roles: core decides from its own role data.

The customer IdP refuses platform staff even with the right password, before any password-change step. V48 copies the staff accounts to `idp_workforce` and leaves Engagement an unusable hash. The break-glass undo (`infrastructure/db/rollback/V48__idp_workforce.undo.sql`) restores the hashes and keeps every audit row.

`idp_workforce` tables: `tenants` and `persons` (platform root only), `idp_configs`, `idp_identities`, `idp_refresh_tokens`, `mfa_challenges`, `user_mfa`, `password_resets`, `oauth_clients`, `client_grants`, `passkeys` (public credential only), `audit_log` (append-only). No other role can use the schema.

## 9. Consequences

- `onboarding-changes` V44 (`back_office_common_operations_split`) is the opposite of §5 (users in `back_office`, ledger in `common_operations`). It is **not** merged.
- New tables from #17 and #19 must be listed here, with their plane, in the PR that adds them.
