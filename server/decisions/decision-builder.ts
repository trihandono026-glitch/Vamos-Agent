/**
 * Membangun DecisionDraft secara deterministik dari evidence.
 * Tanpa memanggil AI, tanpa jaringan, tanpa biaya (Zero-Cost First).
 */
import type { DecisionDraft, DecisionRecord, Evidence } from "../../shared/types/decision.ts";

export interface DecisionInput {
  id: string; channelId: string; title: string; decision: string;
  rationale: string; testPlan: string; decidedBy: string;
  successMetrics?: string[]; createdAt?: string;
}
const uniq = (xs: string[]) => [...new Set(xs.map((x) => x.trim()).filter(Boolean))];

export function buildDecision(input: DecisionInput, evidence: Evidence[]): DecisionDraft {
  const by = (t: Evidence["type"]) => evidence.filter((e) => e.type === t);
  const positions = uniq(evidence.map((e) => e.participantId)).map((pid) => ({
    participantId: pid,
    position: evidence.filter((e) => e.participantId === pid)
      .map((e) => `[${e.type}] ${e.statement}`).join("; "),
  }));
  const record: DecisionRecord = {
    id: input.id, channelId: input.channelId, title: input.title,
    positions,
    // Perbedaan pendapat tidak disembunyikan: objection + unknown masuk disagreements.
    disagreements: uniq([...by("objection"), ...by("unknown")].map((e) => `${e.participantId}: ${e.statement}`)),
    decision: input.decision, rationale: input.rationale,
    assumptions: uniq(by("assumption").map((e) => e.statement)),
    risks: uniq(by("risk").map((e) => e.statement)),
    successMetrics: uniq(input.successMetrics ?? []),
    testPlan: input.testPlan, decidedBy: input.decidedBy,
    createdAt: input.createdAt ?? new Date().toISOString(),
  };
  return { record, evidence: [...evidence], approvalStatus: "pending_human" };
}
export function approveDecision(draft: DecisionDraft, humanId: string, at = new Date().toISOString()): DecisionDraft {
  return { ...draft, approvalStatus: "approved", approvedBy: humanId, approvedAt: at };
}
