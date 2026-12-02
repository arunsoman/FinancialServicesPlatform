# FSP Feature — Organization Onboarding: Wholesaler

**Status:** Draft (documents existing behavior + extends to Retailer children)  
**Feature id:** `onboarding.wholesaler`  
**Widget id:** `onboard.list` (context: `MANUFACTURER`, `DISTRIBUTOR`)  
**Related:** `feature-onboarding-retailer.md`, `feature-onboarding-manufacturer.md`, activation-gate PRD  
**Sub-type:** `WHOLESALER` = `TenantLadder.RUNGS[2]`

---

## 1. What this feature does

A **Wholesaler** is depth 3 in the supply-chain ladder (PLATFORM → MANUFACTURER → DISTRIBUTOR → WHOLESALER). It is onboarded by a Distributor through the KYC flow. Once active, a Wholesaler can onboard **Retailer** children (the next rung down, per the updated `TenantLadder.RUNGS` where RETAILER is the final leaf after WHOLESALER).

The Wholesaler is born (via KYC saga) with:
- A Tenant Admin (maker) and a designated Tenant Checker (checker), four-eyes at `person_id`.
- Admin keys: full maker base set + `org.onboard_child`, `org.create`, `screening.run` (non-leaf).
- Checker keys: full checker base set + `plugin.manage` (non-leaf).

Its account is subject to the **bank-details confirmation gate**: KYC approval → `VERIFIED`, not `ACTIVE`; activation link emailed; admin confirms bank details → `ACTIVE`.

---

## 2. Actors

| Actor | What they do |
|-------|--------------|
| **Distributor Admin** | Onboards Wholesaler children through KYC (`org.onboard_child`). |
| **Distributor Checker** | Approves Wholesaler KYC decisions in the Distributor org. |
| **Wholesaler Admin** | Signs in at `/wholesaler`, confirms bank details (activation gate), onboards Retailers, manages users/roles/books. |
| **Wholesaler Checker** | Approves JEs, GL accounts, bank accounts, user/role assignments, KYC decisions in the Wholesaler org. |
| **Retailer Admin** | Child of this Wholesaler; signs in at `/retailer`. |

---

## 3. User stories

### US-W-1 — Distributor onboards a Wholesaler

**As a Distributor Admin,** I want to onboard a Wholesaler through KYC, so that a verified Wholesaler can distribute goods and onboard Retailers under me.

- **AC-W-1.1** Given a Distributor Admin holding `org.onboard_child`, when they start a new KYC application, then the sub-type selector offers `WHOLESALER` (next rung below DISTRIBUTOR).
- **AC-W-1.2** Given a submitted Wholesaler KYC application, when it is accepted, then exactly one child tenant (`status=PENDING`, `subType=WHOLESALER`, depth = distributor depth + 1), one KYC case, simulated IDENTITY+SANCTIONS checks, and suspended books are created in one transaction.
- **AC-W-1.3** Given a pending Wholesaler KYC case, when the Distributor Checker approves it, then the child tenant → `VERIFIED` (not `ACTIVE` yet — activation gate), books → `ACTIVE`, default CoA provisioned, activation link emailed to the Wholesaler admin.

### US-W-2 — Wholesaler Admin activates and operates

**As a Wholesaler Admin,** I want to confirm my bank details and operate my Wholesaler, so that I can sell to Retailers and buy from my Distributor.

- **AC-W-2.1** Given a Wholesaler Admin with generated credentials, when they sign in at `/wholesaler/login`, then an authenticated session scoped to that Wholesaler tenant is returned.
- **AC-W-2.2** Given bank details unconfirmed, when money-movement endpoints are called, then they return `403 ACCOUNT_NOT_ACTIVE` until the one-time activation link is clicked and bank details confirmed.
- **AC-W-2.3** Given bank details confirmed, when the Wholesaler Admin posts a balanced Journal Entry, then it posts through TigerBeetle (four-eyes: maker submits, Wholesaler Checker approves).

### US-W-3 — Wholesaler onboards Retailer children

**As a Wholesaler Admin,** I want to onboard Retailer children through KYC, so that my Retailers can sell to end customers under my Wholesaler.

- **AC-W-3.1** Given a Wholesaler Admin holding `org.onboard_child`, when they start a new KYC application, then the sub-type selector offers `RETAILER` (next rung below WHOLESALER).
- **AC-W-3.2** Given a submitted Retailer KYC application, when the Wholesaler Checker approves it, then the Retailer child → `VERIFIED`, activation link emailed; Retailer → `ACTIVE` only after its admin confirms bank details.
- **AC-W-3.3** Given a Wholesaler Admin, when they attempt to onboard a non-child sub-type (e.g. MANUFACTURER, DISTRIBUTOR), then the request is refused by core (ladder enforcement: Wholesaler may only onboard RETAILER).

### US-W-4 — Distributor directory sees its Wholesaler children

**As a Distributor Admin,** I want to see all Wholesalers I have onboarded, with KYC and activation status.

- **AC-W-4.1** Given a Distributor Admin, when they open the onboarding directory, then it lists child tenants paginated, server-side searchable/sortable, with subType chip `WHOLESALER`, status, KYC case status, `bankDetailsConfirmed` flag.
- **AC-W-4.2** Given a Wholesaler child approved but unconfirmed, then the directory flags it `VERIFIED · not active`; platform escalation view can see it.

---

## 4. Backend contract

### 4.1 Existing behavior (already implemented)

- `TenantLadder.childSubTypeOf(DISTRIBUTOR)` → `"WHOLESALER"` (already correct).
- `RoleTemplates.adminKeys("WHOLESALER")` = ADMIN_BASE + ADMIN_ONBOARDING.
- `RoleTemplates.checkerKeys("WHOLESALER", false)` = CHECKER_BASE + `plugin.manage`.
- `CoaTemplates.forTenant("WHOLESALER")` — Wholesaler CoA template exists.
- KYC saga (`TenantChildrenService` via plugin) creates child tenant + admin + checker + case + checks + suspended books in one transaction.

### 4.2 Changes required (to support RETAILER children)

| File | Change |
|------|--------|
| `TenantLadder.java` | `childSubTypeOf(WHOLESALER)` → `"RETAILER"` (after adding RETAILER to RUNGS). |
| `RoleTemplates.java` | `LEAF_SUB_TYPES` already does NOT include WHOLESALER (correct — Wholesaler is non-leaf and keeps onboarding keys). No change needed for Wholesaler itself; only Retailer added to leaf set. |
| Activation-gate PRD | Wholesaler is `VERIFIED` after KYC; activation link → `ACTIVE`. Documented in `org-activation-bank-details-confirmation-prd.md`. |

### 4.3 Database

- No new tables. `Tenant.subType` already holds `WHOLESALER`. `hierarchy_path` enforces subtree isolation; Wholesaler sees only Retailer children (and itself).

---

## 5. Frontend contract

### 5.1 Portal (exists)

`portal-config.ts`: `PORTAL_WHOLESALER` — `tenantSubType: 'WHOLESALER'`, `/wholesaler`, accent `#7cecff`, deliveryKey `wholesaler`. `wholesaler.html` entry exists. Route guard admits `WHOLESALER` tenants.

### 5.2 Widget: `onboard.list` (exists)

`frontend/src/portals/shared/widgets/onboard/list/` — renders the onboarding directory with:
- Paginated, server-side searchable/sortable org table
- SubType chip, StatusBadge, KYC case status/risk
- "New onboarding" → KYC CaseForm drawer with `lockedSubType` = next rung (for a Wholesaler: `RETAILER`)
- Per-row Users / KYC / Act-as buttons

The `useNextLevel` hook (`TenantLadder.childSubTypeOf`) fixes what "New onboarding" may create — for a Wholesaler, `childSubType = RETAILER`.

### 5.3 Menu

Wholesaler portal menu includes: Onboarding directory, KYC reviews, Users, Roles, Ledger, Journal, Bank accounts, Audit. Published via `R__seed_portal_menus.sql`.

---

## 6. Security & invariants

- **Four-eyes at `person_id`:** Wholesaler KYC decisions (Distributor maker ≠ checker); Wholesaler-internal JE/GL/bank/user/role approvals (Wholesaler maker ≠ checker).
- **Ladder enforcement:** Core (`TenantLadder.childSubTypeOf`) refuses a Wholesaler onboarding anything other than RETAILER. UI hides disallowed sub-types; core is the PDP.
- **Activation gate:** Wholesaler is `VERIFIED` after KYC; money movement blocked until bank-details confirmation.
- **Leaf/non-leaf:** Wholesaler is non-leaf — holds `org.onboard_child`, `org.create`, `screening.run` (admin) and `plugin.manage` (checker).
- **Tenant subtree isolation:** Wholesaler sees Retailer children and below; not Distributor/Manufacturer/Platform data.
- **No token in browser:** activation link single-use; BFF session cookie only.

---

## 7. Done when

- [ ] `TenantLadder.childSubTypeOf(WHOLESALER) === "RETAILER"` (after RETAILER added to RUNGS)
- [ ] Wholesaler admin can open KYC case for Retailer child; approval → `VERIFIED` + activation link
- [ ] Wholesaler portal renders at `/wholesaler` without `/no-access` wall
- [ ] Money-movement endpoints return `403 ACCOUNT_NOT_ACTIVE` while bank-unconfirmed
- [ ] Wholesaler admin cannot onboard non-RETAILER children (core refusal + UI hidden)
- [ ] Wholesaler directory (onboard.list) shows `WHOLESALER` children with KYC + bank-confirmation flags
- [ ] User stories US-W-1..US-W-4 covered by tests
