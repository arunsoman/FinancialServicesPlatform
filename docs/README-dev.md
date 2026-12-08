# FSP Phase-0 — Local Development & Build Guide

> **Full bootJar runbook (rebuild → deploy → start → verify, Linux + Windows):** [runbook-fsp-local.md](runbook-fsp-local.md)
> — includes per-target internal-credential envs, JDK-25 pin, profiles, start order, stop-all, health checklist, and the known-incident table (JDK mismatch, gateway catalog fail-closed, stale-checkout vs DB version skew).

## Architecture Ports & Topology

| Service | Technology | Port | Command |
|---|---|---|---|
| PostgreSQL 17 | Docker container (`fsp-postgres`) | `5432` | `make infra-up` |
| TigerBeetle 0.17.9 | Host binary (`infrastructure/bin/tigerbeetle`) | `3000` | `make tb-start` |
| Core | Spring Boot (Java 25, RBAC + Ledger) | `8081` | `make backend-core` (Flyway V1–V47) |
| IdP | Native FSP IdP, Spring Boot (Java 25) | `8082` | `make backend-idp` (after Core migrations) |
| Manufacturer Management | Spring Boot (Java 25, dedicated database/schema) | `8088` | `make backend-manufacturer-management` |
| API Gateway | Spring Cloud Gateway (sole public origin) | `8090` | `make backend-gateway` |
| BFF | Spring Boot (Java 25, Session + CSRF) | `8080` | `make backend-bff` |
| Plugin KYC | Spring Boot (Java 25, own DB `fsp_plugin_kyc`) | `8083` | `make backend-plugin-kyc` |
| Frontend SPA | React 18 + Vite (Bun) | `5173` | `make frontend-dev` |

---

## Local Run Commands

```bash
make infra-up            # start PostgreSQL in Docker
make tb-start            # start TigerBeetle host binary (port 3000)
make backend-core        # core   :8081 (migrates back_office/common_operations; optional client-demo seed)
make backend-idp         # idp    :8082 (start after Core migrations; keys via make pki)
make backend-manufacturer-management # private :8088 service with its own DB/Flyway history
make backend-gateway     # gateway:8090 (catalog routes + JWT edge; start after core+idp)
make backend-bff         # bff    :8080 (session; login = BFF -> gateway -> IdP)
make backend-plugin-kyc  # plugin-kyc :8083 (KYC plugin)
make frontend-dev        # spa    :5173 (bun)
make stack-up            # OR: all services in docker (compose stack profile)
make tb-reset            # wipe TigerBeetle ledger data
```

---

## Smoke Verification Chain

1. `GET :8080/bff/csrf` — get CSRF token
2. `GET :8080/bff/auth/login` — starts PAR and redirects to the hosted IdP sign-in; enter credentials only there
3. `GET :8080/api/**` — BFF proxies to Gateway (`:8090`) with re-issued identity
4. Browser traffic stays on the BFF session; server-side Gateway clients use FAPI DPoP-bound authorization. Unknown routes return `404 ROUTE_NOT_IN_CATALOG`.

### Credentials

- **Dev Login (System Seed):** `platform-admin` / `fsp-admin` (or `$FSP_BOOTSTRAP_PASSWORD`)
- **Demo Login (`client-demo` profile only):** `psp-admin`, `psp-ops`, `merchant-admin`, `merchant-checker` / `demo1234`
- **Building a widget or changing a menu?** Follow [widget-workflow.md](widget-workflow.md): idea → UI on test data → approval → backend → builder → preview → menus as code → deploy, plus fixes for menu problems.
- **Schema split rollback:** stop writers, run V47/V46/V45 rollback scripts, then V44; the final script verifies each table against its captured row count and aborts if it changed.
- **Portal shows "No menu configured" or "Couldn’t load the menus"?** Restart core so it applies the menu seed, check the stack is up, and see [widget-workflow.md](widget-workflow.md#fixing-menu-problems).

---

## Toolchain & Build

- **Java 25:** Temurin JDK 25 via `.sdkmanrc` (`sdk env`).
- **Gradle 9.9.1:** Wrapper `./gradlew`.
- **Bun:** Frontend uses `bun` (`bun install`, `bun run lint`, `bun run typecheck`, `bun run build`).

```bash
# Backend build & test
cd backend
./gradlew check
./gradlew build

# Frontend build & check
cd frontend
bun run lint
bun run typecheck
bun run build
```
