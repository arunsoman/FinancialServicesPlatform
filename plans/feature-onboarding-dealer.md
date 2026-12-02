# FSP Feature — Organization Onboarding: Dealer

**Status:** Draft  
**Feature id:** `onboarding.dealer`  
**Widget id:** `onboard.list` (context: any non-leaf parent)  
**Sub-type:** `DEALER` — off-ladder (not in `TenantLadder.RUNGS`)  
**Related:** activation-gate PRD, `feature-onboarding-others.md` (superseded by this specific doc)  
**Position in ladder:** Off-ladder — recognized sub-type, onboards nothing, is not a rung in the ascending chain

---

## 1. What this feature does

A **Dealer** is an off-ladder organization sub-type: it is recognized in `Tenant.subType` but is **not** part of `TenantLadder.RUNGS` (`[MANUFACTURER, DISTRIBUTOR, WHOLESALER, RETAILER]`). A Dealer:
- Onboards **no children** (`childSubTypeOf` returns `null`).
- Is **not offered** as a child sub-type in any parent's "New onboarding" selector.
- Can exist as a standalone tenant (e.g. provisioned directly by a Platform Admin or via a special-case flow).
- Is subject to the **bank-details confirmation gate**: KYC approval → `VERIFIED`, not `ACTIVE`; single-use activation link; admin confirms bank details → `ACTIVE`.

Born (via KYC saga or direct provisioning) with:
- A Tenant Admin (maker) and a designated Tenant Checker (checker), four-eyes at `person_id`.
- Admin keys: maker base set only (no `org.onboard_child`/`org.create`/`screening.run`).
- Checker keys: checker base set only (no `plugin.manage`).

---

## 2. Actors

| Actor | What they do |
|-------|--------------|
| **Platform Admin** | Provisions a Dealer as a standalone off-ladder tenant (direct `POST /v1/tenants` or special flow). |
| **Dealer Admin** | Signs in at the dealer portal, confirms bank details (activation gate), manages users/roles/books, cannot onboard children. |
| **Dealer Checker** | Approves JEs, GL accounts, bank accounts, user/role assignments in the Dealer org. |
| **Platform Admin (ops)** | Sees all Dealers in the directory; escalation view for unconfirmed Dealers (activation-gate PRD US-4). |

---

## 3. User stories

### US-De-1 — Platform provisions a Dealer (off-ladder)

**As a Platform Admin,** I want to provision a Dealer organization as a standalone off-ladder tenant, so that it can operate outside the manufacturer→distributor→wholesaler→retailer chain.

- **AC-De-1.1** Given the platform root session, when a Dealer tenant is created, then its `subType=DEALER` and `TenantLadder.childSubTypeOf` returns `null` — it onboards nothing and is not offered as a child sub-type in any parent's "New onboarding" selector.
- **AC-De-1.2** Given a created Dealer, when provisioning commits, then exactly one `TENANT_ADMIN` person (maker) and one `TENANT_CHECKER` person (designated checker) exist, bound to that tenant, and the checker holds `is_checker=true`.
- **AC-De-1.3** Given the creation transaction, when it commits, then one audit record + one outbox row `Organization.Onboarded` exist with `correlation_id`, in the same DB transaction as the tenant row.

### US-De-2 — Dealer Admin activates and operates

**As a Dealer Admin,** I want to confirm my bank details and operate my Dealer organization, so that I can trade outside the ladder chain.

- **AC-De-2.1** Given a Dealer Admin with generated credentials, when they sign in at the dealer portal, then an authenticated session scoped to that Dealer tenant is returned.
- **AC-De-2.2** Given bank details unconfirmed, when money-movement endpoints are called, then they return `403 ACCOUNT_NOT_ACTIVE` until confirmation.
- **AC-De-2.3** Given bank details confirmed, when the Dealer Admin creates a balanced Journal Entry, then it posts through TigerBeetle (four-eyes: Dealer Checker approves).
- **AC-De-2.4** Given a Dealer Admin, when they attempt to onboard a child, then the option is absent (off-ladder leaf) and `org.onboard_child` is not held.

### US-De-3 — Dealer directory visibility

**As a Platform Admin,** I want to see all Dealers with KYC and activation status.

- **AC-De-3.1** Given the platform onboarding directory, when queried, then it lists Dealers paginated, server-side searchable/sortable, with subType chip `DEALER`, status, KYC case status, `bankDetailsConfirmed` flag.
- **AC-De-3.2** Given a Dealer approved but unconfirmed, then the directory flags it `VERIFIED · not active`; the activation-gate escalation view can see it.

---

## 4. Backend contract

### 4.1 Existing behavior (already implemented)

| Aspect | Status |
|--------|--------|
| `Tenant.subType` includes `DEALER` | Already present (Tenant.java:26) |
| `TenantLadder.RUNGS` does NOT include `DEALER` | Already correct — off-ladder |
| `childSubTypeOf(DEALER)` returns `null` | Already correct (not in RUNGS) |
| `RoleTemplates.LEAF_SUB_TYPES` — Dealer not in RUNGS so holds no onboarding keys | Correct by construction |
| KYC saga creates child tenant + admin + checker + case + checks + suspended books | Already implemented (TenantChildrenService via plugin) |

### 4.2 Changes required

| File | Change |
|------|--------|
| None strictly required | Dealer is already off-ladder and leaf-like; no code changes needed beyond documenting behavior |
| `portal-config.ts` | Ensure `deliveryKeyForTenant` maps `DEALER` to an appropriate portal (or `/merchant` fallback if no dedicated dealer portal exists) |

### 4.3 Activation-gate binding (applies to Dealer)

- KYC approval → `VERIFIED`, `bankDetailsConfirmed = false`
- Single-use activation link emailed to Dealer admin
- Confirmation → `ACTIVE`, `bankDetailsConfirmed = true`, `confirmedAt/By`, audit + outbox in one transaction
- Money-movement endpoints reject `403 ACCOUNT_NOT_ACTIVE` while unconfirmed

### 4.4 Database

- No new tables. `Tenant.subType` is an open domain (VARCHAR). Verify any CHECK constraint includes `DEALER`.

---

## 5. Frontend contract

### 5.1 Portal

| Item | Detail |
|------|--------|
| Dedicated dealer portal | None currently; falls back via `deliveryKeyForTenant` |
| `portal-config.ts` | `deliveryKeyForTenant({type:'PSP', subType:'DEALER'})` returns nearest fallback (or null if no portal admits it) |
| Add `PORTAL_DEALER` | Optional — if a `dealer.html` entry is desired, add a `PortalConfig` with `tenantSubType: 'DEALER'`, basePath `/dealer` |

### 5.2 Widget: `onboard.list` (exists)

Renders the directory for any parent org. The `useNextLevel` hook (`TenantLadder.childSubTypeOf`) returns `null` for DEALER parents → "New onboarding" disabled, hint: "This organization is the last level — it doesn't onboard organizations."

---

## 6. Security & invariants

- **Four-eyes at `person_id`:** Dealer-internal JE/GL/bank/user/role approvals require maker ≠ checker at `person_id`.
- **Off-ladder:** Dealer holds no `org.onboard_child`, `org.create`, `screening.run`; cannot onboard children.
- **Activation gate:** Applies to Dealer: `VERIFIED` after KYC, not `ACTIVE`; money movement blocked until bank-details confirmation.
- **Tenant subtree isolation:** Dealer sees only itself (no children).
- **No token in browser:** activation link single-use; BFF session cookie only.

---

## 7. Done when

- [ ] `TenantLadder.childSubTypeOf` returns `null` for DEALER (off-ladder, no children)
- [ ] Dealer holds no `org.onboard_child`, `org.create`, `screening.run` keys
- [ ] Dealer portal (or fallback) renders without `/no-access` wall
- [ ] Money-movement endpoints return `403 ACCOUNT_NOT_ACTIVE` while bank-unconfirmed
- [ ] `onboard.list` shows Dealer with `bankDetailsConfirmed` flag; "New onboarding" disabled
- [ ] Activation-gate PRD applies to Dealer; user stories US-De-1..US-De-3 covered by tests
