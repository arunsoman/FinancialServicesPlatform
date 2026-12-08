/**
 * approvals.queue — end-to-end spec (fsp-widget skill). Scaffolded by `bun run widgets:e2e approvals.queue --scaffold`;
 * extend the INTERACTIONS blocks with this widget's real user journeys (open, filter, act, confirm).
 *
 *   workbench lane — fixtures, every scenario × every tier, geometry, permission gating (stage 1)
 *   portal lane    — real BFF sign-in + the real screen; NEW operations answered from fixtures
 *                    until FSP_WIDGET_LIVE=1 (stage 2: nothing stubbed)
 *
 * Run: bun run widgets:e2e approvals.queue [--lane workbench|portal|all] [--live]
 */
import { expect, test, type Locator } from '@playwright/test';
import {
  expectActionsWith, expectGatedWithoutCells, openWorkbench, portalSession, stageOf, stubPlannedOps, sweepScenarios,
  type Scenario,
} from '../widget-support';
import { fixtures } from '../../../src/portals/shared/widgets/approvals/queue/data';

const ID = 'approvals.queue';
const LANES = (process.env.FSP_WIDGET_LANES ?? 'workbench,portal').split(',');
/** scenarios: where the action can appear (conditional actions need a fixture state that shows them) */
const ACTIONS: { id: string; cell: string; scenarios?: Scenario[] }[] = [{"id":"approval.approve","cell":"user.manage"},{"id":"approval.reject","cell":"user.manage"},{"id":"approval.money.approve","cell":"je.approve"},{"id":"approval.money.reject","cell":"je.approve"}];
/** the widget's requires cells — an action needs the widget visible too */
const REQUIRES: string[] = ["kyc.approve","kyc.reject","je.approve","bank.account.approve","invoice.void.approve","user.manage","role.manage","plugin.manage","ui.layout.manage"];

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

  const card = (w: Locator, id: string) => w.locator(`li[data-approval-id="${id}"]`);
  const JE = '00000000-0000-0000-0000-0000000009a1';       // Back Office (money)
  const ROLE = '00000000-0000-0000-0000-0000000009a4';     // Engagement

  test('one inbox: Engagement and Back Office requests together, money ones marked', async ({ page }) => {
    await openWorkbench(page, ID, { tier: 'md' });
    const w = page.locator('[data-tier="md"]');
    await expect(card(w, JE)).toHaveAttribute('data-plane', 'backoffice');
    await expect(card(w, JE)).toContainText('Back Office');
    await expect(card(w, ROLE)).toHaveAttribute('data-plane', 'engagement');
    await expect(card(w, ROLE)).not.toContainText('Back Office');
    await expect(w.getByText('3 awaiting a decision')).toBeVisible();
    await w.getByRole('tab', { name: 'All' }).click();
    await expect(w.locator('li[data-approval-id]')).toHaveCount(4);
  });

  test('a money request is decided in the Back Office', async ({ page }) => {
    await openWorkbench(page, ID, { tier: 'md' });
    const w = page.locator('[data-tier="md"]');
    await card(w, JE).locator('[data-action="approval.money.approve"]').click();
    await card(w, JE).getByRole('button', { name: 'Confirm approval' }).click();
    await expect(w.getByText('Approved — the change is applied.')).toBeVisible();
    await expect(card(w, JE)).toContainText('Approved');
  });

  test('an organization request is decided in Engagement, a rejection needs a reason', async ({ page }) => {
    await openWorkbench(page, ID, { tier: 'md' });
    const w = page.locator('[data-tier="md"]');
    await card(w, ROLE).locator('[data-action="approval.reject"]').click();
    const confirm = card(w, ROLE).getByRole('button', { name: 'Confirm rejection' });
    await expect(confirm).toBeDisabled();
    await card(w, ROLE).getByLabel('Reason').fill('Tellers must not see invoices');
    await confirm.click();
    await expect(w.getByText('Rejected — nothing was changed.')).toBeVisible();
  });

  test('your own request offers no decision and says why', async ({ page }) => {
    await openWorkbench(page, ID, { tier: 'md' });
    const w = page.locator('[data-tier="md"]');
    const own = card(w, '00000000-0000-0000-0000-0000000009a2');
    await expect(own).toContainText('This is your own request');
    await expect(own.locator('[data-action]')).toHaveCount(0);
  });
});

test.describe(`${ID} · portal (BFF session)`, () => {
  test.skip(!LANES.includes('portal'), 'portal lane not selected');

  // The inbox is published on the organization portals (Operations › Approvals); the admin console
  // does not mount it. This lane signs in for real and proves the inbox's own two reads through the
  // BFF → gateway → each trust plane (#21): money requests come only from the Back Office.
  test('both planes answer the inbox through a real BFF session', async ({ browser }) => {
    const stage = stageOf(ID);
    const s = await portalSession(browser, stage);
    const stubbed = await stubPlannedOps(s.page, stage, fixtures as Record<string, Partial<Record<string, unknown>>>);
    expect(stubbed, 'no NEW operations — every call is live').toEqual([]);
    const root = '00000000-0000-0000-0000-000000000001';
    const get = async (path: string) => {
      const r = await s.page.request.get(`${path}?tenantId=${root}&size=100`);
      expect(r.status(), path).toBe(200);
      return (await r.json()) as { id: string; operationType: string }[];
    };
    const engagement = await get('/api/approvals');
    const money = await get('/api/backoffice/approvals');
    const MONEY = ['JE_POSTING', 'BANK_ACCOUNT_CREATE', 'INVOICE_VOID'];
    expect(engagement.filter((r) => MONEY.includes(r.operationType)), 'no money approvals left in Engagement').toEqual([]);
    expect(money.every((r) => MONEY.includes(r.operationType)), 'Back Office holds only money approvals').toBe(true);
    // a Back Office approval id is unknown to Engagement and vice versa — decisions must go to the owner
    if (money[0]) expect((await s.page.request.get(`/api/approvals/${money[0].id}`)).status()).toBe(404);
    await s.context.close();
  });
});
