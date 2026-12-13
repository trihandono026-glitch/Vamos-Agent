/**
 * Mesin status tugas relay (P1). Spesifikasi ChatGPT, ditulis Muse.
 *
 * Aturan keras: pending_relay tidak boleh langsung menjadi received.
 * Respons hanya sah setelah tugas benar-benar dispatched (diteruskan).
 */

import type { TaskStatus } from "../../shared/types/orchestration.ts";

const ALLOWED: Record<TaskStatus, TaskStatus[]> = {
  pending_relay: ["dispatched", "cancelled", "failed"],
  dispatched: ["received", "timeout", "failed", "cancelled"],
  received: [],
  timeout: ["pending_relay", "cancelled"], // boleh diantrekan ulang
  failed: ["pending_relay", "cancelled"],
  cancelled: [],
};

export function canTransition(from: TaskStatus, to: TaskStatus): boolean {
  return ALLOWED[from].includes(to);
}

export class InvalidTransitionError extends Error {
  constructor(from: TaskStatus, to: TaskStatus) {
    super(`Transisi tugas tidak valid: ${from} -> ${to}`);
    this.name = "InvalidTransitionError";
  }
}

export function assertTransition(from: TaskStatus, to: TaskStatus): void {
  if (!canTransition(from, to)) throw new InvalidTransitionError(from, to);
}

export function isTerminal(status: TaskStatus): boolean {
  return ALLOWED[status].length === 0;
}
