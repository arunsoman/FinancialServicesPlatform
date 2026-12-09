import { describe, expect, it } from 'vitest';
import { PENDING_PLANE_MIGRATION, vaultFromOrgPortals } from './plane';

const ops = [
  { id: 'bank.account.list', method: 'GET' as const, api: '/api/tenants/{tenantId}/bank-accounts', origin: 'core-backoffice' },
  { id: 'user.list', method: 'GET' as const, api: '/api/tenants/{tenantId}/users', origin: 'core' },
];

describe('trust-plane rule for widget data (#21)', () => {
  it('flags a vault op mapped for every portal', () => {
    const f = vaultFromOrgPortals({ sources: { 'x.list': { '*': { method: 'GET', path: '/api/tenants/{t}/bank-accounts' } } } }, ops);
    expect(f).toEqual([{ name: 'x.list', portal: '*', method: 'GET', path: '/api/tenants/{t}/bank-accounts', opId: 'bank.account.list' }]);
  });

  it('flags a vault op mapped for an org portal', () => {
    const f = vaultFromOrgPortals({ sources: { 'x.list': { merchant: { method: 'GET', path: '/api/tenants/{t}/bank-accounts' } } } }, ops);
    expect(f).toHaveLength(1);
  });

  it('allows a vault op mapped for the admin console only', () => {
    expect(vaultFromOrgPortals({ sources: { 'x.list': { admin: { method: 'GET', path: '/api/tenants/{t}/bank-accounts' } } } }, ops)).toEqual([]);
  });

  it('allows Engagement ops everywhere', () => {
    expect(vaultFromOrgPortals({ sources: { 'x.users': { '*': { method: 'GET', path: '/api/tenants/{t}/users' } } } }, ops)).toEqual([]);
  });

  it('keeps the pre-split list closed: it may shrink, never grow', () => {
    expect(PENDING_PLANE_MIGRATION.size).toBeLessThanOrEqual(7);
  });
});
