# FSP Feature — Organization Onboarding: Distributor

**Status:** Draft  
**Feature id:** `onboarding.distributor`  
**Widget id:** `onboard.list` (context: `MANUFACTURER`)  
**Sub-type:** `DISTRIBUTOR` = `TenantLadder.RUNGS[1]`  
**Related:** `feature-onboarding-manufacturer.md` (parent), `feature-onboarding-wholesaler.md` (child), activation-gate PRD  
**Position in ladder:** PLATFORM → MANUFACTURER → **DISTRIBUTOR** → WHOLESALER → RETAILER

---

## 1. What this feature does

A **Distributor** is depth 2 in the supply-chain ladder, onboarded by a Manufacturer (PSP) through the KYC flow. Once active, a Distributor can onboard **Wholesaler** children (the next rung down).

The Distributor is born (via KYC saga) with:
- A Tenant Admin (maker) and a designated Tenant Checker (checker), four-eyes at `person_id`.
- Admin keys: full maker base set + `org.onboard_child`, `org.create`, `screening.run` (non-leaf).
- Checker keys: full checker base set + `plugin.manage` (non-leaf).

Its account is subject to the **bank-details confirmation gate**: KYC approval → `VERIFIED`, not `ACTIVE`; single-use activation link emailed to the Distributor admin; admin confirms bank details → `ACTIVE`.

---

## 2. Actors

| Actor | What they do |
|-------|--------------|
| **Manufacturer Admin** | Onboards Distributor children through KYC (`org.onboard_child`). |
| **Manufacturer Checker** | Approves Distributor KYC decisions in the Manufacturer org. |
| **Distributor Admin** | Signs in at `/distributor`, confirms bank details (activation gate), onboards Wholesalers, manages users/roles/books. |
| **Distributor Checker** | Approves JEs, GL accounts, bank accounts, user/role assignments, KYC decisions in the Distributor org. |
| **Wholesaler Admin** | Child of this Distributor; signs in at `/wholesaler`. |

---

## 3. User stories

### US-D-1 — Manufacturer onboards a Distributor

**As a Manufacturer Admin,** I want to onboard a Distributor through KYC, so that a verified Distributor can distribute goods and onboard Wholesalers under me.

- **AC-D-1.1** Given a Manufacturer Admin holding `org.onboard_child`, when they start a new KYC application, then the sub-type selector offers `DISTRIBUTOR` (next rung below MANUFACTURER).
- **AC-D-1.2** Given a submitted Distributor KYC application, when it is accepted, then exactly one child tenant (`status=PENDING`, `subType=DISTRIBUTOR`, depth = manufacturer depth + 1), one KYC case, simulated IDENTITY+SANCTIONS checks, and suspended books are created in one transaction.
- **AC-D-1.3** Given a pending Distributor KYC case, when the Manufacturer Checker approves it, then the child tenant → `VERIFIED` (not `ACTIVE` yet — activation gate), books → `ACTIVE`, default CoA provisioned, activation link emailed to the Distributor admin.

### US-D-2 — Distributor Admin activates and operates

**As a Distributor Admin,** I want to confirm my bank details and operate my Distributor, so that I can sell to Wholesalers and buy from my Manufacturer.

- **AC-D-2.1** Given a Distributor Admin with generated credentials, when they sign in at `/distributor/login`, then an authenticated session scoped to that Distributor tenant is returned.
- **AC-D-2.2** Given bank details unconfirmed, when money-movement endpoints are called, then they return `403 ACCOUNT_NOT_ACTIVE` until the one-time activation link is clicked and bank details confirmed.
- **AC-D-2.3** Given bank details confirmed, when the Distributor Admin posts a balanced Journal Entry, then it posts through TigerBeetle (four-eyes: maker submits, Distributor Checker approves).

### US-D-3 — Distributor onboards Wholesaler children

**As a Distributor Admin,** I want to onboard Wholesaler children through KYC, so that my Wholesalers can distribute to Retailers under me.

- **AC-D-3.1** Given a Distributor Admin holding `org.onboard_child`, when they start a new KYC application, then the sub-type selector offers `WHOLESALER` (next rung below DISTRIBUTOR).
- **AC-D-3.2** Given a submitted Wholesaler KYC application, when the Distributor Checker approves it, then the Wholesaler child → `VERIFIED`, activation link emailed; Wholesaler → `ACTIVE` only after its admin confirms bank details.
- **AC-D-3.3** Given a Distributor Admin, when they attempt to onboard a non-child sub-type (e.g. RETAILER, MERCHANT), then the request is refused by core (ladder enforcement: Distributor may only onboard WHOLESALER).

### US-D-4 — Manufacturer directory sees its Distributor children

**As a Manufacturer Admin,** I want to see all Distributors I have onboarded, with KYC and activation status.

- **AC-D-4.1** Given a Manufacturer Admin, when they open the onboarding directory, then it lists child tenants paginated, server-side searchable/sortable, with subType chip `DISTRIBUTOR`, status, KYC case status, `bankDetailsConfirmed` flag.
- **AC-D-4.2** Given a Distributor child approved but unconfirmed, then the directory flags it `VERIFIED · not active`; platform escalation view can see it.

---

## 4. Backend contract

### 4.1 Existing behavior (already implemented)

- `TenantLadder.childSubTypeOf(MANUFACTURER)` → `"DISTRIBUTOR"` (already correct).
- `RoleTemplates.adminKeys("DISTRIBUTOR")` = ADMIN_BASE + ADMIN_ONBOARDING.
- `RoleTemplates.checkerKeys("DISTRIBUTOR", false)` = CHECKER_BASE + `plugin.manage`.
- `CoaTemplates.forTenant("DISTRIBUTOR")` — Distributor CoA template exists.
- KYC saga (`TenantChildrenService` via plugin) creates child tenant + admin + checker + case + checks + suspended books in one transaction.

### 4.2 Changes required

| File | Change |
|------|--------|
| `TenantLadder.java` | `childSubTypeOf(DISTRIBUTOR)` → `"WHOLESALER"` (already correct; no change). |
| Activation-gate PRD | Distributor is `VERIFIED` after KYC; activation link → `ACTIVE`. Documented in `org-activation-bank-details-confirmation-prd.md`. |

### 4.3 Database

- No new tables. `Tenant.subType` already holds `DISTRIBUTOR`. `hierarchy_path` enforces subtree isolation; Distributor sees only Wholesaler children (and itself).

---

## 5. Frontend contract

### 5.1 Portal (exists)

`portal-config.ts`: `PORTAL_DISTRIBUTOR` — `tenantSubType: 'DISTRIBUTOR'`, `/distributor`, accent `#a78bfa`, deliveryKey `distributor`. `distributor.html` entry exists. Route guard admits `DISTRIBUTOR` tenants.

### 5.2 Widget: `onboard.list` (exists)

`frontend/src/portals/shared/widgets/onboard/list/` — renders the onboarding directory with:
- Paginated, server-side searchable/sortable org table
- SubType chip, StatusBadge, KYC case status/risk
- "New onboarding" → KYC CaseForm drawer with `lockedSubType` = next rung (for a Distributor: `WHOLESALER`)
- Per-row Users / KYC / Act-as buttons

The `useNextLevel` hook (`TenantLadder.childSubTypeOf`) fixes what "New onboarding" may create — for a Distributor, `childSubType = WHOLESALER`.

### 5.3 Menu

Distributor portal menu includes: Onboarding directory, KYC reviews, Users, Roles, Ledger, Journal, Bank accounts, Audit. Published via `R__seed_portal_menus.sql`.

---

## 6. Security & invariants

- **Four-eyes at `person_id`:** Distributor KYC decisions (Manufacturer maker ≠ checker); Distributor-internal JE/GL/bank/user/role approvals (Distributor maker ≠ checker).
- **Ladder enforcement:** Core (`TenantLadder.childSubTypeOf`) refuses a Distributor onboarding anything other than WHOLESALER. UI hides disallowed sub-types; core is the PDP.
- **Activation gate:** Distributor is `VERIFIED` after KYC; money movement blocked until bank-details confirmation.
- **Non-leaf:** Distributor holds `org.onboard_child`, `org.create`, `screening.run` (admin) and `plugin.manage` (checker).
- **Tenant subtree isolation:** Distributor sees Wholesaler children and below; not Manufacturer/Platform data.
- **No token in browser:** activation link single-use; BFF session cookie only.

---

## 7. Done when

- [ ] `TenantLadder.childSubTypeOf(DISTRIBUTOR) === "WHOLESALER"`
- [ ] Distributor admin can open KYC case for Wholesaler child; approval → `VERIFIED` + activation link
- [ ] Distributor portal renders at `/distributor` without `/no-access` wall
- [ ] Money-movement endpoints return `403 ACCOUNT_NOT_ACTIVE` while bank-unconfirmed
- [ ] Distributor admin cannot onboard non-WHOLESALER children (core refusal + UI hidden)
- [ ] Distributor directory (onboard.list) shows `DISTRIBUTOR` children with KYC + bank-confirmation flags
- [ ] User stories US-D-1..US-D-4 covered by tests
