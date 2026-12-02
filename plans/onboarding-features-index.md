# FSP Onboarding Features — Index

**Status:** Draft  
**Scope:** Organization onboarding for each specific type: Manufacturer (PSP), Distributor, Wholesaler, Retailer, Dealer, Merchant  
**Related PRD:** `plans/org-activation-bank-details-confirmation-prd.md`  
**Related issue:** arunsoman/FinancialServicesPlatform#17  
**Parent design:** `plans/phase-0-prd.md` §3.10 KYC/Onboarding

---

## Feature documents (one per onboarding type)

| Feature | File | Sub-type | Ladder position | Leaf? | Onboards |
|---------|------|----------|-----------------|-------|----------|
| Manufacturer (PSP) | `feature-onboarding-manufacturer.md` | `MANUFACTURER` | `RUNGS[0]`, under PLATFORM | No | DISTRIBUTOR |
| Distributor | `feature-onboarding-distributor.md` | `DISTRIBUTOR` | `RUNGS[1]`, under MANUFACTURER | No | WHOLESALER |
| Wholesaler | `feature-onboarding-wholesaler.md` | `WHOLESALER` | `RUNGS[2]`, under DISTRIBUTOR | No | RETAILER |
| Retailer | `feature-onboarding-retailer.md` | `RETAILER` | `RUNGS[3]`, under WHOLESALER (NEW) | Yes | None |
| Dealer | `feature-onboarding-dealer.md` | `DEALER` | Off-ladder (not in RUNGS) | Yes | None |
| Merchant | `feature-onboarding-merchant.md` | `MERCHANT` | Off-ladder leaf (was RUNGS[3]) | Yes | None |

## Activation-gate binding (applies to all onboarded supply-chain tenants)

Per `plans/org-activation-bank-details-confirmation-prd.md`:

- **PSP / Manufacturer** — born `ACTIVE`/`VERIFIED` (platform-vouched). **Exempt** from the bank-details confirmation gate.
- **Distributor, Wholesaler, Retailer, Merchant, Dealer** — KYC approval → `VERIFIED` (not `ACTIVE`); single-use activation link emailed to the org admin; admin clicks link, answers the admin-only secret, confirms bank details → `ACTIVE` with `bankDetailsConfirmed = true`. Money-movement endpoints return `403 ACCOUNT_NOT_ACTIVE` while unconfirmed.

## Ladder (recommended, after Retailer is added)

```
PLATFORM
  └─ MANUFACTURER (PSP, depth 1)  → onboards DISTRIBUTOR
        └─ DISTRIBUTOR (depth 2)   → onboards WHOLESALER
              └─ WHOLESALER (depth 3) → onboards RETAILER (depth 4, leaf)
                    └─ RETAILER (leaf, depth 4) → onboards nothing
```

Off-ladder (not in `RUNGS`): `DEALER`, `MERCHANT` — recognized sub-types, can exist as tenants, onboard nothing, are not offered as a parent's next rung.

## Cross-cutting invariants (AGENTS.md §1 & §2)

1. Four-eyes at `person_id` — maker ≠ checker for KYC decisions, JEs, GL accounts, bank accounts, user/role assignments. Machine actors never maker/checker.
2. Tenant subtree isolation via `hierarchy_path`.
3. Bank-details confirmation gate transaction: tenant mutation + audit + outbox row in one DB transaction (`correlation_id`).
4. Tokens never enter browser — activation link is single-use server-side ticket; BFF session cookie only.
5. Pagination + server-side sort + server-side search on every collection endpoint (`onboard.list`).

## Suggested implementation order

1. **`plans/org-activation-bank-details-confirmation-prd.md`** — review & approve the activation gate (blocks all non-PSP onboarding activation).
2. **`feature-onboarding-retailer.md`** — add `RETAILER` sub-type to `TenantLadder.RUNGS`, `RoleTemplates.LEAF_SUB_TYPES`, `CoaTemplates`, `portal-config.ts`, `SUB_TYPES`, `retailer.html` entry.
3. **`feature-onboarding-distributor.md`** — confirm Distributor onboards WHOLESALER; activation gate applies.
4. **`feature-onboarding-wholesaler.md`** — confirm Wholesaler now onboards RETAILER (not MERCHANT) as next rung; activation gate applies.
5. **`feature-onboarding-merchant.md`** — MERCHANT removed from `RUNGS`; off-ladder leaf; activation gate applies.
6. **`feature-onboarding-dealer.md`** — DEALER off-ladder; activation gate applies.
7. **`feature-onboarding-manufacturer.md`** — codify existing PSP onboarding; document PSP exemption from activation gate.

Each feature doc carries its own user stories (`US-*-n`), acceptance criteria (`AC-*-n.n`), backend contract, frontend contract, security/invariants, and a "Done when" checklist.
