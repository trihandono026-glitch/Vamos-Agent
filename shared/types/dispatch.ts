/**
 * Kontrak P5 GM Task Dispatch & Relay Workflow (13 Desember 2026).
 *
 * Memakai tipe kanonis yang sudah ada, TIDAK membuat state machine baru:
 * - Lifecycle tugas relay = TaskStatus P1 (shared/types/orchestration.ts):
 *   pending_relay ("queued" di antrean GM) -> dispatched -> received
 *   ("validated" setelah inbox memvalidasi), plus timeout/failed/cancelled.
 *   Transisi dijaga server/orchestration/state-machine.ts.
 * - Akun = slot A/B/C/D P4.1 (shared/types/account.ts).
 * - Run = DiscussionRun P1; satu assignment GM = satu run, satu RelayTask
 *   per akun, terikat accountId + taskId + runId.
 *
 * Jujur: relay masih manual lewat GM (browser), bukan API/real-time.
 * Status tidak boleh mengklaim akun sudah menerima/menjawab sebelum
 * dispatch/respons tervalidasi benar-benar terjadi.
 */

import type { AccountSlotId } from "./account.ts";
import type { RunStatus, TaskStatus } from "./orchestration.ts";

/** Tahap tampilan GM, diturunkan dari TaskStatus kanonis (bukan status baru). */
export type DispatchStage =
  | "queued" // TaskStatus pending_relay: antre, belum diteruskan
  | "pending_relay" // sama dengan queued, label relay eksplisit
  | "dispatched" // sudah diteruskan GM ke akun
  | "received" // respons masuk, menunggu/baru divalidasi inbox
  | "validated" // respons lolos validasi inbox (TaskStatus received)
  | "timeout"
  | "failed"
  | "cancelled";

export function dispatchStage(status: TaskStatus, validated: boolean): DispatchStage {
  if (status === "pending_relay") return "queued";
  if (status === "received") return validated ? "validated" : "received";
  return status;
}

/** Satu penugasan GM ke satu akun. */
export interface GmTaskAssignment {
  id: string;
  /** Kunci idempotensi dari GM; assignment sama tidak dibuat dua kali. */
  clientRequestId: string;
  runId: string;
  taskId: string;
  accountId: AccountSlotId;
  /** Id peserta kanonis P1 untuk akun ini, mis. "account-A". */
  participantId: string;
  /** Tugas di antrean registry P4.1 milik slot ini. */
  registryTaskId: string;
  objective: string;
  instruction: string;
  expectedOutput: string;
  completionCriteria: string[];
  createdAt: string; // ISO 8601
}

/** Entri antrean dispatch GM: selalu terikat accountId + taskId + runId. */
export interface DispatchQueueEntry {
  accountId: AccountSlotId;
  taskId: string;
  runId: string;
  assignmentId: string;
  status: TaskStatus;
  stage: DispatchStage;
  attempts: number;
  createdAt: string;
  dispatchedAt?: string;
  deadlineAt?: string;
  error?: string;
}

/** Respons yang masuk ke relay inbox dari satu akun. */
export interface RelayInboxSubmission {
  taskId: string;
  accountId: AccountSlotId;
  body: string;
  /** Posisi/pendapat akun, untuk laporan gabungan (perbedaan dipertahankan). */
  position?: string;
  /** Sanggahan eksplisit akun terhadap pendapat lain, bila ada. */
  disagreement?: string;
  externalRef?: string;
  receivedAt?: string; // ISO 8601; default waktu server
}

export type RelayInboxOutcome =
  | "validated" // diterima + tervalidasi, tugas received
  | "duplicate" // respons sama persis sudah tercatat; idempotent
  | "duplicate_conflict" // tugas sudah received dengan isi berbeda; yang pertama dipertahankan
  | "rejected_wrong_account" // respons akun lain untuk tugas ini
  | "rejected_not_dispatched" // tugas masih pending_relay
  | "rejected_empty"
  | "rejected_unknown_task"
  | "late_timeout" // datang setelah timeout; dicatat, tidak divalidasi
  | "rejected_cancelled" // tugas dibatalkan; dicatat, tidak divalidasi
  | "rejected_failed";

export interface RelayInboxResult {
  outcome: RelayInboxOutcome;
  taskId: string;
  accountId: AccountSlotId;
  runId?: string;
  status?: TaskStatus;
  detail: string;
}

/** Respons terlambat/dibatalkan: disimpan untuk audit, bukan jawaban sah. */
export interface RejectedRelayResponse {
  taskId: string;
  runId: string;
  accountId: AccountSlotId;
  body: string;
  outcome: RelayInboxOutcome;
  at: string;
}

export interface GmAccountReport {
  accountId: AccountSlotId;
  assignmentId: string;
  taskId: string;
  status: TaskStatus;
  stage: DispatchStage;
  objective: string;
  /** Respons tervalidasi apa adanya; kosong bila belum/gagal. */
  response?: string;
  position?: string;
  disagreement?: string;
  error?: string;
}

/**
 * Laporan gabungan GM. Perbedaan pendapat TIDAK diratakan: posisi tiap
 * akun tampil apa adanya, sanggahan eksplisit dikumpulkan, dan posisi
 * yang berbeda satu sama lain ditandai sebagai perbedaan.
 */
export interface GmCombinedReport {
  runId: string;
  objective: string;
  runStatus: RunStatus;
  accounts: GmAccountReport[];
  validatedCount: number;
  pendingCount: number;
  failedCount: number;
  /** Posisi berbeda antar-akun + sanggahan eksplisit, apa adanya. */
  disagreements: string[];
  rejectedResponses: RejectedRelayResponse[];
  generatedAt: string;
}
