/**
 * audit.trail — which trust plane's trail is shown (#21 ADR-0001 §8.2). Each plane keeps its own
 * append-only audit log: Engagement records people, organizations, roles, plugins and layouts; the
 * Back Office records money (journal postings, payees, invoices). Each is paged by its own server
 * (Addendum v1.1: never merge two paged streams in the browser), so the trail is one tab per plane.
 */
export type Trail = 'organization' | 'money';

export const TRAILS: readonly { id: Trail; label: string; hint: string }[] = [
  { id: 'organization', label: 'Organization', hint: 'People, roles, organizations, plugins and portal layouts.' },
  { id: 'money', label: 'Money', hint: 'Journal postings, payee bank accounts and invoices — kept by the Back Office.' },
];

/** `?trail=money` → money; anything else → organization (the default keeps old links working). */
export function trailOf(param: string | null): Trail {
  return param === 'money' ? 'money' : 'organization';
}

/** The logical source that pages a trail. */
export function trailSource(trail: Trail): 'audit.trail.page' | 'audit.trail.money' {
  return trail === 'money' ? 'audit.trail.money' : 'audit.trail.page';
}
