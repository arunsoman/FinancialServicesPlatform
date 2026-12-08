import { describe, expect, it } from 'vitest';
import widget from './index';
import { fixtures, sources } from './data';
import { trailOf, trailSource, TRAILS } from './model';

describe('audit.trail (#21: one trail per trust plane)', () => {
  it('manifest reads both planes and needs audit.view only', () => {
    expect(widget.id).toBe('audit.trail');
    expect(widget.requires).toEqual(['audit.view']);
    expect(widget.sources).toEqual(['audit.trail.page', 'audit.trail.money']);
    expect(widget.commands).toEqual([]);
    expect(Object.keys(widget.size ?? {})).toEqual(['xs', 'sm', 'md', 'lg']);
  });

  it('each plane has its own path and fixtures', () => {
    expect(sources['audit.trail.page']['*'].path).toBe('/api/tenants/{tenantId}/audit');
    expect(sources['audit.trail.money']['*'].path).toBe('/api/backoffice/tenants/{tenantId}/audit');
    for (const s of widget.sources ?? []) expect(fixtures[s as keyof typeof fixtures]).toBeDefined();
  });

  it('the URL picks the trail; unknown values fall back to the organization trail', () => {
    expect(trailOf('money')).toBe('money');
    expect(trailOf(null)).toBe('organization');
    expect(trailOf('ledger')).toBe('organization');
    expect(trailSource('money')).toBe('audit.trail.money');
    expect(trailSource('organization')).toBe('audit.trail.page');
    expect(TRAILS.map((t) => t.id)).toEqual(['organization', 'money']);
  });
});
