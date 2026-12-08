# FSP Feature — Organization Onboarding: Merchant

**Status:** Draft  
**Feature id:** `onboarding.merchant`  
**Widget id:** `onboard.list` (context: `WHOLESALER`, `DISTRIBUTOR`)  
**Sub-type:** `MERCHANT` — off-ladder leaf (was `RUNGS[3]`, now off-ladder after RETAILER added as final leaf)  
**Related:** `feature-onboarding-retailer.md` (RETAILER replaces MERCHANT as ladder leaf), activation-gate PRD  
**Position in ladder:** Off-ladder leaf — recognized sub-type, onboards nothing, was the old final leaf

---

## 1. What this feature does

A **Merchant** is an off-ladder organization sub-type: it is recognized in `Tenant.subType` but is **no longer** part of `TenantLadder.RUNGS` after `RETAILER` was added as the final ladder leaf. A Merchant:
- Onboards **no children** (leaf).
- Is **not offered** as a child sub-type in any parent's "New onboarding" selector (after RETAILER becomes the next rung below WHOLESALER).
- Is subject to the **bank-details confirmation gate**: KYC approval → `VERIFIED`, not `ACTIVE`; single-use activation link; admin confirms bank details → `ACTIVE`.

Born (via KYC saga) with:
- A Tenant Admin (maker) and a designated Tenant Checker (checker), four-eyes at `person_id`.
- Admin keys: maker base set only (no `org.onboard_child`/`org.create`/`screening.run`).
- Checker keys: checker base set only (no `plugin.manage`).

---

## 2. Actors

| Actor | What they do |
|-------|--------------|
| **Parent org Admin** (Wholesaler/Distributor under legacy config) | Onboards a Merchant child through KYC (if the ladder still permits — after RETAILER change, Wholesaler onboards RETAILER not MERCHANT). |
| **Parent org Checker** | Approves the Merchant KYC decision. |
| **Merchant Admin** | Signs in at `/merchant`, confirms bank details (activation gate), manages users/roles/books, cannot onboard children. |
| **Merchant Checker** | Approves JEs, GL accounts, bank accounts, user/role assignments in the Merchant org. |
| **Platform Admin (ops)** | Sees all Merchants in the directory; escalation view for unconfirmed Merchants (activation-gate PRD US-4). |

---

## 3. User stories

### US-Mr-1 — Parent onboards a Merchant (legacy ladder)

**As a Wholesaler Admin (legacy config),** I want to onboard a Merchant through KYC, so that a verified Merchant can trade under my Wholesaler.

- **AC-Mr-1.1** Given a Wholesaler Admin **after** RETAILER is added as the next rung, when they attempt to onboard a MERCHANT, then core refuses it (ladder: Wholesaler may onboard RETAILER only, not MERCHANT).
- **AC-Mr-1.2** Given a Distributor Admin under a **legacy** configuration where MERCHANT is still the next rung, when they submit a Merchant KYC application, then exactly one child tenant (`subType=MERCHANT`, status `PENDING`), KYC case, simulated IDENTITY+SANCTIONS checks, suspended books are created in one transaction.
- **AC-Mr-1.3** Given a pending Merchant KYC case, when the parent Checker approves it, then the Merchant → `VERIFIED` (activation gate), activation link emailed, → `ACTIVE` after bank-details confirmation.

### US-Mr-2 — Merchant Admin activates and operates

**As a Merchant Admin,** I want to confirm my bank details and operate my Merchant organization, so that I can buy and sell.

- **AC-Mr-2.1** Given a Merchant Admin with generated credentials, when they sign in at `/merchant/login`, then an authenticated session scoped to that Merchant tenant is returned.
- **AC-Mr-2.2** Given bank details unconfirmed, when money-movement endpoints are called, then they return `403 ACCOUNT_NOT_ACTIVE` until confirmation.
- **AC-Mr-2.3** Given bank details confirmed, when the Merchant Admin creates a balanced Journal Entry, then it posts through TigerBeetle (four-eyes: Merchant Checker approves).
- **AC-Mr-2.4** Given a Merchant Admin, when they attempt to onboard a child, then the option is absent (leaf) and `org.onboard_child` is not held.

### US-Mr-3 — Merchant directory visibility

**As a Platform Admin,** I want to see all Merchants with KYC and activation status.

- **AC-Mr-3.1** Given the platform onboarding directory, when queried, then it lists Merchants paginated, server-side searchable/sortable, with subType chip `MERCHANT`, status, KYC case status, `bankDetailsConfirmed` flag.
- **AC-Mr-3.2** Given a Merchant approved but unconfirmed, then the directory flags it `VERIFIED · not active`; the activation-gate escalation view can see it.

---

## 4. Backend contract

### 4.1 Existing behavior (already implemented)

| Aspect | Status |
|--------|--------|
| `Tenant.subType` includes `MERCHANT` | Already present (Tenant.java:26) |
| `TenantLadder.RUNGS` — MERCHANT removed after RETAILER added | Change required in `feature-onboarding-retailer.md` |
| `RoleTemplates.LEAF_SUB_TYPES = {MERCHANT, RETAILER}` | MERCHANT holds no onboarding keys |
| `CoaTemplates.forTenant("MERCHANT")` | Merchant CoA template exists (Customer Deposits, Cash at Bank, Fee Revenue) |
| KYC saga creates child tenant + admin + checker + case + checks + suspended books | Already implemented (TenantChildrenService via plugin) |

### 4.2 Changes required (coordinated with Retailer feature)

| File | Change |
|------|--------|
| `TenantLadder.java` | Remove `"MERCHANT"` from `RUNGS` → `[MANUFACTURER, DISTRIBUTOR, WHOLESALER, RETAILER]`; `childSubTypeOf(WHOLESALER)` → `"RETAILER"`, `childSubTypeOf(MERCHANT)` → `null` |
| `RoleTemplates.java` | `LEAF_SUB_TYPES` → `{MERCHANT, RETAILER}` (MERCHANT already leaf; no onboarding keys) |
| `portal-config.ts` | `deliveryKeyForTenant({subType:'MERCHANT'})` → `merchant` (already correct) |

### 4.3 Activation-gate binding (applies to Merchant)

- KYC approval → `VERIFIED`, `bankDetailsConfirmed = false`
- Single-use activation link emailed to Merchant admin
- Confirmation → `ACTIVE`, `bankDetailsConfirmed = true`, `confirmedAt/By`, audit + outbox in one transaction
- Money-movement endpoints reject `403 ACCOUNT_NOT_ACTIVE` while unconfirmed

### 4.4 Database

- No new tables. `Tenant.subType` is an open domain (VARCHAR). Verify any CHECK constraint includes `MERCHANT`.

---

## 5. Frontend contract

### 5.1 Portal (exists)

`portal-config.ts`: `PORTAL_MERCHANT` — `tenantSubType: 'MERCHANT'`, `/merchant`, accent `#f2c94c`, deliveryKey `merchant`. `merchant.html` entry exists. Route guard admits `MERCHANT` tenants.

### 5.2 Widget: `onboard.list` (exists)

Renders the directory for any parent org. The `useNextLevel` hook (`TenantLadder.childSubTypeOf`) returns:
- `null` for MERCHANT parents → "New onboarding" disabled, hint: "This organization is the last level — it doesn't onboard organizations."
- For WHOLESALER parents (after RETAILER change) → `RETAILER`, not MERCHANT

---

## 6. Security & invariants

- **Four-eyes at `person_id`:** Merchant-internal JE/GL/bank/user/role approvals require maker ≠ checker at `person_id`.
- **Leaf sub-type:** Merchant holds no `org.onboard_child`, `org.create`, `screening.run`; cannot onboard children.
- **Ladder enforcement:** After RETAILER is the next rung below WHOLESALER, core refuses Wholesaler → MERCHANT onboarding. UI hides disallowed sub-types; core is the PDP.
- **Activation gate:** Applies to Merchant: `VERIFIED` after KYC, not `ACTIVE`; money movement blocked until bank-details confirmation.
- **Tenant subtree isolation:** Merchant sees only itself (leaf, no children).
- **No token in browser:** activation link single-use; BFF session cookie only.

---

## 7. Done when

- [ ] `TenantLadder.RUNGS` = `[MANUFACTURER, DISTRIBUTOR, WHOLESALER, RETAILER]` (MERCHANT removed)
- [ ] `childSubTypeOf(WHOLESALER) === "RETAILER"`, `childSubTypeOf(MERCHANT) === null`
- [ ] `RoleTemplates.LEAF_SUB_TYPES = {MERCHANT, RETAILER}`; no onboarding keys for Merchant admin/checker
- [ ] Merchant portal (`/merchant`) renders without `/no-access` wall
- [ ] Money-movement endpoints return `403 ACCOUNT_NOT_ACTIVE` while bank-unconfirmed
- [ ] `onboard.list` shows Merchant with `bankDetailsConfirmed` flag; "New onboarding" disabled for MERCHANT parents
- [ ] Wholesaler cannot onboard MERCHANT after RETAILER change (core refusal + UI hidden)
- [ ] Activation-gate PRD applies to Merchant; user stories US-Mr-1..US-Mr-3 covered by tests
