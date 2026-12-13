/**
 * DiscussionOrchestrator (P1): mengatur giliran peserta, kritik silang,
 * timeout, dan batas respons. Spesifikasi ChatGPT, ditulis Muse,
 * 13 Desember 2026.
 *
 * Jujur: fondasi spesifikasi. Belum terhubung ke UI Vamos Agent yang
 * berjalan di runtime Muse; belum ada provider API yang tersambung.
 * Relay ChatGPT/Gemini saat ini dilakukan Muse lewat browser.
 */

import type {
  DiscussionRun,
  ProviderResponse,
  RelayTask,
  RunStatus,
} from "../../shared/types/orchestration.ts";
import type { ProviderAdapter } from "../../shared/types/provider.ts";
import { DEFAULT_POLICY, validatePolicy, type OrchestrationPolicy } from "./policy.ts";
import { assertTransition } from "./state-machine.ts";
import type { OrchestrationStore } from "./store.ts";

let seq = 0;
function nextId(prefix: string): string {
  seq += 1;
  return `${prefix}_${Date.now().toString(36)}_${seq}`;
}

export interface CreateRunInput {
  channelId: string;
  topic: string;
  participantIds: string[];
  /** Prompt analisis independen putaran 1 untuk tiap peserta. */
  prompt: string;
}

export class DiscussionOrchestrator {
  private store: OrchestrationStore;
  private adapters: Map<string, ProviderAdapter>;
  private participantProvider: Map<string, string>;
  private policy: OrchestrationPolicy;

  constructor(
    store: OrchestrationStore,
    adapters: Map<string, ProviderAdapter>,
    participantProvider: Map<string, string>,
    policy: OrchestrationPolicy = DEFAULT_POLICY,
  ) {
    this.store = store;
    this.adapters = adapters;
    this.participantProvider = participantProvider;
    this.policy = policy;
    const errors = validatePolicy(policy);
    if (errors.length) throw new Error(`Policy tidak valid: ${errors.join("; ")}`);
  }

  async createRun(input: CreateRunInput): Promise<DiscussionRun> {
    if (input.participantIds.length === 0)
      throw new Error("Run butuh minimal 1 peserta");
    if (input.participantIds.length > this.policy.maxParticipants)
      throw new Error(`Peserta melebihi batas ${this.policy.maxParticipants}`);
    const now = new Date().toISOString();
    const run: DiscussionRun = {
      id: nextId("run"),
      channelId: input.channelId,
      topic: input.topic,
      status: "queued",
      participantIds: [...input.participantIds],
      round: 1,
      createdAt: now,
      updatedAt: now,
    };
    await this.store.saveRun(run);
    await this.event(run.id, "run_created");
    for (const participantId of run.participantIds)
      await this.createTask(run, participantId, 1, "analysis", input.prompt);
    return run;
  }

  /**
   * Buat tugas relay. idempotencyKey sama = tugas lama dikembalikan,
   * tidak dibuat duplikat.
   */
  async createTask(
    run: DiscussionRun,
    participantId: string,
    round: number,
    kind: RelayTask["kind"],
    prompt: string,
  ): Promise<RelayTask> {
    const idempotencyKey = `${run.id}:${participantId}:${round}:${kind}`;
    const existing = await this.store.getTaskByIdempotencyKey(idempotencyKey);
    if (existing) {
      await this.event(run.id, "duplicate_ignored", existing.id, participantId);
      return existing;
    }
    const tasks = await this.store.listTasksByRun(run.id);
    if (tasks.length >= this.policy.maxResponsesPerRun)
      throw new Error(`Batas respons per run (${this.policy.maxResponsesPerRun}) tercapai`);
    const task: RelayTask = {
      id: nextId("task"),
      runId: run.id,
      channelId: run.channelId,
      participantId,
      round,
      kind,
      prompt,
      status: "pending_relay",
      idempotencyKey,
      attempts: 0,
      createdAt: new Date().toISOString(),
    };
    await this.store.saveTask(task);
    await this.event(run.id, "task_created", task.id, participantId);
    return task;
  }

  /** Teruskan semua tugas pending ke adapter provider masing-masing. */
  async dispatchPending(runId: string): Promise<RelayTask[]> {
    const run = await this.mustGetRun(runId);
    const tasks = await this.store.listTasksByRun(runId);
    const dispatched: RelayTask[] = [];
    for (const task of tasks) {
      if (task.status !== "pending_relay") continue;
      const providerId = this.participantProvider.get(task.participantId);
      const adapter = providerId ? this.adapters.get(providerId) : undefined;
      if (!adapter) {
        await this.transitionTask(task, "failed", `Adapter tidak ada untuk ${task.participantId}`);
        continue;
      }
      const result = await adapter.dispatch(task);
      task.attempts += 1;
      if (result.ok) {
        task.dispatchedAt = result.dispatchedAt;
        task.deadlineAt = new Date(
          Date.now() + this.policy.responseTimeoutMs,
        ).toISOString();
        await this.transitionTask(task, "dispatched");
        dispatched.push(task);
      } else if (!result.retryable || task.attempts >= this.policy.maxAttempts) {
        await this.transitionTask(task, "failed", result.error);
      } else {
        await this.store.saveTask(task); // tetap pending_relay, coba lagi nanti
      }
    }
    await this.refreshRunStatus(run);
    return dispatched;
  }

  /**
   * Terima respons peserta. Ditolak bila: tugas tidak ada, respons dari
   * peserta lain, tugas belum dispatched (pending_relay tidak boleh
   * langsung received), atau isi kosong.
   */
  async receiveResponse(response: ProviderResponse): Promise<RelayTask> {
    const task = await this.store.getTask(response.taskId);
    if (!task) throw new Error(`Tugas tidak ditemukan: ${response.taskId}`);
    if (response.participantId !== task.participantId) {
      await this.event(task.runId, "response_rejected", task.id, response.participantId,
        `Respons peserta lain: tugas milik ${task.participantId}`);
      throw new Error(
        `Respons ditolak: tugas milik ${task.participantId}, respons dari ${response.participantId}`,
      );
    }
    if (!response.body.trim()) throw new Error("Respons kosong ditolak");
    assertTransition(task.status, "received"); // pending_relay -> received dilarang
    await this.store.saveResponse(response);
    await this.transitionTask(task, "received");
    await this.event(task.runId, "response_received", task.id, task.participantId);
    const run = await this.mustGetRun(task.runId);
    await this.maybeStartCrossCritique(run);
    await this.refreshRunStatus(run);
    return task;
  }

  /** Tandai tugas dispatched yang melewati deadline sebagai timeout. */
  async sweepTimeouts(runId: string, now = new Date()): Promise<number> {
    const tasks = await this.store.listTasksByRun(runId);
    let count = 0;
    for (const task of tasks) {
      if (task.status === "dispatched" && task.deadlineAt &&
          new Date(task.deadlineAt) < now) {
        await this.transitionTask(task, "timeout", "Melewati deadline respons");
        count += 1;
      }
    }
    if (count) await this.refreshRunStatus(await this.mustGetRun(runId));
    return count;
  }

  async cancelRun(runId: string): Promise<void> {
    const run = await this.mustGetRun(runId);
    for (const task of await this.store.listTasksByRun(runId))
      if (task.status === "pending_relay" || task.status === "dispatched")
        await this.transitionTask(task, "cancelled");
    await this.setRunStatus(run, "cancelled");
  }

  /** Setelah putaran analisis selesai, buat putaran kritik silang (maks policy). */
  private async maybeStartCrossCritique(run: DiscussionRun): Promise<void> {
    const maxRound = 1 + this.policy.crossCritiqueRounds;
    if (run.round >= maxRound) return;
    const tasks = await this.store.listTasksByRun(run.id);
    const roundTasks = tasks.filter((t) => t.round === run.round);
    const allReceived = roundTasks.every((t) => t.status === "received");
    if (!allReceived || roundTasks.length === 0) return;
    run.round += 1;
    run.updatedAt = new Date().toISOString();
    await this.store.saveRun(run);
    for (const participantId of run.participantIds)
      await this.createTask(run, participantId, run.round, "critique",
        `Kritik silang putaran ${run.round}: tanggapi analisis peserta lain tentang "${run.topic}". Sebutkan kesepakatan dan perbedaan pendapat.`);
  }

  private async refreshRunStatus(run: DiscussionRun): Promise<void> {
    if (run.status === "cancelled") return;
    const tasks = await this.store.listTasksByRun(run.id);
    const maxRound = 1 + this.policy.crossCritiqueRounds;
    const finalRoundDone = run.round >= maxRound &&
      tasks.filter((t) => t.round === run.round)
        .every((t) => ["received", "timeout", "failed", "cancelled"].includes(t.status));
    let status: RunStatus;
    if (finalRoundDone) {
      const received = tasks.filter((t) => t.status === "received").length;
      const expected = run.participantIds.length * maxRound;
      status = received === 0 ? "failed" : received < expected ? "partial" : "completed";
    } else if (tasks.some((t) => t.status === "pending_relay")) {
      status = "waiting_for_relay";
    } else if (tasks.some((t) => t.status === "dispatched")) {
      status = "running";
    } else {
      status = run.status;
    }
    if (status !== run.status) await this.setRunStatus(run, status);
  }

  private async transitionTask(
    task: RelayTask,
    to: RelayTask["status"],
    error?: string,
  ): Promise<void> {
    assertTransition(task.status, to);
    const from = task.status;
    task.status = to;
    if (error) task.error = error;
    await this.store.saveTask(task);
    await this.store.appendEvent({
      id: nextId("evt"), type: "task_status_changed", runId: task.runId,
      taskId: task.id, participantId: task.participantId, from, to,
      detail: error, at: new Date().toISOString(),
    });
  }

  private async setRunStatus(run: DiscussionRun, to: RunStatus): Promise<void> {
    const from = run.status;
    run.status = to;
    run.updatedAt = new Date().toISOString();
    await this.store.saveRun(run);
    await this.store.appendEvent({
      id: nextId("evt"), type: "run_status_changed", runId: run.id,
      from, to, at: new Date().toISOString(),
    });
  }

  private async event(
    runId: string,
    type: Parameters<OrchestrationStore["appendEvent"]>[0]["type"],
    taskId?: string,
    participantId?: string,
    detail?: string,
  ): Promise<void> {
    await this.store.appendEvent({
      id: nextId("evt"), type, runId, taskId, participantId, detail,
      at: new Date().toISOString(),
    });
  }

  private async mustGetRun(runId: string): Promise<DiscussionRun> {
    const run = await this.store.getRun(runId);
    if (!run) throw new Error(`Run tidak ditemukan: ${runId}`);
    return run;
  }
}
