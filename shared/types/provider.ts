/**
 * Kontrak adapter provider Vamos Agent (P1).
 * Spesifikasi ChatGPT, ditulis Muse, 13 Desember 2026.
 *
 * Prinsip: setiap provider punya adapter sendiri. Kalau koneksi gagal,
 * sistem tidak boleh berpura-pura peserta sudah menjawab.
 */

import type { ProviderResponse, RelayTask } from "./orchestration.ts";

export type DispatchResult =
  | { ok: true; dispatchedAt: string; externalRef?: string }
  | { ok: false; error: string; retryable: boolean };

export interface ProviderAdapter {
  /** Id provider, mis. "manual-relay" | "openai" | "gemini" | "muse". */
  readonly providerId: string;
  /**
   * Apakah adapter siap menerima tugas.
   * Untuk manual-relay: artinya antrean relay tersedia, BUKAN sesi login
   * ChatGPT/Gemini terverifikasi. Jangan tampilkan sebagai "terhubung".
   */
  available(): Promise<boolean>;
  /** Teruskan satu tugas ke provider. Tidak menunggu respons akhir. */
  dispatch(task: RelayTask): Promise<DispatchResult>;
  /**
   * Ambil respons bila sudah ada; null bila belum.
   * Adapter manual mengembalikan respons yang dimasukkan Muse setelah
   * membaca balasan di browser.
   */
  poll(task: RelayTask): Promise<ProviderResponse | null>;
}
