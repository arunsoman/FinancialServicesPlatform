/**
 * approvals.queue — four-eyes inbox (GAP-3). Visible to anyone holding a checker permission;
 * whether THIS person may decide a row is the server's answer (canDecide/blockedReason).
 */
import { defineWidget } from '../../core/manifest';
import { span } from '../../core/grid';
import { ApprovalsQueue } from './widget';

const approvalsQueueWidget = defineWidget({
  id: 'approvals.queue',
  version: '1.1.0',
  label: 'Approvals',
  description: 'Every four-eyes request raised in the organization, including the Back Office’s money requests: review the proposal, approve or reject with a reason.',
  category: 'Operations',
  contexts: ['ANY'],
  requires: ['kyc.approve', 'kyc.reject', 'je.approve', 'bank.account.approve', 'invoice.void.approve', 'user.manage', 'role.manage', 'plugin.manage', 'ui.layout.manage'],
  // #21: Engagement requests + the Back Office's money requests; each decision goes to its own plane
  sources: ['approvals.queue.list', 'approvals.queue.money'],
  commands: ['approvals.queue.approve', 'approvals.queue.reject', 'approvals.queue.money.approve', 'approvals.queue.money.reject'],
  actions: [
    { id: 'approval.approve', label: 'Approve', cell: 'user.manage', command: 'approvals.queue.approve', kind: 'primary' },
    { id: 'approval.reject', label: 'Reject', cell: 'user.manage', command: 'approvals.queue.reject', kind: 'danger' },
    { id: 'approval.money.approve', label: 'Approve money request', cell: 'je.approve', command: 'approvals.queue.money.approve', kind: 'primary' },
    { id: 'approval.money.reject', label: 'Reject money request', cell: 'je.approve', command: 'approvals.queue.money.reject', kind: 'danger' },
  ],
  commandOperations: {
    'approvals.queue.approve': 'approve', 'approvals.queue.reject': 'approve',
    'approvals.queue.money.approve': 'approve', 'approvals.queue.money.reject': 'approve',
  },
  size: { xs: span.xs(4), sm: span.sm(8), md: span.md(12), lg: span.lg(12) },
  hideOn: ['forbidden'],
  render: ApprovalsQueue,
});

export default approvalsQueueWidget;
