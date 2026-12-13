/**
 * Kontrak orkestrasi diskusi Vamos Agent (P1).
 * Spesifikasi ChatGPT, ditulis Muse, 13 Desember 2026.
 *
 * Catatan jujur: ini fondasi spesifikasi. Backend yang berjalan saat ini
 * masih runtime Muse (Space muse-ai-war-room); modul ini belum terhubung
 * ke UI dan belum menjalankan diskusi sungguhan.
 */

import type { MessageKind } from "./participant.ts";

/** Status satu run diskusi (satu topik, beberapa peserta, beberapa putaran). */
export type RunStatus =
  | "queued" // menunggu giliran diproses
  | "running" // sedang mengirim/menunggu respons peserta
  | "waiting_for_relay" // ada tugas yang menunggu diteruskan Muse via browser
  | "completed" // semua peserta wajib merespons
  | "partial" // selesai dengan sebagian peserta gagal/timeout
  | "failed" // tidak ada respons valid
  | "cancelled"; // dibatalkan manusia/GM

/**
 * Status satu tugas pengiriman ke satu peserta.
 * pending_relay TIDAK BOLEH langsung menjadi received: respons harus
 * melewati dispatched (benar-benar diteruskan) dulu. Lihat state-machine.ts.
 */
export type TaskStatus =
  | "pending_relay" // tersimpan, menunggu diteruskan
  | "dispatched" // sudah diteruskan ke provider/peserta
  | "received" // respons diterima dan tervalidasi
  | "timeout"
  | "failed"
  | "cancelled";

export interface DiscussionRun {
  id: string;
  channelId: string;
  topic: string;
  status: RunStatus;
  /** Peserta yang wajib merespons pada run ini. */
  participantIds: string[];
  /** Putaran saat ini, mulai 1. Putaran >1 = kritik silang. */
  round: number;
  createdAt: string; // ISO 8601
  updatedAt: string; // ISO 8601
}

/**
 * Satu tugas relay: satu peserta, satu putaran.
 * idempotencyKey mencegah tugas yang sama terkirim/tercatat dua kali.
 */
export interface RelayTask {
  id: string;
  runId: string;
  channelId: string;
  participantId: string;
  round: number;
  kind: MessageKind;
  /** Prompt yang diteruskan ke peserta. */
  prompt: string;
  status: TaskStatus;
  idempotencyKey: string;
  attempts: number;
  createdAt: string; // ISO 8601
  dispatchedAt?: string; // ISO 8601
  deadlineAt?: string; // ISO 8601, batas timeout
  /** Alasan gagal/timeout, bila ada. */
  error?: string;
}

/** Respons mentah dari provider sebelum divalidasi orchestrator. */
export interface ProviderResponse {
  taskId: string;
  participantId: string;
  body: string;
  kind: MessageKind;
  receivedAt: string; // ISO 8601
  /** Referensi eksternal, mis. URL obrolan ChatGPT/Gemini. */
  externalRef?: string;
}
