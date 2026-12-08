# Architecture Chapter 10 — Data Model & Storage

**Parent Document:** [docs/architecture.md](../architecture.md)

---

## 1. ER Overview (Core DB, Flyway V1–V47)

```mermaid
erDiagram
    TENANT ||--o{ PERSON : has
    PERSON ||--o{ USER_ROLE : holds
    USER_ROLE }o--|| ROLE : is
    ROLE ||--o{ ROLE_PERMISSION : grants
    ROLE_PERMISSION }o--|| PERMISSION : references
    TENANT ||--o{ BOOK : owns
    BOOK ||--o{ GL_ACCOUNT : contains
    BOOK ||--o{ JOURNAL_ENTRY : receives
    JOURNAL_ENTRY ||--o{ JOURNAL_LINE : contains
    JOURNAL_ENTRY ||--o{ APPROVAL : "may open"
    PERSON ||--o{ IDEMPOTENCY_RECORD : scopes
    TENANT ||--o{ ACCOUNTING_PERIOD : partitions
    PERSON ||--o{ ACT_AS_SESSION : "sudo sessions"
    TENANT ||--o{ IDP_CONFIG : "IdP policy"
    TENANT ||--o{ OUTBOX : emits
    TENANT ||--o{ AUDIT : evidence
    OAUTH_CLIENT ||--o{ CLIENT_GRANT : "machine plane"
```

---

## 2. Migration Ledger

```mermaid
timeline
    title Core DB migrations (next free number: V48 — psp/emi/recon and Manufacturer Management use separate Flyway histories)
    V1 : core schema — tenants, persons, RBAC, books, JE, approvals
    V2 : idempotency_records
    V3 : idp_configs / idp_identities
    V4–V7 : plugin platform identity + registry, outbox, audit hardening
    V8 : widget harness + signed portal delivery (removed in V42)
    V9–V12 : portal widgets/layouts + plugin registry
    V13 : core KYC retired (KYC is an isolated plugin)
    V14 : act_as_sessions
    V16 : person checker flag
    V19 : role.view + PSP sub-type back-fill + anchor-role template back-fill + provisioned-checker flag
    V21 : bank accounts
    V23/V29 : notifications, push, auth dispatch (isolated fsp_notifications schema, chapter 12)
    V30/V36 : IdP reset, MFA, and activation state
    V32/V34/V39/V41/V43 : SKU orders, org units, invoices, IdP refresh tokens
    V44 : move core tables to back_office/common_operations with per-table row-count snapshot
    V45 : durable Manufacturer Management UBO provisioning outbox
    V46 : append-only user-management role audit
    V47 : tenant-scoped least-privilege TENANT_MAKER role template
```

The authoritative, always-current list is the **generated ledger**
(`docs/generated/migrations.md`, refreshed by `node docs/gen/refresh.cjs` and enforced by
`make docs-check`) — this timeline is narrative context only.

Rules:
- Applied migrations are **immutable** — never edit an existing migration; write a new one.
- Demo data exists **only** under `db/seed/demo` gated by the `client-demo` profile (never staging/production).
- System seed (`db/seed/system`) runs in every environment.
- Plugin DBs (e.g. `fsp_plugin_kyc`) have their **own separate Flyway history** — plugins never alter core tables.

## 3. Schema ownership and rollback

| Database/schema | Ownership |
|---|---|
| Core `back_office` | tenants/persons, RBAC, approvals, audit/outbox, IdP state, plugin/user configuration, idempotency, BFF sessions, UBO provisioning outbox, and user-management audit |
| Core `common_operations` | books/ledger, bank accounts, invoices, portal widgets/layouts, and other portal/business tables |
| Core `fsp_notifications` | notifications, push subscriptions, channel preferences, and auth dispatches; remains isolated by the existing Chapter 12 boundary |
| `manufacturer_management` database | Manufacturer UBO records; dedicated service process and independent Flyway history |
| `fsp_plugin_kyc` database | KYC cases, UBO source contacts, and KYC-specific migrations |

`V44` records source row counts in `back_office.schema_split_table_counts` and moves tables with `ALTER TABLE ... SET SCHEMA`; it does not copy or transform row data. To roll back, stop writers, run rollback scripts V47, V46, V45, then V44. The V44 rollback checks each table against its captured count and aborts rather than silently discarding rows if data changed after the snapshot. V47 rollback aborts if users still hold `TENANT_MAKER` assignments.
