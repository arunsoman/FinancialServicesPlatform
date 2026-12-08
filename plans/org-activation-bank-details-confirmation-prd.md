# FSP PRD — Organization Account Activation Gated on Admin Bank-Details Confirmation

**Status:** Decided — owner answers recorded 2026-12-09 (issue #19 and #17 decision comments); implementation follows this text verbatim  
**Proposed branch:** `feat/org-activation-bank-details-confirmation`  
**Related:** Issue #17 "Organization Onboarding & Portal Enhancements", issue #21 "Isolate the transaction (Back Office) plane" (assumed in place), Phase-0 PRD (`plans/phase-0-prd.md` §3.10 KYC/Onboarding), AGENTS.md §1 & §2  
**Author:** platform engineering (agent-assisted)

**Decision record:**
- https://github.com/arunsoman/FinancialServicesPlatform/issues/19#issuecomment-7527868921
- https://github.com/arunsoman/FinancialServicesPlatform/issues/17#issuecomment-7527868010

---

## 1. Goal

Make an organization's account **active for money movement only after the organization's admin signs in and confirms that the bank details held by the Back Office are correct**.

- **Trigger.** A one-time email link that opens the **Secure Link Gateway** (§5.2). The real confirmation page is not shown until the admin passes a per-user challenge. The deciding factor is a fresh SMS code sent by the Back Office; per-user knowledge questions are an extra layer.
- **Confirmation.** The admin registers a passkey with the Back Office and **signs the confirmation** over a hash of the bank details.
- **Later changes.** Once confirmed, bank details change only through the Back Office change process from #21 §5.5: two different back-office staff, re-screening, then re-confirmation through the Gateway.

This requirement builds on issue #17 (KYC-driven onboarding, the UBO admin, Maker/Checker, customer ID fields) and on issue #21 (Back Office / Engagement planes). The confirmation, the activation gate and the change process are **Back Office** writes. The portal only hosts the page and shows read-only status that the Back Office publishes as events.

---

## 2. Background

Issue #17's seven review questions were answered by the owner on 2026-12-09:

| # | Question | Owner decision |
|---|----------|----------------|
| Q1 | How the UBO receives access | **No PDF, no credentials in email.** The welcome email carries organization details plus a Secure Link Gateway link; the UBO sets up sign-in themselves, with a passkey required. |
| Q2 | UBO username | **B.** Legal Business Name + optional registration number, with a `-2`, `-3`… suffix on collision. The username is not secret, and sign-in never reveals whether a username exists. |
| Q3 | UBO permissions | **A.** `TENANT_ADMIN` (`user.manage`, `role.assign`, read rights), **no money rights decided on the portal side**. A fresh passkey check is required before managing users. |
| Q4 | Table split | **Replaced by #21:** every table in exactly one plane, no cross-plane foreign keys, reference data copied by events. |
| Q5 | Maker/Checker creation | **Keep the checker approval, made stronger.** A different person approves at `person_id`; the user's roles take effect only after Gateway activation and passkey registration; no self-approval, no granting above one's own roles, no single person holding both `TENANT_MAKER` and `TENANT_CHECKER`; if the only checker is unavailable, approval escalates one level up; every user change notifies all org admins. |
| Q6 | Welcome email failure | **B.** 3 attempts with growing, randomized delays; then flag on the org, alert ops, let the admin re-send (each re-send kills the previous link). |
| Q7 | Customer ID fields | **A.** Required for new registrations; existing rows left alone (`NOT VALID`); filled in at the next KYC refresh. Expiry must be in the future. The ID number is masked except for `kyc.review`, and every read is audited. |

Phase-0 (`plans/phase-0-prd.md` §3.10.6) activates a tenant on KYC approval. **On `staging` today**, a VERIFIED verdict sets the tenant ACTIVE and opens its books (`TenantVerificationService.activateTenant`).

This PRD changes that for gated types:
- KYC approval makes the tenant `VERIFIED`. Books still open at the verdict.
- The Back Office keeps `money_active = false` until the admin confirms through the Gateway.

---

## 3. Scope

### In scope

1. **Activation gate (Back Office).** A gated tenant that passes KYC cannot move money until its admin confirms the settlement bank details held by the Back Office.
2. **Secure Link Gateway (§5.2).** Used for user activation (#17), password reset, and this confirmation.
3. **Bank details to confirm.** At the verdict, the Back Office receives the KYC bank account as a command and stores it as *pending confirmation*. The admin confirms the **Back Office copy**.
4. **Confirmation = passkey registration + signature.** ACTIVE, `bank_details_confirmed`, the audit record and the outbox event are written in one transaction.
5. **`403 ACCOUNT_NOT_ACTIVE`.** One check that fails closed, at the Back Office command API, in front of every money command.
6. **Bank-details change process.** Follows #21 §5.5. Also blocks the in-organization `BANK_ACCOUNT_CREATE` path for orgs that have confirmed.
7. **Reminders and escalation.** Starts after a 7-day quiet period. Never deactivates automatically.
8. **Rate-limited re-issue and grandfathering.** Re-issue is limited per org; orgs already ACTIVE are grandfathered (§5.8).
9. **User stories** for each onboarding type (§6), plus the API surface, UI screens, security binding and acceptance criteria.

### Out of scope

- Document upload/OCR, PEP/adverse-media providers, real bank connectivity.
- The #21 platform work itself (planes, workforce IdP, command API, WebAuthn transaction signing). It is assumed in place.

---

## 4. Actors

| Actor | Role in this PRD |
|-------|------------------|
| **Platform Admin / platform oversight** | Sees all orgs with activation status; receives escalations for stale unconfirmed orgs; may re-issue a link on the org's behalf. |
| **Back-office staff (two different people)** | Approve bank-details changes (#21 §5.5). |
| **Organization Admin (the UBO admin from #17)** | Owns onboarding. Receives the link, passes the Gateway, registers a passkey, signs the confirmation. Personal action; cannot be delegated. |
| **Customer** | End customer whose ID details are captured (#17 §3); not part of the activation gate. |

---

## 5. Requirement details

### 5.1 Activation lifecycle

```
KYC PENDING_REVIEW
   │ (approve)
   ▼
TENANT VERIFIED  — books open (as today); Back Office: money_active=false, bank_details_confirmed=false
   │  Back Office stores the KYC bank account as PENDING_CONFIRMATION
   │  Back Office issues a Gateway link (purpose CONFIRM_BANK_DETAILS) → email to the org admin
   ▼
Admin opens link → "Continue" (claims link to this browser)
   → SMS code from Back Office + 2 random per-user questions (5 tries total)
   │
   ├─ pass → register passkey with Back Office → view Back Office bank details
   │        → sign confirmation (passkey over bank-details hash)
   │        → ONE transaction: money_active=true, bank_details_confirmed=true,
   │          confirmed_at/by, link consumed, audit + outbox Organization.BankDetailsConfirmed
   │
   └─ fail / locked / expired → stay VERIFIED; re-issue (3 per 24h per org) kills the old link and code
```

**Gated types:** Distributor, Wholesaler, Retailer, Merchant, Dealer.

**Exempt types:** PSP and Manufacturer are ACTIVE from birth. Their Back Office copy has `bank_details_confirmed = true` from birth, so the gate needs no special-case code.

### 5.2 Secure Link Gateway

**Owner requirement:** the real page is not visible until the user answers a secret that only they know. That secret is per user and never fixed.

**Why the deciding factor is a one-time code.** Static facts are not secrets against the #21 threat model:
- the email is the address the link was sent to;
- company registers are public, and 4 digits is only 10,000 guesses;
- dates of birth sit in KYC files, which #21 assumes can be stolen.

NIST SP 800-63B-4 (2025) bans knowledge questions like these as a sign-in factor. They stay as an extra layer and never open the gate on their own.

1. **Email.** Contains only a link to the gateway:
   - a random token of at least 256 bits, placed after `#` so it never reaches servers, logs or the Referer header;
   - only a SHA-256 hash is stored;
   - each link is tied to one `person_id` and one purpose (`ACTIVATE_USER`, `RESET_PASSWORD`, `CONFIRM_BANK_DETAILS`).

   No password, PDF or bank data in the email.
2. **Link lifetime per purpose.**
   - `ACTIVATE_USER` and `CONFIRM_BANK_DETAILS`: 72 h.
   - `RESET_PASSWORD`: 30 min.
3. **Opening the link uses nothing up.** The page shows only "Continue". Corporate email scanners open every link automatically, so a link used up on open would be dead before the person clicks it.
4. **"Continue" claims the link for that browser** (BFF session). Any other browser then gets `410 GONE`. The gateway then:
   - sends a **6-digit SMS code**, valid 5 minutes;
   - asks **2 per-user questions**, drawn at random per attempt from facts that are not public and not shown in the portal (date of birth, last 4 of the person's ID number). **Never the email.**
   - allows **5 tries in total** across code and questions; after that the link is locked and must be re-issued;
   - shows **one generic error** that never says which answer was wrong;
   - sends at most 3 SMS per link, and only after the link is claimed.
5. **When both pass**, the real page is shown with a 10-minute session tied to the browser. The link is permanently dead (`410 GONE`).
6. **Sign-in setup.**
   - A **passkey is required**.
   - Password + authenticator app is the fallback for devices without passkeys.
   - Passwords follow NIST: at least 15 characters, checked against breached-password lists, no complexity rules.
7. **Detective controls.**
   - An "account activated / password reset / bank details confirmed" notice goes to both email and phone.
   - Every step is audited, and lockouts raise an alert.
   - A lost phone means no self-service: an assisted re-issue approved by two people.
8. **Planes (#21).**
   - In the portal (customer) build, the customer IdP sends the code.
   - In the Back Office build (this PRD), the Back Office sends it through its **own SMS sender**, so the code never passes through the portal side.

### 5.3 Bank-details confirmation screen

Shown only after the Gateway. It is a read-only view of the **Back Office copy**, with the account number masked except the last 4:

- Beneficiary / account holder name
- Bank name and branch / institution code
- Account number / IBAN (masked)
- Account type

Admin actions:
- **"Confirm correct"**: asks for a passkey signature over the bank-details hash.
- **"Report incorrect"**: opens a Back Office change request (§5.6); the tenant stays VERIFIED.

### 5.4 What "confirm" writes (Back Office, one transaction)

- Conditional update claims the link (`CLAIMED → CONSUMED`). A lost race or a replay gets `410 GONE`.
- Passkey signature verified against the admin's Back Office credential, over the exact bank-details hash shown.
- `money_active = true`, `bank_details_confirmed = true`, `bank_details_confirmed_at`, `bank_details_confirmed_by` (`person_id`).
- Bank account `PENDING_CONFIRMATION → ACTIVE`.
- Audit record `ORG_BANK_DETAILS_CONFIRMED`, with actor and `correlationId`, and no secrets.
- Outbox event `Organization.BankDetailsConfirmed`. The portal's read model and banner update from it.

### 5.5 Re-issuing a link

- **Who:** the org admin, or platform ops on the org's behalf.
- **Limit:** 3 per 24 h per org.
- **Effect:** each re-issue kills the previous link **and** code.

### 5.6 Bank-details change process (#21 §5.5)

- Changes are made **only in the Back Office**, approved by **two different back-office staff** (`person_id`). Machine actors are never maker or checker.
- Bank change is a re-screening trigger, so screening re-runs before approval takes effect.
- On approval, the org returns to `money_active = false` until the admin **re-confirms through the Gateway**.
- For orgs that have confirmed, the in-organization `BANK_ACCOUNT_CREATE` path is blocked.
- "Report incorrect" (§5.3) files a change request on this same path.

### 5.7 Reminders and escalation

- Quiet period: 7 days (configurable).
- Reminders to the admin on day 7 and day 14, plus an alert to platform oversight.
- **Never deactivate automatically.**

### 5.8 Rollout

- Feature flag `org_activation_gate`.
- Orgs already ACTIVE at release: grandfathered with `bank_details_confirmed = true`.
- Orgs VERIFIED but unconfirmed at release: put through the flow.
- Funnel metrics and an alert for orgs stuck in VERIFIED.

---

## 6. User stories (one per onboarding type)

### US-1 — Organization admin activation (the bank-details gate)

**As an organization admin,** I want a Gateway link after my organization is KYC-approved, so that I can confirm the bank details the Back Office holds and make the account active for money movement.

- **AC-1.1** Given a gated tenant whose KYC was approved, when the verdict is recorded, then the tenant is `VERIFIED`, books are open, the Back Office has `money_active=false`, `bank_details_confirmed=false`, a `PENDING_CONFIRMATION` bank account, and exactly one live `CONFIRM_BANK_DETAILS` link.
- **AC-1.2** Given the link, when the email is sent, then exactly one email goes to the admin with the gateway link and no credentials, codes or bank details.
- **AC-1.3** Given the link, when it is opened (GET), nothing is consumed. When "Continue" is posted, the link is claimed by that browser. Any other browser gets `410 GONE`. After 72 h unclaimed it gets `410 GONE`.
- **AC-1.4** Given a claimed link, the gateway asks for an SMS code from the Back Office plus 2 random per-user questions (never the email). Wrong answers return one generic error with a failed-attempt audit record. After 5 total failures the link is locked.
- **AC-1.5** Given the Gateway is passed, when the admin registers a passkey and signs the confirmation over the displayed bank-details hash, then §5.4 happens in one transaction, and a second or concurrent confirmation gets `410 GONE`.
- **AC-1.6** Given the admin reports the details as incorrect, then a Back Office change request is opened (§5.6) and the tenant stays VERIFIED.
- **AC-1.7** Given any money command at the Back Office command API, when `money_active=false`, then it is rejected `403 ACCOUNT_NOT_ACTIVE`. Read-only endpoints stay open.
- **AC-1.8** Given a PSP or Manufacturer tenant, then it is ACTIVE from birth with `bank_details_confirmed=true`, and no link is issued.

### US-2 — UBO onboarding (issue #17 §1–2, decisions Q1–Q3, Q5–Q6)

- **AC-2.1** Given an onboarding submission with valid UBO phone (E.164) and email, when submitted, then a UBO record with those exact values exists in the Manufacturer Management schema (engagement plane).
- **AC-2.2** Given a completed registration, when provisioning runs, then exactly one UBO login exists with `TENANT_ADMIN`. The username is Legal Business Name + optional registration number, with a suffix on collision.
- **AC-2.3** Given a provisioned UBO, then **no password exists** until the UBO sets up sign-in through the Gateway. No plaintext or staff-known password exists at any time.
- **AC-2.4** Given provisioning, when the welcome job runs, then exactly one email is recorded with org details and an `ACTIVATE_USER` gateway link, and no attachment.
- **AC-2.5** Given the mail provider fails 3 times (growing, randomized delays), then the org row is committed, the failure is flagged on the org, ops are alerted, and an admin re-send is possible (which kills the old link).
- **AC-2.6** Given an activated UBO with a passkey, when they sign in to the Manufacturer Portal, then a session scoped to the org is returned. Failed sign-ins are audited and never reveal whether the username exists.
- **AC-2.7** Given a UBO requests a Maker or Checker, then the user is staged `PENDING` and approved by a **different person** (the org's checker, or a checker one level up if none is available). Once approved, the user activates through the Gateway and registers a passkey, and only then do the roles take effect.
- **AC-2.8** No one approves their own request. No one grants roles above their own. One person cannot hold both `TENANT_MAKER` and `TENANT_CHECKER`.
- **AC-2.9** Given a Maker or Checker of org A, when they request org B data, then `403`.
- **AC-2.10** Every user creation or role change writes audit (actor, target, role, time) and notifies all org admins.
- **AC-2.11** Managing users requires a fresh passkey check.

### US-3 — Customer onboarding (issue #17 §3, decision Q7)

- **AC-3.1** Given Customer Registration with ID Type, ID Number and a future ID Expiry Date, when submitted, then reading the customer returns those three values unchanged (ID number masked unless the reader holds `kyc.review`; every read audited).
- **AC-3.2** Given an ID Expiry Date in the past, when submitted, then the save is rejected with an error naming the expiry field.
- **AC-3.3** Existing rows are left alone (`NOT VALID` constraint) and are filled in at the next KYC refresh. New registrations require the fields.

### US-4 — Platform oversight of the activation gate

- **AC-4.1** The platform dashboard lists `VERIFIED` tenants with `bank_details_confirmed=false`, sorted by age since KYC approval. The list comes from the Back Office's published events.
- **AC-4.2** After the 7-day quiet period, reminders go out on days 7 and 14 and oversight is alerted. Each is audited. There is never automatic deactivation.

### US-5 — Bank-details change (#21 §5.5)

- **AC-5.1** Given a confirmed org, when an org user requests a bank-details change, then a Back Office change request is created. The in-org direct path returns `409`.
- **AC-5.2** Two different back-office staff must approve (`person_id`), and screening re-runs before approval takes effect.
- **AC-5.3** On approval, `money_active=false` until the admin re-confirms through the Gateway.

---

## 7. API surface

| Endpoint | Plane | Actor | Purpose |
|----------|-------|-------|---------|
| `GET /gateway` (page) | Engagement (BFF) | anyone with link | Shows only "Continue". The token stays in the URL after `#`. |
| `POST /v1/gateway/claim` | Engagement → Back Office (for `CONFIRM_BANK_DETAILS`) | browser | Claims the link for this browser and triggers the SMS code. |
| `POST /v1/gateway/challenge` | same | browser | Verifies SMS code + per-user answers. 5 tries total. One generic error. |
| `POST /v1/activation/passkey/register` | Back Office command API | admin (gateway session) | Registers the admin's passkey with the Back Office. |
| `GET /v1/activation/bank-details` | Back Office command API | admin (gateway session) | Masked Back Office copy + hash to sign. |
| `POST /v1/activation/confirm` | Back Office command API | admin (passkey signature) | §5.4 transaction. |
| `POST /v1/activation/report-incorrect` | Back Office command API | admin | Opens a §5.6 change request. |
| `POST /v1/tenants/{id}/activation-link/reissue` | Back Office command API | org admin / platform ops | 3 per 24 h. Kills the previous link and code. |
| `GET /v1/platform/tenants?unconfirmed=true` | Engagement read model | Platform Admin | Escalation list. |

Email delivery reuses the notification outbox with #17 Q6 retry semantics. The SMS code for `CONFIRM_BANK_DETAILS` uses the Back Office's own SMS sender.

---

## 8. UI screens

| Screen | Actor | Notes |
|--------|-------|-------|
| Gateway — "Continue" | Admin / any invited user | Shows nothing sensitive. Opening it uses nothing up. |
| Gateway — challenge | Same | SMS code + 2 per-user questions. Generic error. |
| Passkey registration | Same | Required. Password + authenticator-app fallback. |
| Bank-details confirmation | Org admin | Masked. "Confirm correct" (passkey signature) / "Report incorrect". |
| Portal banner | Org users | "Confirm bank details" + re-issue, from the read model. |
| Unconfirmed orgs | Platform Admin | US-4. |

---

## 9. Security & compliance (FAPI 2.0 + AGENTS.md + #21)

1. **OAuth tokens never enter the browser.** The browser holds only the BFF session cookie. The gateway link token is a one-time, purpose-bound value. Only its hash is stored, and it sits after the `#` so it is never logged.
2. **Gateway is the sole public origin.** CSRF protection applies on every POST.
3. **The Back Office is the decision-maker for money.** Money activation, the gate and bank changes are decided on Back Office data only (#21 §1). The portal's view is only something it asks for.
4. **Four-eyes at `person_id`** for bank changes (two back-office staff) and for user creation (#17 Q5). Machine actors are never maker or checker. Confirmation is personal.
5. **No secret leakage.** No passwords, codes, full account numbers or link tokens in logs, email, audit or URLs sent to servers.
6. **Transactional integrity.** Confirmation (state + link + audit + outbox) happens in one transaction.
7. **Tenant subtree isolation** on every read and write.
8. **Concurrency.** Link claim and consume are conditional updates. Optimistic locking (`@Version`). Deterministic lock order.
9. **Abuse controls.** Rate limits per link, per person and per IP. SMS only after a claim, at most 3 per link. Lockout after 5 tries.

---

## 10. Decisions (owner, 2026-12-09)

| Question | Decision | Why |
|---|---|---|
| **Q1** Who confirms | The org admin who owns onboarding (the UBO admin from #17), only after their own Gateway activation and passkey registration | Ties confirmation to the person accountable for the bank details |
| **Q2** Admin-only secret | Secure Link Gateway: SMS code sent **by the Back Office** + per-user questions; then a passkey signature over the bank-details hash | The code never passes through the portal side; confirmation is signed, not just clicked |
| **Q3** Link expiry | Email link **72 h**; claimed on "Continue", not on open; dead (410) once the Gateway is passed; 10-minute session after it. Password reset: **30 min**. | 10 minutes is too short for an onboarding email someone may read hours later. Email scanners open links automatically. |
| **Q4** Quiet period | 7 days (configurable); reminders on days 7 and 14 + oversight alert; never deactivate automatically | Keeps it visible without disrupting the org |
| **Q5** Re-screening | None at confirmation; re-screen on bank-details change | Confirming is a re-read, not a change |
| **Q6** Gated types | Distributor, Wholesaler, Retailer, Merchant, Dealer gated; PSP and Manufacturer ACTIVE from birth | As the issue states |
| **Q7** Existing orgs | Already ACTIVE: grandfathered with `bank_details_confirmed=true`. VERIFIED but unconfirmed at release: through the flow. | No disruption to live orgs |
| **Q8** Re-issue | Org admin or platform ops; 3 per 24 h per org; each kills the previous link and code | Only one live link at a time |
| **Q9** Customer ID backfill | As #17 Q7 | Ships without waiting for a data clean-up |
| **Q10** Change process | #21 §5.5: Back Office only, two different staff, re-screening, then re-confirmation through the Gateway; in-org `BANK_ACCOUNT_CREATE` blocked for confirmed orgs | Only the Back Office can change where money goes |
| Gated endpoints | Every money command at the Back Office command API; one fail-closed check; read-only open | One check at the only way in covers every path |
| PSP tenants and the new column | Column only in the Back Office copy of the tenant list; `true` at birth for PSP and Manufacturer | No special-case code in the gate |
| Activation = passkey registration | Yes | The flow already proves who the admin is (#21 §5.2) |
| When books open | At the verdict, as today | The gate already blocks money |

---

## 11. Acceptance summary (slice done when)

- [ ] KYC approval → gated tenant `VERIFIED`, books open, Back Office `money_active=false`, bank account `PENDING_CONFIRMATION`, one live `CONFIRM_BANK_DETAILS` link + email
- [ ] Gateway: opening uses nothing up; "Continue" claims the link for that browser; SMS code from the Back Office + 2 random per-user questions; 5 tries; generic error; 410 after pass or expiry
- [ ] Passkey registration + signed confirmation → §5.4 in one transaction; races and replays get 410
- [ ] Money commands reject `403 ACCOUNT_NOT_ACTIVE` while unconfirmed; read-only open
- [ ] PSP and Manufacturer ACTIVE from birth, `bank_details_confirmed=true`, no link
- [ ] Bank changes only through Back Office two-staff approval + re-screening + re-confirmation; in-org path blocked for confirmed orgs
- [ ] Re-issue 3 per 24 h, kills the previous link and code
- [ ] Reminders on days 7 and 14 + oversight alert; never deactivated automatically
- [ ] Feature flag + grandfathering backfill
- [ ] US-1..US-5 ACs covered by tests that fail before the change and pass after it

---

## 12. Publishing for review

1. This PRD lives on branch `feat/org-activation-bank-details-confirmation-prd` (PR #18).
2. Implementation lands as tracked by issues #17 and #19.
