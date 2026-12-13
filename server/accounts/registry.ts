/**
 * Account Registry P4.1 — 4 slot akun Muse A/B/C/D.
 *
 * Aturan jujur:
 * - Slot baru berstatus `offline`; mengisi tugas menjadikannya
 *   `configured`, BUKAN `connected`.
 * - `connected` hanya lewat markConnected() dengan bukti nyata.
 * - Antrean dan riwayat tiap slot terpisah (isolasi akun): tugas slot A
 *   tidak pernah muncul di antrean/riwayat slot B.
 * - Tidak menyimpan password/cookie/token sesi dalam bentuk apa pun.
 */

import {
  ACCOUNT_SLOTS,
  type AccountConnectionStatus,
  type AccountHistoryEntry,
  type AccountRegistrySnapshot,
  type AccountSlotId,
  type AccountTask,
  type ConnectionEvidence,
  type MuseAccount,
} from "../../shared/types/account.ts";

let seq = 0;
function nextId(prefix: string): string {
  seq += 1;
  return `${prefix}-${Date.now().toString(36)}-${seq}`;
}

function now(): string {
  return new Date().toISOString();
}

function blankAccount(slotId: AccountSlotId): MuseAccount {
  const at = now();
  return {
    slotId,
    displayName: `Muse Account ${slotId}`,
    assignment: "",
    connectionStatus: "offline",
    queue: [],
    history: [],
    createdAt: at,
    updatedAt: at,
  };
}

export class AccountRegistry {
  private accounts = new Map<AccountSlotId, MuseAccount>();

  constructor(snapshot?: AccountRegistrySnapshot) {
    for (const slot of ACCOUNT_SLOTS) this.accounts.set(slot, blankAccount(slot));
    if (snapshot) this.restore(snapshot);
  }

  list(): MuseAccount[] {
    return ACCOUNT_SLOTS.map((s) => structuredClone(this.mustGet(s)));
  }

  get(slotId: AccountSlotId): MuseAccount {
    return structuredClone(this.mustGet(slotId));
  }

  /** Awang menentukan tugas akun. Ini konfigurasi, bukan bukti koneksi. */
  assign(slotId: AccountSlotId, assignment: string, displayName?: string): MuseAccount {
    const acc = this.mustGet(slotId);
    acc.assignment = assignment.trim();
    if (displayName?.trim()) acc.displayName = displayName.trim();
    if (acc.connectionStatus === "offline" && acc.assignment) {
      acc.connectionStatus = "configured";
    }
    this.touch(acc, "assigned", `Tugas ditentukan Awang: ${acc.assignment || "(kosong)"}`);
    return this.get(slotId);
  }

  /** Broadcast GM: tugas masuk antrean slot tujuan saja. */
  enqueue(slotId: AccountSlotId, title: string, detail = ""): AccountTask {
    const acc = this.mustGet(slotId);
    const at = now();
    const task: AccountTask = {
      id: nextId(`task-${slotId}`),
      slotId,
      title: title.trim(),
      detail: detail.trim(),
      status: "queued",
      createdAt: at,
      updatedAt: at,
    };
    if (!task.title) throw new Error("Judul tugas kosong ditolak");
    acc.queue.push(task);
    this.touch(acc, "broadcast", `Broadcast GM antre: ${task.title}`);
    return structuredClone(task);
  }

  /** Broadcast ke semua slot; tiap slot menerima salinan antreannya sendiri. */
  broadcastAll(title: string, detail = ""): AccountTask[] {
    return ACCOUNT_SLOTS.map((s) => this.enqueue(s, title, detail));
  }

  setTaskStatus(slotId: AccountSlotId, taskId: string, status: AccountTask["status"]): void {
    const acc = this.mustGet(slotId);
    const task = acc.queue.find((t) => t.id === taskId);
    if (!task) throw new Error(`Tugas ${taskId} tidak ada di slot ${slotId}`);
    task.status = status;
    task.updatedAt = now();
    this.touch(acc, "status", `Tugas "${task.title}" -> ${status}`);
  }

  /**
   * Satu-satunya jalan ke `connected`: bukti respons nyata dari akun ini.
   * Tanpa bukti, status jujur tetap configured/connecting.
   */
  markConnected(slotId: AccountSlotId, evidence: ConnectionEvidence): MuseAccount {
    if (!evidence?.kind?.trim() || !evidence?.summary?.trim()) {
      throw new Error("connected ditolak: bukti koneksi wajib ada");
    }
    const acc = this.mustGet(slotId);
    acc.connectionStatus = "connected";
    acc.lastEvidence = { ...evidence };
    this.touch(acc, "response", `Bukti koneksi (${evidence.kind}): ${evidence.summary}`);
    return this.get(slotId);
  }

  setConnectionStatus(
    slotId: AccountSlotId,
    status: Exclude<AccountConnectionStatus, "connected">,
    note = "",
  ): MuseAccount {
    const acc = this.mustGet(slotId);
    acc.connectionStatus = status;
    this.touch(acc, "status", `Status koneksi -> ${status}${note ? `: ${note}` : ""}`);
    return this.get(slotId);
  }

  snapshot(): AccountRegistrySnapshot {
    return { schemaVersion: 1, accounts: this.list(), savedAt: now() };
  }

  /**
   * Pemulihan dari snapshot. Record tidak dikenal/duplikat ditolak
   * eksplisit; `connected` tanpa bukti diturunkan ke `configured`
   * (status jujur setelah reload, sesi tidak diasumsikan hidup).
   */
  restore(snapshot: AccountRegistrySnapshot): void {
    if (snapshot?.schemaVersion !== 1 || !Array.isArray(snapshot.accounts)) {
      throw new Error("Snapshot registry tidak valid");
    }
    const seen = new Set<string>();
    for (const raw of snapshot.accounts) {
      if (!ACCOUNT_SLOTS.includes(raw.slotId)) {
        throw new Error(`Slot tidak dikenal ditolak: ${String(raw.slotId)}`);
      }
      if (seen.has(raw.slotId)) throw new Error(`Slot duplikat ditolak: ${raw.slotId}`);
      seen.add(raw.slotId);
      const acc: MuseAccount = {
        ...blankAccount(raw.slotId),
        ...structuredClone(raw),
        queue: (raw.queue ?? []).filter((t) => t.slotId === raw.slotId),
        history: (raw.history ?? []).filter((h) => h.slotId === raw.slotId),
      };
      if (acc.connectionStatus === "connected" && !acc.lastEvidence?.summary) {
        acc.connectionStatus = acc.assignment ? "configured" : "offline";
      }
      this.accounts.set(raw.slotId, acc);
    }
  }

  private mustGet(slotId: AccountSlotId): MuseAccount {
    const acc = this.accounts.get(slotId);
    if (!acc) throw new Error(`Slot tidak dikenal: ${String(slotId)}`);
    return acc;
  }

  private touch(acc: MuseAccount, kind: AccountHistoryEntry["kind"], summary: string): void {
    acc.updatedAt = now();
    acc.history.push({ id: nextId(`hist-${acc.slotId}`), slotId: acc.slotId, kind, summary, at: acc.updatedAt });
  }
}
