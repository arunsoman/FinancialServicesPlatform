/**
 * audit.trail — end-to-end spec (fsp-widget skill). Scaffolded by `bun run widgets:e2e audit.trail --scaffold`;
 * extend the INTERACTIONS blocks with this widget's real user journeys (open, filter, act, confirm).
 *
 *   workbench lane — fixtures, every scenario × every tier, geometry, permission gating (stage 1)
 *   portal lane    — real BFF sign-in + the real screen; NEW operations answered from fixtures
 *                    until FSP_WIDGET_LIVE=1 (stage 2: nothing stubbed)
 *
 * Run: bun run widgets:e2e audit.trail [--lane workbench|portal|all] [--live]
 */
import { expect, test } from '@playwright/test';
import {
  expectActionsWith, expectGatedWithoutCells, openWorkbench, portalSession, stageOf, stubPlannedOps, sweepScenarios,
  type Scenario,
} from '../widget-support';
import { fixtures } from '../../../src/portals/shared/widgets/audit/trail/data';

const ID = 'audit.trail';
const LANES = (process.env.FSP_WIDGET_LANES ?? 'workbench,portal').split(',');
/** scenarios: where the action can appear (conditional actions need a fixture state that shows them) */
const ACTIONS: { id: string; cell: string; scenarios?: Scenario[] }[] = [];
/** the widget's requires cells — an action needs the widget visible too */
const REQUIRES: string[] = ["audit.view"];

test.describe(`${ID} · workbench (fixtures)`, () => {
  test.skip(!LANES.includes('workbench'), 'workbench lane not selected');

  test('every scenario renders its state at every tier, without layout faults', async ({ page }) => {
    await sweepScenarios(page, ID);
  });

  test('without its cells the widget is forbidden and no action is reachable', async ({ page }) => {
    await expectGatedWithoutCells(page, ID, ACTIONS.map((a) => a.id));
  });

  for (const a of ACTIONS) {
    test(`action ${a.id} shows with ${a.cell}`, async ({ page }) => {
      await expectActionsWith(page, ID, [...new Set([a.cell, ...REQUIRES])], [a.id], a.scenarios);
    });
  }

  test('organization trail by default; the Money tab shows the Back Office trail and lives in the URL', async ({ page }) => {
    await openWorkbench(page, ID, { tier: 'md' });
    const w = page.locator('[data-tier="md"]');
    await expect(w.getByRole('tab', { name: 'Organization' })).toHaveAttribute('aria-selected', 'true');
    await expect(w.getByText('USER_CREATE_REQUESTED')).toBeVisible();
    await expect(w.getByText('JE_POSTED')).toHaveCount(0);
    await w.getByRole('tab', { name: 'Money' }).click();
    await expect(w.getByRole('tab', { name: 'Money' })).toHaveAttribute('aria-selected', 'true');
    await expect(w.getByText('JE_POSTED')).toBeVisible();
    await expect(w.getByText(/kept by the Back Office/)).toBeVisible();
    await expect(w.getByText('USER_CREATE_REQUESTED')).toHaveCount(0);
  });
});

test.describe(`${ID} · portal (BFF session)`, () => {
  test.skip(!LANES.includes('portal'), 'portal lane not selected');

  // Published on the organization portals; this lane proves both trails through a real BFF session.
  test('both planes page their own audit trail through a real BFF session', async ({ browser }) => {
    const stage = stageOf(ID);
    const s = await portalSession(browser, stage);
    expect(await stubPlannedOps(s.page, stage, fixtures as Record<string, Partial<Record<string, unknown>>>)).toEqual([]);
    const root = '00000000-0000-0000-0000-000000000001';
    for (const path of [`/api/tenants/${root}/audit`, `/api/backoffice/tenants/${root}/audit`]) {
      const r = await s.page.request.get(`${path}?page=0&size=5`);
      expect(r.status(), path).toBe(200);
      const body = (await r.json()) as { content: unknown[]; totalElements: number };
      expect(Array.isArray(body.content), path).toBe(true);
    }
    // the payee approved earlier on this stack is money: its audit lives in the Back Office trail
    const money = (await (await s.page.request.get(`/api/backoffice/tenants/${root}/audit?page=0&size=50`)).json()) as { content: { actionType: string }[] };
    expect(money.content.length).toBeGreaterThan(0);
    await s.context.close();
  });
});
