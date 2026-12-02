# FSP PRD — Organization Account Activation Gated on Admin Bank-Details Confirmation

**Status:** Draft — for review  
**Proposed branch:** `feat/org-activation-bank-details-confirmation`  
**Related:** Issue #17 "Organization Onboarding & Portal Enhancements" (arunsoman/FinancialServicesPlatform), Phase-0 PRD (`plans/phase-0-prd.md` §3.10 KYC/Onboarding), AGENTS.md §1 & §2  
**Author:** platform engineering (agent-assisted)

---

## 1. Goal

Make an organization's account **active only after the organization's admin logs in and confirms that the bank details entered in the system are correct**. The confirmation is triggered by a **one-time email link**: clicking it asks for a secret only that admin knows, and the link **expires the moment it is clicked** (single use). Once bank details are confirmed, changing them later must go through a defined change process (process details to be specified in a later slice; this PRD stubs the interface).

This requirement is layered on top of issue #17's KYC-driven organization onboarding (UBO accounts, Maker/Checker, customer ID fields, schema split) and its proposed user stories US-1..US-6. It does **not** replace those stories; it adds an activation gate after KYC approval and before the account can trade or post money.

---

## 2. Background

Issue #17 (opened 2026-11-27, updated 2026-11-29) covers organization onboarding & portal enhancements. Its comment thread contains seven review questions from the platform owner, each with recommended answers:

| # | Question | Recommended answer |
|---|----------|-------------------|
| Q1 | PDF password channel for the UBO welcome email | **C** — drop the credential PDF; email a one-time activation link and let the UBO set their own password (no reusable credential in a mailbox; reuses existing provisioning) |
| Q2 | UBO username form | **B** — generate from Legal Business Name + Registration Number |
| Q3 | UBO permission set | **A** — full organization administrator (user.manage + role.assign + portal reads) |
| Q4 | Table inventory split | **A** — enumerate tables explicitly, forbid cross-schema FKs |
| Q5 | Maker/Checker activation | **A** — created active, forced first-login password set via activation link |
| Q6 | Welcome email retry | **B** — retry with backoff, flag after three failed attempts |
| Q7 | ID fields on existing customers | **A** — mandatory on new registrations, nullable for existing rows |

This PRD adopts Q1 (activation link instead of credentials in email) and Q5 (activation link forces a first-action step) as the delivery mechanism for the new bank-details confirmation gate.

Phase-0 (plans/phase-0-prd.md §3.10.6) already activates a tenant on KYC approval: `KYC APPROVED → tenant ACTIVE, books ACTIVE, activation link sent to Applicant Admin email`. This PRD inserts a **bank-confirmation gate between KYC approval and full account activity**: KYC approval makes the tenant `VERIFIED` (not yet tradable), the admin confirms bank details via the one-time link, then the account becomes `ACTIVE`.

---

## 3. Scope

### In scope

1. **Activation gate:** a tenant that passes KYC is not `ACTIVE` for money movement until its admin confirms the settlement bank details.
2. **One-time activation link:** emailed to the organization admin's registered email after KYC approval; single use; expires the moment it is clicked (and after a short TTL if never clicked).
3. **Admin-only challenge:** clicking the link asks for a secret only that admin knows (channel TBD — see clarification Q2).
4. **Bank-details confirmation:** the admin re-reads the bank details captured in KYC Tab 5 (beneficiary name, bank, branch, account number, account type) and explicitly confirms "correct" or "incorrect".
5. **Correct → ACTIVE:** account becomes active; audit record written; confirmation timestamp + confirming person stored on the tenant.
6. **Incorrect / not confirmed:** account stays non-active; admin can request a new link (rate-limited); escalation to PSP/platform ops after a configurable quiet period.
7. **Bank-details change process stub:** interface for a later-defined process to change confirmed bank details (four-eyes, re-screening, re-confirmation). No change-process implementation in this slice.
8. **User stories** for each onboarding type: organization admin, UBO, Maker/Checker, customer (see §6).
9. **API surface, UI screens, security/FAPI 2.0 binding, acceptance criteria.**

### Out of scope

- The actual bank-details change process workflow (approver set, re-screening rules, fees) — deferred to a later slice; only the entry-point interface is stubbed here.
- Real email/SMS provider integration; notification is simulated/logged per Phase-0 convention (issue #17 Q6 retry semantics reused).
- Document upload/OCR, PEP/adverse-media providers, real bank connectivity.
- Changing bank details for organizations created before this PRD lands (backfill is optional; see clarification Q9).

---

## 4. Actors

| Actor | Role in this PRD |
|-------|------------------|
| **Platform Admin** | Root operator; sees all organizations with activation status; escalation receiver for stale unconfirmed orgs. |
| **PSP Admin / TPTS Ops** | Approves KYC; receives the activation ticket request on behalf of the child org; checker for bank-detail change requests (future slice). |
| **Organization Admin (Applicant Admin / Tenant Admin)** | The person who filed/owns the onboarding. Receives the one-time link, answers the admin-only secret, confirms bank details, makes the account active. |
| **Maker** | Submits a bank-details change request (future slice). |
| **Checker** | Approves/rejects a bank-details change request (future slice; maker ≠ checker at `person_id`). |
| **Customer** | End customer whose ID details are captured (issue #17 §3); not part of the activation gate. |

---

## 5. Requirement details

### 5.1 Activation lifecycle

```
KYC PENDING_REVIEW
   │ (approve)
   ▼
TENANT VERIFIED  (books exist, suspended; NOT ACTIVE for money movement)
   │  system generates single-use activation ticket + emails one-time link to org admin
   ▼
Admin clicks link (expires on click) → answers admin-only secret
   │
   ├─ secret correct + bank details confirmed  →  TENANT ACTIVE, bankDetailsConfirmed = true
   │                                              audit + confirmation metadata written
   │
   └─ secret wrong / details rejected / link expired
         → stay VERIFIED; new link can be requested (rate-limited)
```

Money-movement boundaries (JE posting, payouts, any ledger write) require `status = ACTIVE` AND `bankDetailsConfirmed = true`. Read-only portal access is allowed while `VERIFIED` so the admin can sign in and confirm.

### 5.2 One-time link (issue #17 Q1 / Q5 pattern)

- Generated **server-side only** after KYC approval; never sent as a bearer token to the browser.
- Delivered by email to the org admin's registered address (the same address from KYC Tab 4 / UBO email).
- **Single use:** consumed on first click; any subsequent click returns `410 GONE` / "link expired".
- **TTL:** short (recommend 10 minutes, aligned with the existing Phase-0 first-login ticket in F-8); unclicked tickets expire and must be re-requested.
- The link page asks for **something only that admin knows** (clarification Q2) before showing the bank-details confirmation screen.

### 5.3 Bank-details confirmation screen

Read-only rendering of the captured Tab 5 bank details (account number masked except last 4 on the wire, per Phase-0 F-10):

- Beneficiary / account holder name
- Bank name & branch / institution code
- Account number / IBAN (masked)
- Account type (Checking / Current vs Savings)

Admin actions: **"Confirm correct"** or **"Report incorrect"**. "Report incorrect" raises a bank-details change request (stub, §5.6) and keeps the account non-active.

### 5.4 What "confirm" writes

One transaction writes:

- `tenant.bankDetailsConfirmed = true`
- `tenant.bankDetailsConfirmedAt`
- `tenant.bankDetailsConfirmedBy` (person_id of the confirming admin)
- `tenant.status = ACTIVE`
- activation ticket consumed / expired
- `AuditRecord` with actor, checker (none), `actionType=ORG_BANK_DETAILS_CONFIRMED`, resource=tenant, `correlationId`
- Outbox event `Organization.BankDetailsConfirmed` (transactional outbox, AGENTS.md §2.5)

### 5.5 Re-requesting a link

Rate-limited (recommend max 3 requests per 24h per tenant, mirroring issue #17 Q6's `emailAttempts < 3` ceiling). Each re-request invalidates any unexpired previous ticket.

### 5.6 Bank-details change process (STUB — defined later)

Interface only, no workflow implementation:

- `POST /v1/tenants/{tenantId}/bank-details/change-request` — maker submits proposed new bank details.
- Four-eyes approval at `person_id` (maker ≠ checker); checker = Tenant Checker or PSP Admin / TPTS Ops.
- On grant: re-run sanctions screening (bank-account change is a re-screening trigger per Phase-0 §3.10.4), then **re-gating**: account returns to `VERIFIED` until the admin re-confirms via a new one-time link.
- This slice records only the endpoint contract and that the process is TBD; the payload shape, approver set, and SLA are deferred.

---

## 6. User stories (one per onboarding type)

Each story follows the issue #17 story format: `US-n` + `AC-n.n` given/when/then.

### US-1 — Organization admin activation (NEW — the bank-details gate)

**As an organization admin,** I want a one-time activation link by email after my organization is KYC-approved, so that I can confirm the bank details in the system and make the account active.

- **AC-1.1** Given a tenant whose KYC was approved, when provisioning completes, then the tenant is `VERIFIED` with `bankDetailsConfirmed = false` and exactly one single-use activation ticket exists.
- **AC-1.2** Given the activation ticket, when the welcome email is sent, then exactly one email to the organization admin's registered address is recorded with a one-time link and no credentials or bank details in the body.
- **AC-1.3** Given an unexpired single-use link, when the admin clicks it, then the link is consumed and any further click returns `410 GONE`; the link also expires after the configured TTL if never clicked.
- **AC-1.4** Given the opened link page, when the admin is challenged, then the system asks for a secret only that admin knows (see clarification Q2) and rejects wrong answers with `403` plus a failed-attempt audit record.
- **AC-1.5** Given the admin answers the secret correctly, when they confirm the displayed bank details, then the tenant becomes `ACTIVE`, `bankDetailsConfirmed = true`, with `confirmedAt` and `confirmedBy` set, and an audit + outbox record exists.
- **AC-1.6** Given the admin reports the bank details as incorrect, when they submit, then a bank-details change request is opened (stub interface) and the tenant stays `VERIFIED` / non-active.
- **AC-1.7** Given money-movement endpoints, when called while `bankDetailsConfirmed = false`, then they are rejected `403 ACCOUNT_NOT_ACTIVE` regardless of KYC status.

### US-2 — UBO onboarding (issue #17 §1–2, adopted answers Q1–Q3, Q5–Q6)

**As an onboarding administrator,** I want UBO contact fields and auto-provisioned credentials, so a UBO exists in the Manufacturer Management schema at registration.

- **AC-2.1** Given an organization onboarding submission with valid UBO phone and email, when submitted, then a UBO record with those exact values exists in the Manufacturer Management schema.
- **AC-2.2** Given a completed organization registration, when provisioning runs, then exactly one UBO login exists with the configured role set (full org admin).
- **AC-2.3** Given a generated UBO password, when read from storage, then it is a BCrypt hash; no plaintext password column is populated.

**As a newly registered UBO,** I want one welcome email with a one-time activation link, so I can sign in without credentials traveling in the mailbox.

- **AC-2.4** Given successful UBO provisioning, when the welcome job runs, then exactly one email to the UBO address is recorded with a one-time activation link (option C from issue #17 Q1).
- **AC-2.5** Given the mail provider fails on every attempt, when the third attempt fails, then the organization row is committed and a failed-delivery record with a terminal retry state exists (option B from issue #17 Q6).
- **AC-2.6** Given a UBO with generated credentials, when valid credentials are submitted at the Manufacturer Portal login, then an authenticated session scoped to that organization is returned; wrong passwords are rejected with a failed-login audit record.

**As a UBO,** I want to create Maker and Checker users, so my organization's work is performed by the right people with scoped access.

- **AC-2.7** Given a logged-in UBO, when a Maker is created with valid details, then the Maker exists with the Maker role bound to that organization.
- **AC-2.8** Given a logged-in UBO, when a Checker is created with valid details, then the Checker exists with the Checker role bound to that organization.
- **AC-2.9** Given a Maker or Checker of org A, when they request org B data, then the request is denied `403` and only org A data is returned.
- **AC-2.10** Given any successful user creation, when the transaction commits, then an audit record exists with actor, target user, role, and timestamp.
- **AC-2.11** Given a brand-new organization has one user, then Maker and Checker users are created active with a forced first-login password set via an activation link (option A from issue #17 Q5 — avoids a first-Maker deadlock).

### US-3 — Customer onboarding (issue #17 §3, adopted answer Q7)

**As a registration operator,** I want customer ID details captured and saved, so each customer record carries verifiable identification.

- **AC-3.1** Given Customer Registration with ID Type, ID Number, and a future ID Expiry Date, when submitted, then reading the customer returns those three values unchanged.
- **AC-3.2** Given Customer Registration with an ID Expiry Date in the past, when submitted, then the save is rejected with an error naming the expiry field.
- **AC-3.3** Given existing customers, when the migration runs, then the three ID fields are nullable for existing rows (optional backfill) and mandatory for new registrations (option A from issue #17 Q7).

### US-4 — Platform/PSP ops oversight of the activation gate

**As a Platform Admin,** I want to see which organizations are KYC-approved but not yet bank-confirmed, so I can escalate stale accounts.

- **AC-4.1** Given the platform dashboard, when queried, then it lists tenants with `verificationStatus = VERIFIED` and `bankDetailsConfirmed = false`, sorted by age since KYC approval.
- **AC-4.2** Given an unconfirmed tenant older than the quiet period (configurable, recommend 7 days), when the escalation job runs, then a notification is raised to PSP/Admin ops and recorded in audit.

### US-5 — Bank-details change request (STUB interface for the deferred process)

**As a Tenant Admin (maker),** I want to request a change to confirmed bank details through a defined process, so corrections are controlled and re-verified.

- **AC-5.1** Given an active tenant, when a maker submits a bank-details change request, then the request is staged `PENDING_CHECKER` with a `USER_CREATE`-style four-eyes approval (maker ≠ checker at `person_id`).
- **AC-5.2** Given a pending change request, when a checker approves it, then sanctions screening is re-run (bank change is a re-screening trigger) and, on pass, the tenant returns to `VERIFIED` pending admin re-confirmation via a new one-time link.
- **AC-5.3** Given the change process details are TBD, then this slice exposes only the entry-point endpoint contract; no change-process workflow, approver set, or SLA is implemented here.

---

## 7. API surface

| Endpoint | Actor | Purpose |
|----------|-------|---------|
| `POST /v1/tenants/{tenantId}/activation-ticket` | system (after KYC approval) | generates the single-use ticket and queues the activation email |
| `GET /v1/activation/tickets/{ticketId}` | public (link page) | validates ticket: single-use, TTL, not consumed |
| `POST /v1/activation/tickets/{ticketId}/challenge` | public (link page) | verifies the admin-only secret; single-use consumption |
| `POST /v1/tenants/{tenantId}/bank-confirmation` | org admin (authenticated) | confirms/rejects displayed bank details; `ACTIVE` transition |
| `POST /v1/tenants/{tenantId}/bank-details/change-request` | tenant maker (stub) | stages a bank-details change for four-eyes approval (deferred process) |
| `GET /v1/tenants/{tenantId}` | scoped | returns `status`, `verificationStatus`, `bankDetailsConfirmed`, `bankDetailsConfirmedAt/By` |
| `GET /v1/platform/tenants?unconfirmed=true` | Platform Admin | lists KYC-approved but bank-unconfirmed tenants (escalation view) |

Email delivery is through the existing notification/outbox module with issue #17 Q6 retry semantics (backoff, flag after 3 failed attempts). No credentials, full account numbers, or secrets travel in email.

---

## 8. UI screens

| Screen | Actor | Notes |
|--------|-------|-------|
| Activation link page (single-use, expires on click) | Org admin | Public route, no session cookie required; asks for admin-only secret |
| Bank-details confirmation screen | Org admin | Masked account number; Confirm correct / Report incorrect |
| Platform dashboard — unconfirmed organizations | Platform Admin | Escalation list (US-4) |
| Bank-details change-request form (stub) | Tenant Admin maker | Deferred process; entry point only |

Existing screens from issue #17 (UBO welcome flow, UBO login, Maker/Checker creation, KYC review panel, applicant status page) are unchanged except the activation email now carries a one-time link instead of a credential PDF.

---

## 9. Security & compliance (FAPI 2.0 + AGENTS.md invariants)

1. **Tokens never enter the browser:** the activation link is a single-use server-side ticket, not a bearer token; the browser holds only the BFF session cookie after login.
2. **Gateway is the sole public origin:** all external requests enter via `:8090`; the link page is served through the BFF/gateway lane with CSRF double-submit where a session exists.
3. **Core is the sole PDP:** `ACTIVE` transition and money-movement preconditions are re-evaluated against database truth in core, not trusted from claims.
4. **Four-eyes at `person_id`:** maker ≠ checker for bank-details change requests; machine actors can never be maker or checker; org admin confirmation is a personal action, not delegatable.
5. **No secret leakage:** no plaintext passwords, full account numbers, or activation secrets in logs, email, or audit; account numbers masked to last 4 on the wire.
6. **Transactional integrity:** confirmation (tenant mutation + audit + outbox) in one transaction; ticket consumption atomic.
7. **Tenant subtree isolation:** all reads/writes scoped by `hierarchy_path`.
8. **Concurrency:** ticket consumption uses an atomic status-precondition transition (`UNUSED → CONSUMED`); optimistic locking (`@Version`) on the tenant; deterministic lock ordering if multiple rows are touched.

---

## 10. Open clarification questions (with recommendations)

The platform owner should answer these before implementation. Each includes my recommendation.

**Q1 — "the th admin": which admin gates activation?**  
The requirement says "after the th admin of every organization login". I read "th" as a typo for "the" — i.e., **the organization admin** (the Applicant Admin / first admin created at onboarding).  
*Recommendation:* confirm it is **the organization admin who owns the onboarding** (APPLICANT_ADMIN → Tenant Admin), not a literal "3rd admin". A literal third admin would deadlock single-admin organizations (the Phase-0 cast has exactly one admin born at onboarding; forcing a 3rd confirmation would make activation impossible for most orgs).

**Q2 — What is the "something only the admin knows" asked after clicking the link?**  
*Recommendation:* a **one-time confirmation code delivered out-of-band by SMS** to the admin phone captured at onboarding (two independent channels: email for the link, SMS for the code — mirrors issue #17 Q1 option B reasoning). Fallback option: derive from a value only the admin knows, e.g., last four digits of the registered bank account (guessable/offline-brute-forceable, less preferred). Do **not** ask for a platform-wide secret shared by all admins.

**Q3 — Link expiry semantics: "expires the moment it's clicked"?**  
*Recommendation:* confirm **single-use consumption on first click** (410 GONE after), plus a short TTL (recommend 10 minutes, matching the existing Phase-0 first-login ticket in F-8) for unclicked tickets. Unclicked + expired → new link must be requested.

**Q4 — How long can an org stay `VERIFIED` / unconfirmed before escalation?**  
*Recommendation:* configurable quiet period, default **7 days**; then raise a platform/PSP ops notification and audit record. Account remains non-active indefinitely until confirmed (no auto-activation).

**Q5 — Does confirming bank details re-trigger sanctions screening?**  
*Recommendation:* confirmation itself is a re-read, not a change — no new screening at confirmation. Screening re-runs only on the deferred **change process** (bank change is a documented re-screening trigger in Phase-0 §3.10.4).

**Q6 — Are all org sub-types gated (Manufacturer, Distributor, Dealer, Wholesaler, Merchant, PSP)?**  
*Recommendation:* **yes, every onboarded tenant**; PSPs are vouched ACTIVE at birth today (onboarding-script-steps.md Scene 2.4) — decide whether PSPs are exempt or also require confirmation.

**Q7 — Does the activation gate apply retroactively to already-active organizations?**  
*Recommendation:* **no** — orgs already `ACTIVE` keep their status; the gate applies to tenants KYC-approved after this slice deploys (optional backfill is a later decision).

**Q8 — Who can request a new activation link, and how often?**  
*Recommendation:* the org admin (and PSP Admin/TPTS Ops on the org's behalf); rate-limit **3 requests per 24h per tenant** (issue #17 Q6 ceiling).

**Q9 — Should existing customer ID fields be backfilled (issue #17 Q7)?**  
Adopted answer in this PRD: **option A** — mandatory for new registrations, nullable for existing rows with optional backfill. Confirm.

**Q10 — What does the deferred bank-details change process need before it can be built?**  
*Recommendation:* define approver set (Tenant Checker or PSP Admin/TPTS Ops), re-screening rules, SLA, fees, and whether re-confirmation via a new one-time link is mandatory before returning to `ACTIVE`.

---

## 11. Acceptance summary (slice done when)

- [ ] KYC approval → tenant `VERIFIED` (not `ACTIVE`), single-use activation ticket + email to org admin
- [ ] Link is single-use, expires on click, TTL-bounded; no credentials/bank details in email
- [ ] Link page asks admin-only secret; wrong answers → `403` + failed-attempt audit
- [ ] Correct secret + bank-details confirmation → `ACTIVE`, `bankDetailsConfirmed = true`, audit + outbox in one transaction
- [ ] Money-movement endpoints reject `403 ACCOUNT_NOT_ACTIVE` while unconfirmed
- [ ] Change-request stub endpoint exists (deferred process, no workflow)
- [ ] Platform dashboard lists unconfirmed tenants; escalation job notifies after quiet period
- [ ] User stories US-1..US-5 with all ACs covered by tests (unit + e2e gap probes)
- [ ] PR opened on GitHub for review (see §12)

---

## 12. Publishing for review

1. Commit this PRD to branch `feat/org-activation-bank-details-confirmation`.
2. Open a GitHub PR targeting `staging` with title:  
   `[PRD] Organization account activation gated on admin bank-details confirmation`
3. Reviewers: `@arunsoman` (CODEOWNERS), plus platform engineering.
4. After review and approval, implementation lands as backend tickets (core tenant state + activation ticket service + endpoints), notification/email job, and frontend activation-link screen.
