/**
 * Tipe Decision Engine (P2). DecisionRecord inti tetap di participant.ts
 * (field sama, tidak diduplikat); file ini hanya menambah status persetujuan
 * manusia dan bentuk hasil validasi di sekelilingnya.
 */
import type { DecisionRecord } from "./participant.ts";
import type { Evidence } from "./evidence.ts";
export type { DecisionRecord, DecisionPosition } from "./participant.ts";
export type { Evidence, EvidenceType } from "./evidence.ts";

/** Keputusan AI hanya rekomendasi sampai manusia (Awang) menyetujui. */
export type HumanApprovalStatus = "pending_human" | "approved" | "rejected";
export interface DecisionDraft {
  record: DecisionRecord;
  evidence: Evidence[];
  approvalStatus: HumanApprovalStatus;
  approvedBy?: string;
  approvedAt?: string; // ISO 8601
}
export interface ValidationIssue { level: "error" | "warning"; code: string; message: string; }
export interface ValidationResult {
  valid: boolean;
  issues: ValidationIssue[];
  /** Sanggahan selalu ditampilkan, tidak pernah jadi penolakan otomatis. */
  objections: Evidence[];
  approvalStatus: HumanApprovalStatus;
}
