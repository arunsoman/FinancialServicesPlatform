import { describe, expect, it } from 'vitest';
import widget from './index';
import { commands, fixtures, sources } from './data';
import { approvalsBase } from '../../../web-core/notifications/model';
import {
  decisionAction, decisionCommand, mergeQueues, MONEY_OP_TYPES, planeOfOp,
} from './model';
import type { QueueRow } from './model';

const row = (id: string, requestedAt: string, operationType = 'USER_CREATE'): QueueRow => ({
  id, tenantId: 't', operationType, targetResourceId: null, status: 'PENDING_CHECKER', makerId: 'm',
  makerName: null, checkerId: null, checkerName: null, reason: null, requestedAt, decidedAt: null,
  payload: null, canDecide: true, blockedReason: null, checkerPermission: null,
});

describe('approvals.queue manifest (#21: two trust planes)', () => {
  it('reads both planes and decides on both', () => {
    expect(widget.id).toBe('approvals.queue');
    expect(widget.sources).toEqual(['approvals.queue.list', 'approvals.queue.money']);
    expect(widget.commands).toEqual([
      'approvals.queue.approve', 'approvals.queue.reject', 'approvals.queue.money.approve', 'approvals.queue.money.reject',
    ]);
    for (const c of widget.commands ?? []) expect(widget.commandOperations?.[c]).toBe('approve');
    expect(widget.requires).toEqual(expect.arrayContaining(['je.approve', 'bank.account.approve', 'invoice.void.approve']));
    expect(Object.keys(widget.size ?? {})).toEqual(['xs', 'sm', 'md', 'lg']);
  });

  it('every action carries a cell and a command the manifest declares', () => {
    for (const a of widget.actions ?? []) {
      expect(a.cell).toBeTruthy();
      expect(widget.commands).toContain(a.command);
    }
  });
});

describe('data.ts', () => {
  it('maps each plane to its own BFF path', () => {
    expect(sources['approvals.queue.list']['*'].path).toBe('/api/approvals');
    expect(sources['approvals.queue.money']['*'].path).toBe('/api/backoffice/approvals');
    expect(commands['approvals.queue.money.approve']['*'].path).toBe('/api/backoffice/approvals/{id}/approve');
    expect(commands['approvals.queue.money.reject']['*'].path).toBe('/api/backoffice/approvals/{id}/reject');
    expect(commands['approvals.queue.approve']['*'].path).toBe('/api/approvals/{id}/approve');
  });

  it('has fixtures for every source, and money rows only on the money source', () => {
    for (const s of widget.sources ?? []) expect(fixtures[s]).toBeDefined();
    const money = (fixtures['approvals.queue.money'].default as (r: { params: Record<string, string> }) => QueueRow[])({ params: {} });
    const eng = (fixtures['approvals.queue.list'].default as (r: { params: Record<string, string> }) => QueueRow[])({ params: {} });
    expect(money.every((r) => MONEY_OP_TYPES.includes(r.operationType))).toBe(true);
    expect(eng.some((r) => MONEY_OP_TYPES.includes(r.operationType))).toBe(false);
  });
});

describe('plane routing', () => {
  it('money op types belong to the Back Office, the rest to Engagement', () => {
    expect(planeOfOp('JE_POSTING')).toBe('backoffice');
    expect(planeOfOp('BANK_ACCOUNT_CREATE')).toBe('backoffice');
    expect(planeOfOp('INVOICE_VOID')).toBe('backoffice');
    expect(planeOfOp('USER_CREATE')).toBe('engagement');
    expect(planeOfOp('PLUGIN:kyc:activate')).toBe('engagement');
  });

  it('a decision goes to the plane that owns the row', () => {
    expect(decisionCommand('backoffice', true)).toBe('approvals.queue.money.approve');
    expect(decisionCommand('backoffice', false)).toBe('approvals.queue.money.reject');
    expect(decisionCommand('engagement', true)).toBe('approvals.queue.approve');
    expect(decisionCommand('engagement', false)).toBe('approvals.queue.reject');
    expect(decisionAction('backoffice', true)).toBe('approval.money.approve');
    expect(decisionAction('engagement', false)).toBe('approval.reject');
    expect(approvalsBase('backoffice')).toBe('/api/backoffice/approvals');
    expect(approvalsBase('engagement')).toBe('/api/approvals');
  });

  it('merges both planes newest first, tagging each row with its plane', () => {
    const merged = mergeQueues(
      [row('e1', '2026-11-20T08:00:00Z'), row('e2', '2026-11-18T08:00:00Z')],
      [row('m1', '2026-11-19T08:00:00Z', 'JE_POSTING')],
    );
    expect(merged.map((r) => [r.id, r.plane])).toEqual([
      ['e1', 'engagement'], ['m1', 'backoffice'], ['e2', 'engagement'],
    ]);
  });

  it('a plane that did not answer contributes nothing', () => {
    expect(mergeQueues(undefined, [row('m1', '2026-11-19T08:00:00Z', 'JE_POSTING')]).map((r) => r.id)).toEqual(['m1']);
    expect(mergeQueues(undefined, undefined)).toEqual([]);
  });
});
