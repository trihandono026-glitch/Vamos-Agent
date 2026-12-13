/**
 * Adapter relay manual (P1): Muse meneruskan prompt ke ChatGPT/Gemini
 * lewat browser, lalu memasukkan balasannya kembali ke sini.
 * Spesifikasi ChatGPT, ditulis Muse, 13 Desember 2026.
 *
 * Jujur: available() = antrean relay tersedia, BUKAN sesi login provider
 * terverifikasi. Status peserta tidak boleh ditampilkan "terhubung"
 * hanya karena adapter ini ada.
 */

import type {
  ProviderResponse,
  RelayTask,
} from "../../../shared/types/orchestration.ts";
import type {
  DispatchResult,
  ProviderAdapter,
} from "../../../shared/types/provider.ts";

export class ManualRelayAdapter implements ProviderAdapter {
  readonly providerId = "manual-relay";
  private queue: RelayTask[] = [];
  private inbox = new Map<string, ProviderResponse>();

  async available(): Promise<boolean> {
    return true; // antrean tersedia; bukan bukti sesi login provider
  }

  async dispatch(task: RelayTask): Promise<DispatchResult> {
    if (!this.queue.some((t) => t.id === task.id)) this.queue.push(task);
    return { ok: true, dispatchedAt: new Date().toISOString() };
  }

  /** Tugas yang menunggu diteruskan Muse via browser. */
  pendingQueue(): RelayTask[] {
    return [...this.queue];
  }

  /** Muse memasukkan balasan yang dibaca dari browser. */
  submitResponse(response: ProviderResponse): void {
    this.inbox.set(response.taskId, response);
    this.queue = this.queue.filter((t) => t.id !== response.taskId);
  }

  async poll(task: RelayTask): Promise<ProviderResponse | null> {
    return this.inbox.get(task.id) ?? null;
  }
}
