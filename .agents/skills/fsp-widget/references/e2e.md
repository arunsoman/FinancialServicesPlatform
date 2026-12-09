# End-to-end Playwright for a widget

One spec per widget: `frontend/tests/e2e/widgets/<id>.spec.ts`, scaffolded from a template and
built on `frontend/tests/e2e/widget-support.ts`. It has two lanes, which the CLI selects.

| Lane | Needs | Proves | When |
|---|---|---|---|
| **workbench** | Vite (`bun run dev` or `bun run workbench`) | fixtures: every scenario × every tier renders the expected frame state, no horizontal overflow / nothing outside the grid cell (the page's `window.__wb.measure`), gating (no cells → forbidden, no `data-action` reachable), each action visible with its cell, the main journeys | stage 1 (gate) and stage 2 |
| **portal** | full stack (idp, gateway, bff, core, core-backoffice, plugins) + Vite | a real BFF sign-in through the hosted IdP of the portal's plane (org portals: customer IdP; admin console: workforce IdP with a Playwright virtual passkey once #21 Phase 4a lands) (session cookie only — FAPI 2.0), the real screen from the stage file's `screen` block, the widget registered | stage 1 with NEW ops stubbed from fixtures; stage 2 `--live` with nothing stubbed (gate) |

```bash
cd frontend
bun run widgets:e2e <id> --scaffold                # once
bun run widgets:e2e <id> --lane workbench          # stage 1 gate
bun run widgets:e2e <id> --lane portal             # stage 1, stack up: NEW ops answered from data.ts fixtures via page.route
bun run widgets:e2e <id> --lane all --live         # stage 2 gate: FSP_WIDGET_LIVE=1, no stubs
```

Results (with the widget's file hash) go into the stage file; a later edit makes them stale.
On failure the CLI prints the tail and the log path; screenshots and traces are in
`frontend/test-results/`.

## Writing the journeys (what the scaffold leaves to you)

The scaffold gives scenario sweep, gating and per-action visibility. Replace the two
`INTERACTIONS` placeholders with the widget's real use, the same steps in both lanes:

- open/select (row click, drawer opens, detail renders the fixture values),
- search / filter / page / sort when the widget has them (assert the params reach the request:
  `page.waitForRequest(r => r.url().includes('q=…'))` in the portal lane),
- each write: fill → validation messages on blur and submit → confirm (InlineConfirm) → busy
  state → success notice → the list reloads; and one refusal (409/422) showing the server text,
- four-eyes: as maker the approve control says another person must decide; as checker it
  applies (portal lane signs in a second user via `portalSession` with
  `FSP_WIDGET_E2E_USER`/`_PASS`, or extend the helper with a second `signIn`).

Locate by role and label (`getByRole('button', { name: … })`) or `data-action`; never by CSS
class or text that the design system may change. Scope to a tier frame in the workbench:
`page.locator('[data-tier="md"]')`.

Conditional actions: set `scenarios` on the action in the spec's `ACTIONS` list and give
`data.ts` a resolver fixture that produces that state (see stage1-ui.md "Fixtures").

## Environment knobs

| Variable | Default | Meaning |
|---|---|---|
| `FSP_SPA_URL` | `http://localhost:5173` | Vite origin (portals + workbench + `/bff` + `/api` proxy) |
| `FSP_WIDGET_LANES` | set by the CLI | `workbench`, `portal` or both |
| `FSP_WIDGET_LIVE` | set by `--live` | `1` = never stub |
| `FSP_WIDGET_E2E_USER` / `FSP_WIDGET_E2E_PASS` | stage file `screen.user` / `fsp-admin` | portal-lane identity |
| `FSP_WIDGET_REGISTER_USER` / `_PASS` | `platform-admin` / `fsp-admin` | identity for `widgets:register-bff` (needs `ui.widget.register`) |
| `FSP_ADMIN_URL` | `http://localhost:5174` | staff console origin (`bun run dev:admin`) — platform staff always sign in here |
| `FSP_STAFF_PASSWORD` | `Fsp-staff-2026!` | the password the e2e helper sets when it enrols a staff member |
| `FSP_INTERNAL_CREDENTIAL_IDP_WF` | `dev-internal-credential-idp-wf` | issues the one-time enrolment link (operations' step) |

### Staff sign-in (#21 Phase 4a)

Platform staff (`platform-admin`, `admin-checker`) sign in **only** at the staff desk: admin origin `:5174` → staff BFF `:8180` → staff gateway `:8190` → `idp-workforce` `:8092`, with password **and passkey**. `signIn()` in `tests/e2e/support.ts` routes them there by itself; a Chrome virtual authenticator (CDP `WebAuthn.*`) plays the security key. The first sign-in of a run enrols the passkey through a one-time link; later ones reuse it (re-enrolling revokes the person's other sessions). The org portals (`:5173`) refuse staff. So for an `/admin` screen or `widgets:register-bff`, the staff path must be up: `idp-workforce`, `gateway --spring.profiles.active=demo,staff`, `bff --spring.profiles.active=staff`, `bun run dev:admin`.

## Plane checks in the portal lane (#21)

- An **org-portal** widget's live run must show that none of its calls reach `/api/backoffice/**` or the Back Office money routes; assert the request URLs in the spec.
- A widget that reads money on an org portal asserts the "Updated n s ago" stamp, and with a stalled copy (fixture scenario `stale`), the syncing banner.
- An **admin-console** widget that reads both planes asserts both answer, and that a Back Office id is 404 on the Engagement route (see `approvals.queue.spec.ts`).
