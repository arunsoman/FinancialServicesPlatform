/**
 * #21 Phase 4a — staff sign in only at the staff desk, with password + passkey, on the admin
 * console's own origin. Needs the staff path up: idp-workforce :8092, gateway (staff) :8190,
 * bff (staff) :8180, `bun run dev:admin` :5174 — plus the org portals on :5173.
 */
import { expect, test } from '@playwright/test';
import { BASE_URL, STAFF_PASS, STAFF_URL, attachVirtualPasskey, enrolStaff, forgetEnrolment, issueEnrolmentLink, signInStaff } from './support';

test.describe('staff console sign-in (#21 Phase 4a)', () => {
  test('enrol a passkey, sign in with password + passkey, land in the admin console', async ({ browser }) => {
    const s = await signInStaff(browser, 'staff', 'platform-admin');
    const r = await s.request.get(`${STAFF_URL}/bff/session`);
    const body = (await r.json()) as { authenticated: boolean; user: { username: string } | null };
    expect(body.authenticated).toBe(true);
    expect(body.user?.username).toBe('platform-admin');
    // the admin console works through the staff path (core decides the staff member's permissions)
    const perms = await s.request.get(`${STAFF_URL}/api/me/permissions`);
    expect(perms.status(), await perms.text()).toBe(200);
    await s.context.close();
  });

  test('the right password without the passkey does not sign in', async ({ browser }) => {
    // enrol in one browser (the staff member's device) …
    const device = await browser.newContext({ baseURL: STAFF_URL });
    const devicePage = await device.newPage();
    await attachVirtualPasskey(device, devicePage);
    await enrolStaff(devicePage, await issueEnrolmentLink(device.request, 'admin-checker'));
    forgetEnrolment('admin-checker'); // that key now lives only in the closed browser
    await device.close();
    // … then try from another browser that has no passkey for this account
    const other = await browser.newContext({ baseURL: STAFF_URL });
    const page = await other.newPage();
    const key = await attachVirtualPasskey(other, page);
    await page.goto('/admin/login');
    await page.fill('#u', 'admin-checker');
    await page.fill('#p', STAFF_PASS);
    await page.click('button:has-text("Sign in")');
    await expect(page.getByRole('heading', { name: 'Confirm with your passkey' })).toBeVisible();
    await page.click('button:has-text("Use my passkey")');
    await expect(page.locator('#pk-err')).not.toBeEmpty({ timeout: 15_000 });
    expect(await key.credentials()).toHaveLength(0);
    expect(new URL(page.url()).origin).not.toBe(new URL(STAFF_URL).origin);
    const r = await other.request.get(`${STAFF_URL}/bff/session`);
    expect(((await r.json()) as { authenticated: boolean }).authenticated).toBe(false);
    await other.close();
  });

  test('staff cannot sign in through the org portals (customer IdP refuses them)', async ({ browser }) => {
    const context = await browser.newContext({ baseURL: BASE_URL });
    const page = await context.newPage();
    await page.goto('/admin/login');
    await page.waitForSelector('#u', { timeout: 30_000 });
    await page.fill('#u', 'platform-admin');
    await page.fill('#p', STAFF_PASS);
    await page.click('button:has-text("Sign in")');
    await expect(page).toHaveURL(/\/idp\/error\?code=(staff_console|authentication_failed)/);
    await context.close();
  });
});
