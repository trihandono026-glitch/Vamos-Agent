/**
 * Event orkestrasi Vamos Agent (P1) — jejak audit diskusi.
 * Spesifikasi ChatGPT, ditulis Muse, 13 Desember 2026.
 */

import type { RunStatus, TaskStatus } from "./orchestration.ts";

export type OrchestrationEventType =
  | "run_created"
  | "run_status_changed"
  | "task_created"
  | "task_status_changed"
  | "response_received"
  | "response_rejected"
  | "duplicate_ignored";

export interface OrchestrationEvent {
  id: string;
  type: OrchestrationEventType;
  runId: string;
  taskId?: string;
  participantId?: string;
  from?: RunStatus | TaskStatus;
  to?: RunStatus | TaskStatus;
  detail?: string;
  at: string; // ISO 8601
}
