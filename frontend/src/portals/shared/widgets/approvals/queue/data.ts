/** approvals.queue data contributions (sources.ts WIDGET_DATA): names start with the widget id. */
import type { DataSources } from '../../core/sources';
import type { FixtureSet, FixtureRequest } from '../../core/ports';
import { ApiError } from '../../../web-core/api';
import type { QueueRow } from './model';

// Two planes (#21 ADR-0001 §8.2 step 4): Engagement approvals and the Back Office's money approvals.
export const sources: DataSources = {
  'approvals.queue.list': { '*': { method: 'GET', path: '/api/approvals', query: ['tenantId', 'status', 'size'] } },
  'approvals.queue.money': { '*': { method: 'GET', path: '/api/backoffice/approvals', query: ['tenantId', 'status', 'size'] } },
};

export const commands: DataSources = {
  'approvals.queue.approve': { '*': { method: 'POST', path: '/api/approvals/{id}/approve' } },
  'approvals.queue.reject': { '*': { method: 'POST', path: '/api/approvals/{id}/reject' } },
  'approvals.queue.money.approve': { '*': { method: 'POST', path: '/api/backoffice/approvals/{id}/approve' } },
  'approvals.queue.money.reject': { '*': { method: 'POST', path: '/api/backoffice/approvals/{id}/reject' } },
};

/** Fixture-lane rows — same shape core ApprovalsController returns (model.ts QueueRow).
 *  canDecide/blockedReason mirror the server's four-eyes verdicts, so the widget renders
 *  its real states: decidable · own-request blocked · already decided. */
const T = '2026-11-20T09:00:00Z';
const MAKER = '00000000-0000-0000-0000-0000000002d2';
const CHECKER = '00000000-0000-0000-0000-0000000002d1';

/** Back Office (money) approvals — served by /api/backoffice/approvals since #21 Phase 3. */
const MONEY_ROWS: QueueRow[] = [
  {
    id: '00000000-0000-0000-0000-0000000009a1', tenantId: '00000000-0000-0000-0000-0000000000a1',
    operationType: 'JE_POSTING', targetResourceId: '00000000-0000-0000-0000-0000000000g1',
    status: 'PENDING_CHECKER', makerId: MAKER, makerName: 'Johannes Kapuka', checkerId: null, checkerName: null,
    reason: null, requestedAt: T, decidedAt: null, canDecide: true, blockedReason: null, checkerPermission: 'je.approve',
    payload: '{"entryId":"g1","totalDebits":"250000","totalCredits":"250000","currency":"NAD"}',
  },
  {
    id: '00000000-0000-0000-0000-0000000009a3', tenantId: '00000000-0000-0000-0000-0000000000a1',
    operationType: 'BANK_ACCOUNT_CREATE', targetResourceId: '00000000-0000-0000-0000-0000000009c1',
    status: 'APPROVED', makerId: MAKER, makerName: 'Johannes Kapuka', checkerId: CHECKER, checkerName: 'Anna Shikongo',
    reason: null, requestedAt: '2026-11-19T15:30:00Z', decidedAt: T, canDecide: false, blockedReason: 'DECIDED', checkerPermission: 'bank.account.approve',
    payload: null,
  },
];

/** Engagement approvals (users, roles, branches, KYC, plugins, layouts). */
const ROWS: QueueRow[] = [
  {
    id: '00000000-0000-0000-0000-0000000009a2', tenantId: '00000000-0000-0000-0000-0000000000a1',
    operationType: 'USER_CREATE', targetResourceId: '00000000-0000-0000-0000-0000000009b1',
    status: 'PENDING_CHECKER', makerId: MAKER, makerName: 'Johannes Kapuka', checkerId: null, checkerName: null,
    reason: null, requestedAt: T, decidedAt: null, canDecide: false, blockedReason: 'OWN_REQUEST', checkerPermission: 'user.manage',
    payload: '{"username":"new.teller","fullName":"New Teller"}',
  },
  {
    id: '00000000-0000-0000-0000-0000000009a4', tenantId: '00000000-0000-0000-0000-0000000000a1',
    operationType: 'ROLE_UPDATE', targetResourceId: '00000000-0000-0000-0000-0000000009d1',
    status: 'PENDING_CHECKER', makerId: MAKER, makerName: 'Johannes Kapuka', checkerId: null, checkerName: null,
    reason: null, requestedAt: '2026-11-20T08:15:00Z', decidedAt: null, canDecide: true, blockedReason: null, checkerPermission: 'role.manage',
    payload: '{"name":"Teller","permissions":["je.view","invoice.view"]}',
  },
];

function decideOn(rows: QueueRow[]) {
  return (req: FixtureRequest): null => {
    const row = rows.find((r) => r.id === req.params.id);
    if (!row) throw new ApiError({ status: 404, code: 'APPROVAL_NOT_FOUND', title: 'APPROVAL_NOT_FOUND', detail: 'No such approval here.' });
    if (!row.canDecide) throw new ApiError({ status: 403, code: 'MAKER_CANNOT_APPROVE', title: 'MAKER_CANNOT_APPROVE', detail: 'You submitted this — another person must decide.' });
    return null;
  };
}

const byStatus = (rows: QueueRow[]) => (req: FixtureRequest): QueueRow[] => {
  const status = (req.params.status ?? '').toUpperCase();
  return status && status !== 'ALL' ? rows.filter((r) => r.status === status) : rows;
};

export const fixtures: FixtureSet = {
  'approvals.queue.list': { default: byStatus(ROWS), empty: [], error: null },
  'approvals.queue.money': { default: byStatus(MONEY_ROWS), empty: [], error: null },
  // Each plane decides only the approvals it holds — a decision sent to the wrong plane is a 404
  // there, exactly as on the server (#21: the approval row exists in one schema only).
  'approvals.queue.approve': { default: decideOn(ROWS) },
  'approvals.queue.reject': { default: decideOn(ROWS) },
  'approvals.queue.money.approve': { default: decideOn(MONEY_ROWS) },
  'approvals.queue.money.reject': { default: decideOn(MONEY_ROWS) },
};
