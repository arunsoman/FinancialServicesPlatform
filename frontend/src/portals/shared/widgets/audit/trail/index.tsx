import { defineWidget } from '../../core/manifest';
import { span } from '../../core/grid';
import { AuditTrail } from './widget';

const auditTrailWidget = defineWidget({
  id: 'audit.trail',
  version: '1.1.0',
  label: 'Audit trail',
  description: 'Who did what to which record and when, newest first, with paging — the organization trail and the Back Office’s money trail.',
  category: 'Compliance',
  contexts: ['ANY'],
  requires: ['audit.view'],
  sources: ['audit.trail.page', 'audit.trail.money'],
  commands: [],
  actions: [],
  commandOperations: {},
  size: { xs: span.xs(4), sm: span.sm(8), md: span.md(12), lg: span.lg(12) },
  hideOn: ['forbidden'],
  render: AuditTrail,
});

export default auditTrailWidget;
