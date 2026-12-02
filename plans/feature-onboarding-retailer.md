# FSP Feature — Organization Onboarding: Retailer

**Status:** Draft — new sub-type  
**Feature id:** `onboarding.retailer`  
**Widget id:** `onboard.retailer` (context: `WHOLESALER`, `DISTRIBUTOR`)  
**New sub-type:** `RETAILER`  
**Related PRD:** `plans/org-activation-bank-details-confirmation-prd.md` (bank-details confirmation gate applies)  
**Related:** Phase-0 PRD §3.10 (KYC onboarding), `TenantLadder.RUNGS`, `RoleTemplates`, `portal-config.ts`

---

## 1. What this feature does

Add **RETAILER** as a new organization sub-type in the FSP supply-chain ladder. A Retailer is the consumer-facing leaf of the chain: it buys from a Wholesaler (or Distributor) and sells to end customers. It onboards **no children** (leaf), holds no `org.onboard_child`/`org.create`/`screening.run` keys, and is subject to the **bank-details confirmation gate** from the activation-gate PRD — its account is `VERIFIED` after KYC approval and becomes `ACTIVE` only when its admin confirms the settlement bank details via the one-time link.

### Position in the ladder

Recommended ladder (change to `TenantLadder.RUNGS`):

```
PLATFORM → MANUFACTURER → DISTRIBUTOR → WHOLESALER → RETAILER (leaf)
```

`MERCHANT` remains a recognized sub-type but is treated as an off-ladder leaf (like `DEALER`) — recognized for existing data, not part of the ascending onboarding chain. This avoids re-parenting existing MERCHANT tenants.

---

## 2. Actors

| Actor | What they do |
|-------|--------------|
| **Wholesaler Admin** | Onboards Retailer children through the KYC flow (`org.onboard_child`). |
| **Wholesaler Checker** | Approves Retailer KYC decisions and four-eyes requests in the Wholesaler org. |
| **Retailer Admin** | Signs in at `/retailer`, confirms bank details (activation gate), manages users/roles/books, cannot onboard children. |
| **Retailer Checker** | Approves JEs, GL accounts, bank accounts, user/role assignments in the Retailer org. |
| **Platform Admin** | Sees all Retailers in the directory; escalation view for unconfirmed Retailers (activation-gate PRD US-4). |

---

## 3. User stories

### US-R-1 — Wholesaler onboards a Retailer

**As a Wholesaler Admin,** I want to onboard a Retailer through KYC, so that a verified Retailer can trade under my Wholesaler.

- **AC-R-1.1** Given a Wholesaler Admin holding `org.onboard_child`, when they start a new KYC application, then the sub-type selector offers `RETAILER` (next rung below WHOLESALER).
- **AC-R-1.2** Given a submitted Retailer KYC application, when it is accepted, then exactly one child tenant (`status=PENDING`, `subType=RETAILER`, depth = wholesaler depth + 1), one KYC case, simulated IDENTITY+SANCTIONS checks, and suspended books are created in one transaction.
- **AC-R-1.3** Given a pending Retailer KYC case, when the Wholesaler Checker approves it, then the child tenant → `VERIFIED` (NOT `ACTIVE` yet), books → `ACTIVE`, default CoA provisioned, and a single-use activation link is emailed to the Retailer admin (bank-details confirmation gate).
- **AC-R-1.4** Given the activation-gate PRD, when the Retailer admin confirms bank details via the one-time link, then the Retailer → `ACTIVE`, `bankDetailsConfirmed = true`.

### US-R-2 — Retailer Admin activates and operates

**As a Retailer Admin,** I want to sign in, confirm my bank details, and operate my Retailer organization, so that I can buy from my Wholesaler and sell to customers.

- **AC-R-2.1** Given a Retailer Admin with generated credentials, when they sign in at `/retailer/login`, then an authenticated session scoped to that Retailer tenant is returned.
- **AC-R-2.2** Given a signed-in Retailer Admin whose bank details are unconfirmed, when they open the Retailer portal, then the portal renders but money-movement endpoints (JE posting, payouts) return `403 ACCOUNT_NOT_ACTIVE` until bank-details confirmation.
- **AC-R-2.3** Given the one-time activation link, when the Retailer Admin clicks it, answers the admin-only secret, and confirms the displayed bank details, then the Retailer → `ACTIVE` and money-movement endpoints are allowed.
- **AC-R-2.4** Given a Retailer Admin, when they attempt to onboard a child organization, then the option is absent (leaf) and `org.onboard_child` is not held.

### US-R-3 — Wholesaler directory sees its Retailer children

**As a Wholesaler Admin,** I want to see all Retailers I have onboarded, with their KYC and activation status, so that I can manage my network.

- **AC-R-3.1** Given a Wholesaler Admin, when they open the onboarding directory, then it lists child tenants paginated, server-side searchable/sortable, with subType chip `RETAILER`, status, KYC case status, and `bankDetailsConfirmed` flag.
- **AC-R-3.2** Given a Retailer child, when its KYC is approved but bank details unconfirmed, then the directory flags it as `VERIFIED · not active` and the activation-gate escalation view (platform) can see it.

---

## 4. Backend contract

### 4.1 Changes required

| File | Change |
|------|--------|
| `backend/core/src/main/java/com/fsp/core/tenant/TenantLadder.java` | Add `"RETAILER"` to `RUNGS` after `"WHOLESALER"`: `[MANUFACTURER, DISTRIBUTOR, WHOLESALER, RETAILER]`. `childSubTypeOf(WHOLESALER)` → `"RETAILER"`, `childSubTypeOf(RETAILER)` → `null` (leaf). |
| `backend/core/src/main/java/com/fsp/core/tenant/Tenant.java` | `subType` comment: add `RETAILER` to the documented enum (`MANUFACTURER \| DISTRIBUTOR \| DEALER \| WHOLESALER \| MERCHANT \| RETAILER`). |
| `backend/core/src/main/java/com/fsp/core/rbac/RoleTemplates.java` | `LEAF_SUB_TYPES` add `"RETAILER"` (Retailer holds no onboarding keys). `adminKeys("RETAILER")` = ADMIN_BASE only (no ADMIN_ONBOARDING). `checkerKeys("RETAILER", false)` = CHECKER_BASE only (no `plugin.manage` — leaf). |
| `backend/core/src/main/java/com/fsp/core/tenant/TenantService.java` | `createPsp` unchanged (PSP stays MANUFACTURER). Retailer is created only via the KYC plugin saga (`TenantChildrenService`), not via `POST /v1/tenants` directly. |
| `backend/core/src/main/java/com/fsp/core/ledger/CoaTemplates.java` | Add `forTenant("RETAILER")` CoA template (Retailer book: Customer Deposits, Cash at Bank, Fee Revenue — similar to Merchant subset). |

### 4.2 Activation-gate binding

The activation-gate PRD applies to Retailer:
- KYC approval → `VERIFIED`, `bankDetailsConfirmed = false`
- Single-use activation link emailed to Retailer admin
- Confirmation → `ACTIVE`, `bankDetailsConfirmed = true`, `confirmedAt/By`, audit + outbox
- Money-movement endpoints reject `403 ACCOUNT_NOT_ACTIVE` while unconfirmed

### 4.3 Database

- No new table: `Tenant.subType` already holds the value; `RETAILER` is a new enum value.
- Migration note: add `RETAILER` to any CHECK constraint on `tenant.subType` if one exists; otherwise no migration needed (open domain). Verify `TenantRepository` queries are sub-type agnostic (they are — filtered by `parentTenantId` / `hierarchy_path`).

---

## 5. Frontend contract

### 5.1 Portal config

`frontend/src/portals/portal-config.ts` — add:

```ts
export const PORTAL_RETAILER: PortalConfig = {
  tenantSubType: 'RETAILER',
  basePath: '/retailer',
  label: 'Retailer',
  accent: '#10b981',
  storageKey: 'fsp.retailer.session',
  deliveryKey: 'retailer',
};
```

Add `PORTAL_RETAILER` to `orgPortals` in `deliveryKeyForTenant` and `portalLabel`.

### 5.2 New portal entry

- `retailer.html` entry point (like `merchant.html`) booting `OrgApp` with `port=portals.portal.retailer`.
- Vite/workbench entry for `retailer`.
- Route guard: `/retailer/*` admits tenants whose `deliveryKeyForTenant` → `retailer`.

### 5.3 Widget: `onboard.retailer` (new)

| Field | Value |
|-------|-------|
| id | `onboard.retailer` |
| contexts | `['WHOLESALER', 'DISTRIBUTOR']` |
| requires | `['org.onboard_child']` |
| category | `onboarding` |
| actions | `org.create` (start Retailer KYC application) |

Renders in the Wholesaler/Distributor portal onboarding directory: "New onboarding" → KYC form with `subType` pre-locked to `RETAILER` (hint: "Below a Wholesaler you can onboard a Retailer only").

### 5.4 KYC CaseForm binding

`SUB_TYPES` in `kyc/manage/model.ts` — add `'RETAILER'`:
```ts
export const SUB_TYPES = ['MANUFACTURER', 'DISTRIBUTOR', 'DEALER', 'WHOLESALER', 'MERCHANT', 'RETAILER'] as const;
```

The CaseForm `lockedSubType` for a Wholesaler is `'RETAILER'`; for a Distributor it is also `'RETAILER'` (Distributor's next rung is WHOLESALER, so a Distributor cannot directly onboard a Retailer under the strict ladder — only a Wholesaler can; document this boundary).

Wait — under the recommended ladder, Distributor's next rung is WHOLESALER, not RETAILER. So `onboard.retailer` context should be `WHOLESALER` only (strict ladder). I'll note DISTRIBUTOR as optional if the business allows skipping a rung; default = WHOLESALER only.

---

## 6. Security & invariants

- **Four-eyes at `person_id`:** Retailer KYC decisions require Wholesaler maker ≠ checker; Retailer-internal JE/GL/bank approvals require Retailer maker ≠ checker.
- **Leaf sub-type:** Retailer holds no `org.onboard_child`, `org.create`, `screening.run`; cannot onboard children.
- **Activation gate:** Retailer is `VERIFIED` after KYC, not `ACTIVE`; money movement blocked until bank-details confirmation (per activation-gate PRD).
- **Tenant subtree isolation:** Retailer sees only itself (leaf, no children); Wholesaler sees its Retailer subtree.
- **No token in browser:** Retailer activation link is single-use server-side ticket; BFF session cookie only after login.

---

## 7. Done when

- [ ] `TenantLadder.RUNGS` includes `RETAILER` as final leaf; `childSubTypeOf(WHOLESALER) === "RETAILER"`, `childSubTypeOf(RETAILER) === null`
- [ ] `RoleTemplates.LEAF_SUB_TYPES` includes `RETAILER`; no onboarding keys for Retailer admin/checker
- [ ] `CoaTemplates.forTenant("RETAILER")` returns a Retailer CoA template
- [ ] `portal-config.ts` has `PORTAL_RETAILER` + `retailer.html` entry + route
- [ ] `SUB_TYPES` includes `RETAILER`; KYC CaseForm can lock subType to `RETAILER`
- [ ] Wholesaler can open a KYC case for a Retailer child; approval → `VERIFIED` + activation link
- [ ] Retailer portal renders; money-movement endpoints return `403 ACCOUNT_NOT_ACTIVE` until bank-confirmed
- [ ] Activation-gate PRD user story US-R-1..US-R-3 covered by tests
