/**
 * Kontrak Account Registry Vamos Agent (P4.1, 13 Desember 2026).
 *
 * Model kerja: Awang punya 4 akun Muse (slot A/B/C/D) dan menentukan
 * tugas tiap akun; Muse GM membroadcast tugas dan menangani semuanya
 * saat Awang off. Identitas/tugas/antrean/riwayat tiap slot terpisah.
 *
 * KEAMANAN: kontrak ini TIDAK memuat password, cookie, token sesi, atau
 * kredensial apa pun. Login tiap akun tetap tap pemilik di akunnya
 * sendiri; web ini tidak menampung sesi login akun lain.
 *
 * Status jujur: `connected` hanya boleh dengan bukti koneksi nyata
 * (mis. respons tervalidasi dari akun itu), bukan karena kartu dibuat.
 */

export type AccountSlotId = "A" | "B" | "C" | "D";

export const ACCOUNT_SLOTS: readonly AccountSlotId[] = ["A", "B", "C", "D"];

export type AccountConnectionStatus =
  | "offline" // belum dibuka / tidak terhubung
  | "configured" // identitas+tugas tercatat, sesi belum terbukti
  | "connecting" // proses relay/koneksi sedang berjalan
  | "connected" // HANYA dengan bukti respons nyata dari akun ini
  | "degraded" // pernah terhubung, bukti terakhir basi/gagal sebagian
  | "error"; // koneksi/relay gagal; tidak boleh pura-pura aktif

export type AccountTaskStatus =
  | "unassigned" // Awang belum menentukan tugas
  | "queued" // tugas antre broadcast relay GM
  | "running" // sedang dikerjakan (bukti dari GM/akun)
  | "waiting_owner" // menunggu keputusan/tap Awang
  | "done";

export interface AccountTask {
  id: string;
  slotId: AccountSlotId;
  title: string;
  detail: string;
  status: AccountTaskStatus;
  createdAt: string; // ISO 8601
  updatedAt: string; // ISO 8601
}

export interface AccountHistoryEntry {
  id: string;
  slotId: AccountSlotId;
  kind: "assigned" | "broadcast" | "response" | "status" | "note";
  summary: string;
  at: string; // ISO 8601
}

/** Bukti koneksi nyata; tanpa ini status tidak boleh `connected`. */
export interface ConnectionEvidence {
  /** Jenis bukti, mis. "validated_response" | "relay_receipt". */
  kind: string;
  /** Ringkasan bukti yang bisa diaudit, tanpa kredensial. */
  summary: string;
  at: string; // ISO 8601
}

export interface MuseAccount {
  slotId: AccountSlotId;
  /** Nama tampil, mis. "Muse Account A". Bukan username login. */
  displayName: string;
  /** Project/tugas yang ditentukan Awang; kosong = belum ditentukan. */
  assignment: string;
  connectionStatus: AccountConnectionStatus;
  /** Bukti terakhir; wajib ada bila connectionStatus === "connected". */
  lastEvidence?: ConnectionEvidence;
  /** Antrean tugas slot ini saja (isolasi antar-akun). */
  queue: AccountTask[];
  /** Riwayat slot ini saja. */
  history: AccountHistoryEntry[];
  createdAt: string; // ISO 8601
  updatedAt: string; // ISO 8601
}

/** Snapshot persisten slot; inilah yang dipulihkan setelah reload. */
export interface AccountRegistrySnapshot {
  schemaVersion: 1;
  accounts: MuseAccount[];
  savedAt: string; // ISO 8601
}
