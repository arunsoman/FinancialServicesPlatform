/**
 * Trust-plane rule for widget data mappings (#21, AGENTS.md §2.9, ADR-0001 §8.5).
 *
 * Org portals (manufacturer, distributor, wholesaler, merchant) never call the Back Office
 * (the vault): money reads come from Engagement read models, money actions go through the
 * command API. Only the admin console (staff) may map a Back Office operation. A mapping
 * keyed '*' serves every portal, org portals included, so it may not hit the vault either.
 */
import { sameTemplate, type CatalogOp } from './catalog';

export const ORG_PORTALS = ['manufacturer', 'distributor', 'wholesaler', 'merchant'] as const;

/** Origins that are Back Office plane. */
const VAULT_ORIGINS = new Set(['core-backoffice', 'emi', 'psp']);

export function isVault(op: Pick<CatalogOp, 'origin'>): boolean {
  return VAULT_ORIGINS.has(op.origin);
}

/**
 * Widgets that read the vault from org portals since before the split. #21 Phase 4b (read models)
 * and Phase 5 (command API) move each of them off the vault; this list must be empty before the
 * cut that rejects customer-IdP tokens in the Back Office. Never add to it.
 */
export const PENDING_PLANE_MIGRATION: ReadonlySet<string> = new Set([
  'approvals.queue',
  'audit.trail',
  'bank.accounts',
  'billing.invoices',
  'journal.entry',
  'ledger.accounts',
  'period.control',
]);

interface Req { method: string; path: string }
type Entries = Record<string, Record<string, Req>> | undefined;

export interface PlaneFinding { name: string; portal: string; method: string; path: string; opId: string }

/** Every data mapping that would send an org-portal (or '*') call to a Back Office operation. */
export function vaultFromOrgPortals(
  mod: { sources?: Entries; commands?: Entries },
  ops: readonly Pick<CatalogOp, 'method' | 'api' | 'origin' | 'id'>[],
): PlaneFinding[] {
  const vault = ops.filter(isVault);
  const out: PlaneFinding[] = [];
  for (const entries of [mod.sources, mod.commands]) {
    for (const [name, perPortal] of Object.entries(entries ?? {})) {
      for (const [portal, req] of Object.entries(perPortal)) {
        if (portal !== '*' && !(ORG_PORTALS as readonly string[]).includes(portal)) continue;
        const path = req.path.split('?')[0];
        const hit = vault.find((o) => o.method === req.method && sameTemplate(o.api, path));
        if (hit) out.push({ name, portal, method: req.method, path, opId: hit.id });
      }
    }
  }
  return out;
}
