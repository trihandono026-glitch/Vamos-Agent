/**
 * Kontrak P6.1 Persistent Orchestration (13 Desember 2026).
 * Snapshot assignment/task/run/status dispatch GM yang bisa diekspor,
 * diimpor tervalidasi, dan dipulihkan setelah reload tanpa mengubah
 * identitas maupun relasi. TANPA password/cookie/token/kredensial.
 */
import type { AccountRegistrySnapshot } from "./account.ts";
import type {
  GmTaskAssignment,
  RejectedRelayResponse,
  RelayInboxSubmission,
} from "./dispatch.ts";
import type { OrchestrationEvent } from "./events.ts";
import type {
  DiscussionRun,
  ProviderResponse,
  RelayTask,
} from "./orchestration.ts";

export interface GmOrchestrationSnapshot {
  app: "vamos-agent";
  kind: "gm-orchestration-snapshot";
  schemaVersion: 1;
  exportedAt: string;
  registry: AccountRegistrySnapshot;
  runs: DiscussionRun[];
  tasks: RelayTask[];
  responses: ProviderResponse[];
  events: OrchestrationEvent[];
  assignments: GmTaskAssignment[];
  /** Respons yang lolos relay inbox P5, per taskId. */
  validatedResponses: RelayInboxSubmission[];
  /** Respons terlambat/dibatalkan/konflik: riwayat audit, tidak dihapus. */
  rejectedResponses: RejectedRelayResponse[];
}

export interface SnapshotValidation {
  ok: boolean;
  errors: string[];
  snapshot: GmOrchestrationSnapshot | null;
}
