/**
 * Penyimpanan keputusan. Zero-Cost First: tanpa server/database berbayar.
 * - InMemoryDecisionStore: untuk test dan proses lokal.
 * - Browser: gunakan IndexedDB (database "vamos-agent", object store
 *   "decisions", keyPath "record.id") dengan interface yang sama;
 *   implementasi IndexedDB menyusul saat UI diekspor ke repo.
 * Ekspor/impor JSON untuk backup dan pindah perangkat tanpa biaya.
 */
import type { DecisionDraft } from "../../shared/types/decision.ts";

export interface DecisionStore {
  save(draft: DecisionDraft): Promise<void>;
  get(id: string): Promise<DecisionDraft | undefined>;
  list(): Promise<DecisionDraft[]>;
  remove(id: string): Promise<void>;
}
export class InMemoryDecisionStore implements DecisionStore {
  private map = new Map<string, DecisionDraft>();
  async save(d: DecisionDraft) { this.map.set(d.record.id, structuredClone(d)); }
  async get(id: string) { const d = this.map.get(id); return d ? structuredClone(d) : undefined; }
  async list() { return [...this.map.values()].map((d) => structuredClone(d)); }
  async remove(id: string) { this.map.delete(id); }
}
export function exportDecisionsJSON(drafts: DecisionDraft[]): string {
  return JSON.stringify({ app: "vamos-agent", kind: "decisions", version: 1, drafts }, null, 2);
}
export function importDecisionsJSON(json: string): DecisionDraft[] {
  const data = JSON.parse(json);
  if (data?.app !== "vamos-agent" || !Array.isArray(data.drafts)) throw new Error("Format ekspor Vamos Agent tidak dikenal.");
  return data.drafts as DecisionDraft[];
}
