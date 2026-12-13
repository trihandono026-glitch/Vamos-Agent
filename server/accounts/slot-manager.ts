/**
 * Persistent Slot Manager P4.1.
 *
 * "Slot tetap hidup" yang realistis di web: identitas, tugas, antrean,
 * dan riwayat tiap slot tersimpan dan dipulihkan setelah reload —
 * BUKAN sesi login yang tetap berjalan saat browser ditutup. Sesi live
 * background adalah fase APK native (P8), tidak dijanjikan di sini.
 *
 * Penyimpanan lewat adapter: in-memory untuk test, IndexedDB/JSON di
 * frontend. GM proaktif: saat Awang off, GM membaca antrean tiap slot
 * dan melanjutkan broadcast yang menunggu.
 */

import type { AccountRegistrySnapshot, AccountSlotId } from "../../shared/types/account.ts";
import { AccountRegistry } from "./registry.ts";

export interface SlotStore {
  load(): Promise<AccountRegistrySnapshot | null>;
  save(snapshot: AccountRegistrySnapshot): Promise<void>;
}

export class InMemorySlotStore implements SlotStore {
  private data: AccountRegistrySnapshot | null = null;
  async load(): Promise<AccountRegistrySnapshot | null> {
    return this.data ? structuredClone(this.data) : null;
  }
  async save(snapshot: AccountRegistrySnapshot): Promise<void> {
    this.data = structuredClone(snapshot);
  }
}

export interface SlotSummary {
  slotId: AccountSlotId;
  displayName: string;
  assignment: string;
  connectionStatus: string;
  queuedTasks: number;
  waitingOwner: number;
}

export class SlotManager {
  readonly registry: AccountRegistry;
  private store: SlotStore;

  private constructor(registry: AccountRegistry, store: SlotStore) {
    this.registry = registry;
    this.store = store;
  }

  /** Buka slot manager: pulihkan snapshot tersimpan bila ada. */
  static async open(store: SlotStore): Promise<SlotManager> {
    const snapshot = await store.load();
    return new SlotManager(new AccountRegistry(snapshot ?? undefined), store);
  }

  /** Simpan keadaan slot sekarang (identitas/tugas/antrean/riwayat). */
  async persist(): Promise<void> {
    await this.store.save(this.registry.snapshot());
  }

  /** Ringkasan monitor markas untuk GM. */
  summary(): SlotSummary[] {
    return this.registry.list().map((acc) => ({
      slotId: acc.slotId,
      displayName: acc.displayName,
      assignment: acc.assignment,
      connectionStatus: acc.connectionStatus,
      queuedTasks: acc.queue.filter((t) => t.status === "queued").length,
      waitingOwner: acc.queue.filter((t) => t.status === "waiting_owner").length,
    }));
  }

  /**
   * GM proaktif saat Awang off: daftar tugas antre per slot yang harus
   * diteruskan GM, tanpa menunggu perintah baru. Tugas waiting_owner
   * TIDAK dijalankan — menunggu tap Awang.
   */
  gmWorkQueue(): { slotId: AccountSlotId; taskId: string; title: string }[] {
    return this.registry.list().flatMap((acc) =>
      acc.queue
        .filter((t) => t.status === "queued")
        .map((t) => ({ slotId: acc.slotId, taskId: t.id, title: t.title })),
    );
  }
}
