/**
 * Validasi DecisionDraft. Aturan TACP:
 * - sanggahan (objection) ditampilkan, BUKAN penolakan otomatis;
 * - tanpa judul = gagal (error);
 * - tanpa metrik keberhasilan = peringatan, bukan gagal;
 * - belum disetujui manusia = tetap pending_human.
 */
import type { DecisionDraft, ValidationIssue, ValidationResult } from "../../shared/types/decision.ts";

export function validateDecision(draft: DecisionDraft): ValidationResult {
  const issues: ValidationIssue[] = [];
  const r = draft.record;
  if (!r.title?.trim()) issues.push({ level: "error", code: "missing_title", message: "Keputusan tanpa judul tidak valid." });
  if (!r.decision?.trim()) issues.push({ level: "error", code: "missing_decision", message: "Isi keputusan kosong." });
  if (!r.successMetrics?.length) issues.push({ level: "warning", code: "missing_metrics", message: "Belum ada metrik keberhasilan." });
  if (!r.testPlan?.trim()) issues.push({ level: "warning", code: "missing_test_plan", message: "Belum ada cara pengujian." });
  if (!draft.evidence.length) issues.push({ level: "warning", code: "no_evidence", message: "Belum ada evidence peserta." });
  return {
    valid: !issues.some((i) => i.level === "error"),
    issues,
    objections: draft.evidence.filter((e) => e.type === "objection"),
    approvalStatus: draft.approvalStatus,
  };
}
