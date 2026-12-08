# FSP Feature — Organization Onboarding: Manufacturer (PSP)

**Status:** Draft  
**Feature id:** `onboarding.manufacturer`  
**Widget id:** `onboard.manufacturer` (context: `PLATFORM`)  
**Related PRD:** `plans/org-activation-bank-details-confirmation-prd.md`  
**Related:** Issue #17 §1–2 (UBO accounts, Maker/Checker), Phase-0 PRD §3.10 (KYC onboarding), `TenantLadder.RUNGS[0]`

---

## 1. What this feature does

The **platform** (PLATFORM root) onboards a **Manufacturer** organization — in FSP this is the **PSP** (Payment Service Provider), born `ACTIVE`/`VERIFIED` at creation because the platform vouches for it. The Manufacturer is depth 1 in the hierarchy, holds `org.onboard_child`, and is the only org type that can onboard Distributors (the next rung down).

It is born with:
- A **Tenant Admin** (maker) and a **designated Tenant Checker** (checker), four-eyes anchored at `person_id`.
- Admin role keys: `org.onboard_child`, `org.create`, `screening.run`, plus the full maker base set.
- Checker role keys: `kyc.approve`, `kyc.reject`, `je.approve`, `gl.account.approve`, `bank.account.approve`, etc.
- No bank-details confirmation gate (PSP is pre-vouched); the activation-gate PRD applies only to onboarded supply-chain tenants.

The Manufacturer portal (`/manufacturer`) renders its menu; the platform admin can "Act as" it to manage its users, roles, and onboarding.

---

## 2. Actors

| Actor | What they do |
|-------|--------------|
| **Platform Admin** | Opens the PSP onboarding screen (`/admin/onboarding`), fills the manufacturer form, submits. Born admin/checker are provisioned automatically. |
| **Platform Checker** | Four-eyes partner for sensitive PSP operations (roles, plugin install). |
| **Manufacturer Admin** | Signs in at `/manufacturer`, onboards Distributors through KYC, manages users/roles/books. |
| **Manufacturer Checker** | Approves KYC decisions, JEs, GL accounts, bank accounts, user/role assignments in the Manufacturer org. |

---

## 3. User stories

### US-M-1 — Platform onboards a Manufacturer (PSP)

**As a Platform Admin,** I want to create a Manufacturer (PSP) organization from the admin console, so that it can onboard supply-chain tenants.

- **AC-M-1.1** Given the platform root session, when I open the PSP onboarding screen, then it shows a form: Legal Name, Admin Username, Checker Username, optional full names.
- **AC-M-1.2** Given a valid submission, when I submit, then exactly one tenant of `type=PSP`, `subType=MANUFACTURER`, `status=ACTIVE`, `verificationStatus=VERIFIED` is created at depth 1 under the platform root.
- **AC-M-1.3** Given a created Manufacturer, when provisioning commits, then exactly one `TENANT_ADMIN` person (maker) and one `TENANT_CHECKER` person (designated checker) exist, bound to that tenant, and the checker holds `is_checker=true`.
- **AC-M-1.4** Given the creation transaction, when it commits, then one audit record + one outbox row `Organization.Onboarded` exist with `correlation_id`, and both are in the same DB transaction as the tenant row.
- **AC-M-1.5** Given a non-platform caller, when they call `POST /v1/tenants`, then the request is rejected `403` (only the platform root may create PSPs).

### US-M-2 — Manufacturer Admin signs in and manages its org

**As a Manufacturer Admin,** I want to sign in to the Manufacturer Portal and administer my organization, so that I can onboard Distributors and manage users, roles, and books.

- **AC-M-2.1** Given a Manufacturer Admin with generated credentials, when they sign in at `/manufacturer/login`, then an authenticated session scoped to that Manufacturer tenant is returned.
- **AC-M-2.2** Given a signed-in Manufacturer Admin, when they open the Manufacturer portal, then its real navigation menu renders (onboard child, KYC, users, roles, ledger, journal, bank, audit) — no `/no-access` wall.
- **AC-M-2.3** Given a Manufacturer Admin, when they request Distributor data, then only their own Manufacturer subtree is returned; Distributor B data is denied `403`.

### US-M-3 — Manufacturer onboards a Distributor (KYC saga)

**As a Manufacturer Admin,** I want to onboard a Distributor through the five-tab KYC flow, so that a verified Distributor tenant becomes active under my Manufacturer.

- **AC-M-3.1** Given a Manufacturer Admin holding `org.onboard_child`, when they start a new KYC application, then the form presents five tabs: Business Profile, Operational Details, Addresses, UBOs & Key Management, Settlement Bank Account.
- **AC-M-3.2** Given a submitted KYC application, when it is accepted, then exactly one child tenant (`status=PENDING`, `subType=DISTRIBUTOR`), one KYC case (`PENDING_REVIEW`), simulated IDENTITY+SANCTIONS checks, and suspended books are created in one transaction.
- **AC-M-3.3** Given a pending KYC case, when the Manufacturer Checker approves it, then the child tenant → `ACTIVE`/`VERIFIED`, books → `ACTIVE`, default CoA provisioned, activation link sent to the Distributor admin email.
- **AC-M-3.4** Given a Maker and Checker of the same Manufacturer, when the Maker tries to approve their own KYC decision, then it is refused `MAKER_CANNOT_APPROVER` (four-eyes at `person_id`).

---

## 4. Backend contract

### 4.1 Existing endpoints (no change, reused)

| Endpoint | Actor | Purpose |
|----------|-------|---------|
| `POST /v1/tenants` | PLATFORM_ADMIN | `TenantService.createPsp` — creates PSP Manufacturer (already exists) |
| `GET /v1/tenants/{tenantId}/children` | scoped | lists child orgs (already exists) |
| `GET /v1/tenants/{tenantId}` | scoped | tenant detail (already exists) |

### 4.2 Sub-type registration (already present)

`Tenant.java` line 26: `subType` — `MANUFACTURER \| DISTRIBUTOR \| DEALER \| WHOLESALER \| MERCHANT`.  
`TenantLadder.RUNGS = [MANUFACTURER, DISTRIBUTOR, WHOLESALER, MERCHANT]`. Manufacturer is `RUNGS[0]`, onboards DISTRIBUTOR.

### 4.3 Role templates (already present)

`RoleTemplates.adminKeys("MANUFACTURER")` = ADMIN_BASE + ADMIN_ONBOARDING (`org.onboard_child`, `org.create`, `screening.run`).  
`RoleTemplates.checkerKeys("MANUFACTURER", false)` = CHECKER_BASE + `plugin.manage` (non-leaf).

No new backend code is required for Manufacturer onboarding — it already exists in `TenantService.createPsp`, `RoleTemplates`, `TenantLadder`, and the `onboard.psp` widget. This feature document codifies it and wires the activation-gate PRD boundary (PSP is exempt; it is born `ACTIVE`).

---

## 5. Frontend contract

### 5.1 Widget: `onboard.psp` (exists)

`frontend/src/portals/shared/widgets/onboard/psp/` — `PspForm.tsx`, `widget.tsx`, `model.ts`, `data.ts`, `index.tsx`.

- Renders "PSP organizations" list + "New organization" form.
- Requires `org.create` at platform root.
- On success shows adminUsername + checkerUsername.
- "Act as" button for platform staff (four-eyes partner can act as the PSP to consent to plugin install).

### 5.2 Menu

`onboard.psp` appears in the admin console menu under Organization / Onboarding. Published via `R__seed_portal_menus.sql` (docs/portal-menus.md).

---

## 6. Security & invariants

- **Four-eyes at `person_id`:** Maker ≠ checker for all PSP mutations; the born checker is a different person from the born admin.
- **Machine actors never maker/checker:** Provisioned admin/checker are real `person_id`s.
- **Tenant subtree isolation:** Manufacturer sees only its own subtree (DISTRIBUTOR children and below).
- **No token in browser:** PSP credentials never travel; BFF session cookie only.
- **Activation gate:** PSP is born `ACTIVE`/`VERIFIED` — the bank-details confirmation gate (PRD) does **not** apply to PSPs (platform-vouched). It applies to onboarded supply-chain tenants only.

---

## 7. Done when

- [ ] `POST /v1/tenants` creates a Manufacturer PSP with born admin + designated checker (covered by existing tests)
- [ ] Manufacturer portal renders without `/no-access` wall (GAP-5 closed)
- [ ] "Act as" from platform admin to Manufacturer works and is audited
- [ ] Manufacturer can open a KYC case for a Distributor child (`org.onboard_child`)
- [ ] KYC approval → child ACTIVE + CoA provisioned + activation link
- [ ] Activation-gate PRD boundary: PSP exempt, documented
