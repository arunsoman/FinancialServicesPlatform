# FSP Feature — Organization Onboarding: Others (Dealer, Merchant, and off-ladder types)

**Status:** Draft (documents existing behavior + activation-gate binding)  
**Feature id:** `onboarding.others`  
**Sub-types:** `DEALER` (off-ladder, no rung), `MERCHANT` (leaf, existing), plus any future off-ladder types  
**Related:** `feature-onboarding-retailer.md` (RETAILER is the new ladder leaf), activation-gate PRD  
**Ladder position:** Off-ladder / leaf — onboards nothing, is not a rung in the ascending chain

---

## 1. What this feature does

Document and bind the **off-ladder and leaf organization types** that are not part of the ascending supply-chain rungs:

- **DEALER** — a recognized sub-type with no rung: it onboards nothing and nothing onboards it via the ladder. A Dealer can exist as a standalone tenant (e.g. created directly by a Platform Admin or as a special case) but does not participate in `MANUFACTURER → DISTRIBUTOR → WHOLESALER → RETAILER` progression.
- **MERCHANT** — the current leaf of the supply chain (until RETAILER is added as the new final leaf). A Merchant onboards nothing. It can be a child of WHOLESALER (or DISTRIBUTOR under legacy configurations). Subject to the bank-details confirmation gate.
- **Future off-ladder types** — any sub-type not in `TenantLadder.RUNGS`; `childSubTypeOf` returns `null` for them and they are not offered in the "New onboarding" sub-type selector.

All of these share:
- Born (via KYC saga) with a Tenant Admin (maker) + designated Tenant Checker (checker), four-eyes at `person_id`.
- Admin keys: maker base set only (no `org.onboard_child`/`org.create`/`screening.run`).
- Checker keys: checker base set only (no `plugin.manage`).
- Subject to the **bank-details confirmation gate**: KYC approval → `VERIFIED`, activation link, admin confirms → `ACTIVE`.

---

## 2. Actors

| Actor | What they do |
|-------|--------------|
| **Parent org Admin** (Wholesaler/Distributor/Manufacturer) | Onboards a Merchant child through KYC (if the ladder permits the parent's next rung). |
| **Parent org Checker** | Approves the Merchant KYC decision. |
| **Merchant/Dealer Admin** | Signs in at the org portal (`/merchant` or `/dealer`), confirms bank details (activation gate), manages users/roles/books, cannot onboard children. |
| **Merchant/Dealer Checker** | Approves JEs, GL accounts, bank accounts, user/role assignments in their org. |
| **Platform Admin** | Sees all off-ladder/leaf orgs in the directory; escalation view for unconfirmed ones. |

---

## 3. User stories

### US-O-1 — Parent onboards a Merchant (existing behavior)

**As a Wholesaler Admin,** I want to onboard a Merchant through KYC, so that a verified Merchant can trade under my Wholesaler.

- **AC-O-1.1** Given a Wholesaler Admin (post-RETAILER change, the next rung is RETAILER not MERCHANT), when they attempt to onboard a MERCHANT, then core refuses it (ladder: Wholesaler may onboard RETAILER only). **Note:** Before the RETAILER change, MERCHANT was the next rung below WHOLESALER.
- **AC-O-1.2** Given a Distributor Admin under a legacy configuration where MERCHANT is the next rung, when they submit a Merchant KYC application, then exactly one child tenant (`subType=MERCHANT`, status `PENDING`), KYC case, checks, suspended books are created in one transaction.
- **AC-O-1.3** Given a pending Merchant KYC case, when the parent Checker approves it, then the Merchant → `VERIFIED` (activation gate), activation link emailed, → `ACTIVE` after bank-details confirmation.

### US-O-2 — Merchant Admin activates and operates

**As a Merchant Admin,** I want to confirm my bank details and operate my Merchant organization, so that I can buy and sell.

- **AC-O-2.1** Given a Merchant Admin with generated credentials, when they sign in at `/merchant/login`, then an authenticated session scoped to that Merchant tenant is returned.
- **AC-O-2.2** Given bank details unconfirmed, when money-movement endpoints are called, then they return `403 ACCOUNT_NOT_ACTIVE` until confirmation.
- **AC-O-2.3** Given bank details confirmed, when the Merchant Admin creates a balanced Journal Entry, then it posts through TigerBeetle (four-eyes: Merchant Checker approves).
- **AC-O-2.4** Given a Merchant Admin, when they attempt to onboard a child, then the option is absent (leaf) and `org.onboard_child` is not held.

### US-O-3 — Dealer organization (off-ladder)

**As a Platform Admin,** I want to provision a Dealer organization as a standalone off-ladder tenant, so that it can operate outside the manufacturer→distributor→wholesaler→retailer chain.

- **AC-O-3.1** Given the platform root, when a Dealer tenant is created, then its `subType=DEALER` and `childSubTypeOf` returns `null` — it onboards nothing and is not offered as a child sub-type in any parent's "New onboarding" selector.
- **AC-O-3.2** Given a Dealer Admin, when they sign in, then the dealer portal renders (or, if no dedicated dealer portal exists, the nearest applicable portal per `deliveryKeyForTenant` fallback).
- **AC-O-3.3** Given a Dealer, when KYC is approved, then the activation-gate applies: `VERIFIED` → activation link → bank-details confirmation → `ACTIVE`.

### US-O-4 — Directory shows off-ladder/leaf children

**As any parent-org Admin,** I want to see all my leaf/off-ladder children (Merchant, Dealer) with KYC and activation status.

- **AC-O-4.1** Given a parent Admin, when they open the onboarding directory, then it lists child tenants paginated, server-side searchable/sortable, with subType chip (`MERCHANT`, `DEALER`, etc.), status, KYC case status, `bankDetailsConfirmed` flag.
- **AC-O-4.2** Given a leaf child approved but unconfirmed, then the directory flags it `VERIFIED · not active`; platform escalation view (activation-gate PRD US-4) can see it.

---

## 4. Backend contract

### 4.1 Existing behavior (already implemented)

| Aspect | Status |
|--------|--------|
| `Tenant.subType` includes `DEALER`, `MERCHANT` | Already present (Tenant.java:26) |
| `TenantLadder.RUNGS` = `[MANUFACTURER, DISTRIBUTOR, WHOLESALER, MERCHANT]` | MERCHANT is `RUNGS[3]` = final leaf today |
| `RoleTemplates.LEAF_SUB_TYPES = {MERCHANT}` | MERCHANT holds no onboarding keys; DEALER is not in RUNGS so `childSubTypeOf` returns null for it too |
| `CoaTemplates.forTenant("MERCHANT")` | Merchant CoA template exists (Customer Deposits, Cash at Bank, Fee Revenue) |
| KYC saga creates child tenant + admin + checker + case + checks + suspended books | Already implemented (TenantChildrenService via plugin) |

### 4.2 Changes required (to add RETAILER as new final leaf; MERCHANT becomes off-ladder)

| File | Change |
|------|--------|
| `TenantLadder.java` | `RUNGS` → `[MANUFACTURER, DISTRIBUTOR, WHOLESALER, RETAILER]`. MERCHANT removed from RUNGS (off-ladder like DEALER). `childSubTypeOf(WHOLESALER)` → `"RETAILER"`, `childSubTypeOf(MERCHANT)` → `null`, `childSubTypeOf(DEALER)` → `null`. |
| `RoleTemplates.java` | `LEAF_SUB_TYPES` → `{MERCHANT, RETAILER}`. Both hold no onboarding keys. |
| `portal-config.ts` | Ensure `deliveryKeyForTenant` maps `MERCHANT` → `/merchant`, `DEALER` → nearest fallback (or `/merchant` if no dealer portal). |
| `kyc/manage/model.ts` `SUB_TYPES` | Already includes `DEALER`, `MERCHANT`; add `RETAILER` (see feature-onboarding-retailer.md). |

### 4.3 Activation-gate binding (applies to all leaf/off-ladder types)

- KYC approval → `VERIFIED`, `bankDetailsConfirmed = false`
- Single-use activation link emailed to org admin
- Confirmation → `ACTIVE`, `bankDetailsConfirmed = true`, `confirmedAt/By`, audit + outbox in one transaction
- Money-movement endpoints reject `403 ACCOUNT_NOT_ACTIVE` while unconfirmed

### 4.4 Database

- No new tables. `Tenant.subType` is an open domain (VARCHAR). Verify any CHECK constraint includes `DEALER`, `MERCHANT`, `RETAILER`.

---

## 5. Frontend contract

### 5.1 Portals (exist)

| Portal | Config | Path | Notes |
|--------|--------|------|-------|
| Merchant | `PORTAL_MERCHANT` | `/merchant` | Leaf; accent `#f2c94c` |
| Dealer | (none dedicated) | — | Falls back via `deliveryKeyForTenant`; add `PORTAL_DEALER` if a dealer.html entry is desired |

### 5.2 Widget: `onboard.list` (exists)

Renders the directory for any parent org. The `useNextLevel` hook (`TenantLadder.childSubTypeOf`) returns:
- `null` for MERCHANT/DEALER (leaf) → "New onboarding" disabled, hint: "This organization is the last level — it doesn't onboard organizations."
- Next rung for WHOLESALER → RETAILER (after the RETAILER change)
- Next rung for DISTRIBUTOR → WHOLESALER
- Next rung for MANUFACTURER → DISTRIBUTOR

### 5.3 KYC CaseForm binding

`SUB_TYPES` includes `DEALER`, `MERCHANT`, `RETAILER`. The `lockedSubType` is set by the parent's next rung; leaf parents show no sub-type selector (onboarding disabled).

---

## 6. Security & invariants

- **Four-eyes at `person_id`:** Leaf-org-internal JE/GL/bank/user/role approvals require maker ≠ checker at `person_id`.
- **Leaf sub-type:** Merchant, Dealer, Retailer hold no `org.onboard_child`, `org.create`, `screening.run`; cannot onboard children.
- **Ladder enforcement:** Core refuses off-ladder onboarding (e.g. Wholesaler → MERCHANT after RETAILER is the next rung). UI hides disallowed sub-types; core is the PDP.
- **Activation gate:** Applies to Merchant and Dealer (and Retailer): `VERIFIED` after KYC, not `ACTIVE`; money movement blocked until bank-details confirmation.
- **Tenant subtree isolation:** Leaf orgs see only themselves.
- **No token in browser:** activation link single-use; BFF session cookie only.

---

## 7. Done when

- [ ] `TenantLadder.RUNGS` updated; MERCHANT/DEALER are off-ladder (`childSubTypeOf` returns null)
- [ ] `RoleTemplates.LEAF_SUB_TYPES = {MERCHANT, RETAILER}`; no onboarding keys for leaf admins/checkers
- [ ] Merchant portal (`/merchant`) renders; Dealer falls back via `deliveryKeyForTenant`
- [ ] `onboard.list` shows leaf children with `bankDetailsConfirmed` flag; "New onboarding" disabled for leaves
- [ ] Money-movement endpoints return `403 ACCOUNT_NOT_ACTIVE` for unconfirmed Merchant/Dealer
- [ ] Activation-gate PRD applies to Merchant/Dealer; user stories US-O-1..US-O-4 covered by tests
