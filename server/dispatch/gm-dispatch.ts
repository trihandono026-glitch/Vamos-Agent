/**
 * P5 GM Task Dispatch & Relay Workflow (13 Desember 2026).
 *
 * Alur: Awang menentukan tugas -> Muse GM membuat assignment per akun
 * A/B/C/D (tujuan, instruksi, output, kriteria selesai) -> antrean
 * dispatch terikat accountId+taskId+runId -> GM meneruskan (relay
 * manual via browser) -> respons masuk relay inbox dan divalidasi ->
 * laporan gabungan GM mempertahankan perbedaan pendapat.
 *
 * Memakai fondasi kanonis, tanpa duplikasi:
 * - TaskStatus + state machine P1 (pending_relay tidak boleh langsung
 *   received; "queued" = pending_relay, "validated" = received lolos inbox)
 * - AccountRegistry P4.1 (antrean/riwayat terisolasi per slot,
 *   connected hanya dengan bukti respons tervalidasi)
 * - OrchestrationStore + ProviderAdapter/ManualRelayAdapter P1
 *
 * Kegagalan satu akun tidak menghentikan akun lain: dispatch dan inbox
 * diproses per tugas, error dicatat per tugas.
 */

import {
  ACCOUNT_SLOTS,
  type AccountSlotId,
} from "../../shared/types/account.ts";
import {
  dispatchStage,
  type DispatchQueueEntry,
  type GmAccountReport,
  type GmCombinedReport,
  type GmTaskAssignment,
  type RejectedRelayResponse,
  type RelayInboxResult,
  type RelayInboxSubmission,
} from "../../shared/types/dispatch.ts";
import type {
  DiscussionRun,
  ProviderResponse,
  RelayTask,
  RunStatus,
} from "../../shared/types/orchestration.ts";
import type { ProviderAdapter } from "../../shared/types/provider.ts";
import type { AccountRegistry } from "../accounts/registry.ts";
import { DEFAULT_POLICY, type OrchestrationPolicy } from "../orchestration/policy.ts";
import { assertTransition } from "../orchestration/state-machine.ts";
import type { OrchestrationStore } from "../orchestration/store.ts";
import type { GmOrchestrationSnapshot } from "../../shared/types/persistence.ts";
import { parseGmSnapshot, validateGmSnapshot } from "./persistence.ts";

let seq = 0;
function nextId(prefix: string): string {
  seq += 1;
  return `${prefix}_${Date.now().toString(36)}_${seq}`;
}
const now = () => new Date().toISOString();
export const participantIdFor = (slot: AccountSlotId) => `account-${slot}`;

export interface AssignInput {
  /** Idempotensi: request sama dikembalikan, tidak dibuat ulang. */
  clientRequestId: string;
  objective: string;
  instruction: string;
  expectedOutput: string;
  completionCriteria: string[];
  /** Akun tujuan; instruksi per akun boleh menimpa instruksi umum. */
  accounts: { accountId: AccountSlotId; instruction?: string }[];
  channelId?: string;
}

export interface AssignResult {
  run: DiscussionRun;
  assignments: GmTaskAssignment[];
  duplicate: boolean;
}

export class GmTaskDispatch {
  private registry: AccountRegistry;
  private store: OrchestrationStore;
  private adapter: ProviderAdapter;
  private policy: OrchestrationPolicy;
  private assignments = new Map<string, GmTaskAssignment>(); // assignmentId
  private byClientRequest = new Map<string, string[]>(); // clientRequestId -> assignmentIds
  private validated = new Map<string, RelayInboxSubmission>(); // taskId
  private rejected: RejectedRelayResponse[] = [];

  constructor(
    registry: AccountRegistry,
    store: OrchestrationStore,
    adapter: ProviderAdapter,
    policy: OrchestrationPolicy = DEFAULT_POLICY,
  ) {
    this.registry = registry;
    this.store = store;
    this.adapter = adapter;
    this.policy = policy;
  }

  /**
   * GM membuat assignment ke akun A/B/C/D. Satu assignment = satu run,
   * satu RelayTask (pending_relay/queued) + satu tugas antrean registry
   * per akun. Request idempotent lewat clientRequestId.
   */
  async assign(input: AssignInput): Promise<AssignResult> {
    if (!input.clientRequestId.trim()) throw new Error("clientRequestId wajib ada");
    if (!input.objective.trim() || !input.instruction.trim())
      throw new Error("objective dan instruction wajib diisi");
    if (!input.expectedOutput.trim()) throw new Error("expectedOutput wajib diisi");
    if (!input.completionCriteria.length || input.completionCriteria.some((c) => !c.trim()))
      throw new Error("completionCriteria wajib ada dan tidak kosong");
    if (!input.accounts.length) throw new Error("Minimal satu akun tujuan");
    const slots = input.accounts.map((a) => a.accountId);
    if (new Set(slots).size !== slots.length) throw new Error("Akun tujuan duplikat ditolak");
    for (const s of slots)
      if (!ACCOUNT_SLOTS.includes(s)) throw new Error(`Akun tidak dikenal: ${String(s)}`);

    const existingIds = this.byClientRequest.get(input.clientRequestId);
    if (existingIds?.length) {
      const assignments = existingIds.map((id) => this.assignments.get(id)!);
      const run = await this.mustGetRun(assignments[0].runId);
      return { run, assignments: structuredClone(assignments), duplicate: true };
    }

    const at = now();
    const run: DiscussionRun = {
      id: nextId("run"),
      channelId: input.channelId ?? "gm-dispatch",
      topic: input.objective.trim(),
      status: "waiting_for_relay",
      participantIds: slots.map(participantIdFor),
      round: 1,
      createdAt: at,
      updatedAt: at,
    };
    await this.store.saveRun(run);
    await this.event(run.id, "run_created", undefined, undefined, input.objective.trim());

    const assignments: GmTaskAssignment[] = [];
    for (const target of input.accounts) {
      const instruction = (target.instruction ?? input.instruction).trim();
      const prompt = [
        `Tujuan: ${input.objective.trim()}`,
        `Instruksi untuk akun ${target.accountId}: ${instruction}`,
        `Output yang diharapkan: ${input.expectedOutput.trim()}`,
        `Kriteria selesai: ${input.completionCriteria.map((c) => c.trim()).join("; ")}`,
      ].join("\n");
      const task: RelayTask = {
        id: nextId("task"),
        runId: run.id,
        channelId: run.channelId,
        participantId: participantIdFor(target.accountId),
        round: 1,
        kind: "analysis",
        prompt,
        status: "pending_relay", // queued di antrean GM, belum diteruskan
        idempotencyKey: `${input.clientRequestId}:${target.accountId}`,
        attempts: 0,
        createdAt: at,
      };
      await this.store.saveTask(task);
      await this.event(run.id, "task_created", task.id, task.participantId);
      const registryTask = this.registry.enqueue(
        target.accountId,
        input.objective.trim(),
        `run=${run.id} task=${task.id} | ${instruction}`,
      );
      const assignment: GmTaskAssignment = {
        id: nextId("assign"),
        clientRequestId: input.clientRequestId,
        runId: run.id,
        taskId: task.id,
        accountId: target.accountId,
        participantId: task.participantId,
        registryTaskId: registryTask.id,
        objective: input.objective.trim(),
        instruction,
        expectedOutput: input.expectedOutput.trim(),
        completionCriteria: input.completionCriteria.map((c) => c.trim()),
        createdAt: at,
      };
      this.assignments.set(assignment.id, assignment);
      assignments.push(assignment);
    }
    this.byClientRequest.set(input.clientRequestId, assignments.map((a) => a.id));
    return { run, assignments: structuredClone(assignments), duplicate: false };
  }

  /** Antrean dispatch GM, terikat accountId+taskId+runId. */
  async queue(runId?: string): Promise<DispatchQueueEntry[]> {
    const entries: DispatchQueueEntry[] = [];
    for (const a of this.assignments.values()) {
      if (runId && a.runId !== runId) continue;
      const task = await this.store.getTask(a.taskId);
      if (!task) continue;
      entries.push({
        accountId: a.accountId,
        taskId: a.taskId,
        runId: a.runId,
        assignmentId: a.id,
        status: task.status,
        stage: dispatchStage(task.status, this.validated.has(a.taskId)),
        attempts: task.attempts,
        createdAt: task.createdAt,
        dispatchedAt: task.dispatchedAt,
        deadlineAt: task.deadlineAt,
        error: task.error,
      });
    }
    return entries.sort((x, y) => x.createdAt.localeCompare(y.createdAt));
  }

  /**
   * GM meneruskan tugas queued ke akun lewat adapter relay.
   * Per tugas independen: satu akun gagal, akun lain tetap jalan.
   */
  async dispatchQueue(runId?: string): Promise<DispatchQueueEntry[]> {
    for (const entry of await this.queue(runId)) {
      if (entry.status !== "pending_relay") continue;
      const task = (await this.store.getTask(entry.taskId))!;
      const assignment = this.assignments.get(entry.assignmentId)!;
      try {
        const result = await this.adapter.dispatch(structuredClone(task));
        task.attempts += 1;
        if (result.ok) {
          task.dispatchedAt = result.dispatchedAt;
          task.deadlineAt = new Date(Date.now() + this.policy.responseTimeoutMs).toISOString();
          await this.transition(task, "dispatched");
          this.registry.setTaskStatus(assignment.accountId, assignment.registryTaskId, "running");
        } else if (!result.retryable || task.attempts >= this.policy.maxAttempts) {
          await this.transition(task, "failed", result.error);
          this.registry.setTaskStatus(assignment.accountId, assignment.registryTaskId, "waiting_owner");
        } else {
          task.error = result.error; // tetap queued, dicoba lagi nanti
          await this.store.saveTask(task);
        }
      } catch (err) {
        task.attempts += 1;
        const message = err instanceof Error ? err.message : String(err);
        if (task.attempts >= this.policy.maxAttempts) {
          await this.transition(task, "failed", message);
          this.registry.setTaskStatus(assignment.accountId, assignment.registryTaskId, "waiting_owner");
        } else {
          task.error = message;
          await this.store.saveTask(task);
        }
      }
      await this.refreshRun(task.runId);
    }
    return this.queue(runId);
  }

  /** Batalkan satu tugas (queued/dispatched). Akun lain tidak terpengaruh. */
  async cancelTask(taskId: string): Promise<void> {
    const task = await this.store.getTask(taskId);
    if (!task) throw new Error(`Tugas tidak ditemukan: ${taskId}`);
    await this.transition(task, "cancelled", "Dibatalkan GM");
    const assignment = this.assignmentForTask(taskId);
    if (assignment)
      this.registry.setTaskStatus(assignment.accountId, assignment.registryTaskId, "waiting_owner");
    await this.refreshRun(task.runId);
  }

  /** Tugas dispatched melewati deadline -> timeout (boleh antre ulang P1). */
  async sweepTimeouts(runId?: string, at = new Date()): Promise<number> {
    let count = 0;
    for (const entry of await this.queue(runId)) {
      if (entry.status !== "dispatched" || !entry.deadlineAt) continue;
      if (new Date(entry.deadlineAt) >= at) continue;
      const task = (await this.store.getTask(entry.taskId))!;
      await this.transition(task, "timeout", "Melewati deadline respons");
      count += 1;
      await this.refreshRun(task.runId);
    }
    return count;
  }

  /**
   * Relay inbox: validasi respons akun.
   * - Akun salah ditolak, tugas tidak berubah.
   * - Duplikat isi sama = idempotent; isi berbeda setelah validated
   *   ditolak, respons pertama dipertahankan.
   * - Terlambat (timeout) / dibatalkan / gagal: dicatat untuk audit,
   *   TIDAK divalidasi dan tidak mengubah status tugas.
   * - Lolos: tugas received/validated, akun connected dengan bukti,
   *   tugas registry done. Akun lain tidak terpengaruh apa pun hasilnya.
   */
  async submitResponse(sub: RelayInboxSubmission): Promise<RelayInboxResult> {
    const base = { taskId: sub.taskId, accountId: sub.accountId };
    const task = await this.store.getTask(sub.taskId);
    const assignment = this.assignmentForTask(sub.taskId);
    if (!task || !assignment)
      return { ...base, outcome: "rejected_unknown_task", detail: "Tugas tidak dikenal inbox" };
    const withRun = { ...base, runId: task.runId, status: task.status };

    if (sub.accountId !== assignment.accountId) {
      await this.event(task.runId, "response_rejected", task.id, participantIdFor(sub.accountId),
        `Respons akun ${sub.accountId} untuk tugas akun ${assignment.accountId}`);
      return { ...withRun, outcome: "rejected_wrong_account",
        detail: `Tugas milik akun ${assignment.accountId}, respons dari akun ${sub.accountId}` };
    }
    if (!sub.body.trim())
      return { ...withRun, outcome: "rejected_empty", detail: "Respons kosong ditolak" };

    if (task.status === "received") {
      const first = this.validated.get(task.id);
      if (first && first.body === sub.body) {
        await this.event(task.runId, "duplicate_ignored", task.id, task.participantId);
        return { ...withRun, outcome: "duplicate", detail: "Respons sama sudah tercatat" };
      }
      this.recordRejected(task, sub, "duplicate_conflict");
      return { ...withRun, outcome: "duplicate_conflict",
        detail: "Tugas sudah validated dengan isi berbeda; respons pertama dipertahankan" };
    }
    if (task.status === "pending_relay")
      return { ...withRun, outcome: "rejected_not_dispatched",
        detail: "Tugas belum diteruskan GM; respons tidak boleh mendahului dispatch" };
    if (task.status === "timeout" || task.status === "cancelled" || task.status === "failed") {
      const outcome = task.status === "timeout" ? "late_timeout"
        : task.status === "cancelled" ? "rejected_cancelled" : "rejected_failed";
      this.recordRejected(task, sub, outcome);
      await this.event(task.runId, "response_rejected", task.id, task.participantId,
        `Respons ${outcome} dicatat, tidak divalidasi`);
      return { ...withRun, outcome, detail: `Tugas berstatus ${task.status}; respons dicatat untuk audit` };
    }

    // dispatched -> received (state machine P1), lalu validated oleh inbox.
    const response: ProviderResponse = {
      taskId: task.id,
      participantId: task.participantId,
      body: sub.body,
      kind: "analysis",
      receivedAt: sub.receivedAt ?? now(),
      externalRef: sub.externalRef,
    };
    await this.store.saveResponse(response);
    this.validated.set(task.id, structuredClone(sub));
    await this.transition(task, "received");
    await this.event(task.runId, "response_received", task.id, task.participantId);
    this.registry.setTaskStatus(assignment.accountId, assignment.registryTaskId, "done");
    this.registry.markConnected(assignment.accountId, {
      kind: "validated_response",
      summary: `Respons assignment ${assignment.id} lolos relay inbox`,
      at: response.receivedAt,
    });
    await this.refreshRun(task.runId);
    return { ...base, runId: task.runId, status: "received",
      outcome: "validated", detail: "Respons diterima dan tervalidasi" };
  }

  /** Laporan gabungan GM; perbedaan pendapat dipertahankan apa adanya. */
  async combinedReport(runId: string): Promise<GmCombinedReport> {
    const run = await this.mustGetRun(runId);
    const accounts: GmAccountReport[] = [];
    for (const a of this.assignments.values()) {
      if (a.runId !== runId) continue;
      const task = (await this.store.getTask(a.taskId))!;
      const sub = this.validated.get(a.taskId);
      accounts.push({
        accountId: a.accountId,
        assignmentId: a.id,
        taskId: a.taskId,
        status: task.status,
        stage: dispatchStage(task.status, Boolean(sub)),
        objective: a.objective,
        response: sub?.body,
        position: sub?.position,
        disagreement: sub?.disagreement,
        error: task.error,
      });
    }
    accounts.sort((x, y) => x.accountId.localeCompare(y.accountId));

    const disagreements: string[] = [];
    for (const acc of accounts)
      if (acc.disagreement) disagreements.push(`Akun ${acc.accountId}: ${acc.disagreement}`);
    const positions = accounts.filter((a) => a.position);
    if (new Set(positions.map((a) => a.position!.trim().toLowerCase())).size > 1)
      for (const acc of positions)
        disagreements.push(`Posisi akun ${acc.accountId}: ${acc.position}`);

    return {
      runId,
      objective: run.topic,
      runStatus: run.status,
      accounts,
      validatedCount: accounts.filter((a) => a.stage === "validated").length,
      pendingCount: accounts.filter((a) =>
        ["pending_relay", "dispatched", "timeout"].includes(a.status)).length,
      failedCount: accounts.filter((a) =>
        ["failed", "cancelled"].includes(a.status)).length,
      disagreements,
      rejectedResponses: this.rejected.filter((r) => r.runId === runId),
      generatedAt: now(),
    };
  }

  /**
   * P6.1 snapshot persisten assignment/task/run/status dispatch.
   * Identitas + relasi utuh, riwayat pembatalan/penolakan ikut,
   * tanpa kredensial. Inilah yang dipulihkan setelah reload.
   */
  async snapshot(): Promise<GmOrchestrationSnapshot> {
    const snap: GmOrchestrationSnapshot = {
      app: "vamos-agent", kind: "gm-orchestration-snapshot", schemaVersion: 1,
      exportedAt: now(),
      registry: this.registry.snapshot(),
      runs: await this.store.listRuns(),
      tasks: await this.store.listTasks(),
      responses: await this.store.listResponses(),
      events: await this.store.listEvents(),
      assignments: structuredClone([...this.assignments.values()]),
      validatedResponses: structuredClone([...this.validated.values()]),
      rejectedResponses: structuredClone(this.rejected),
    };
    const v = validateGmSnapshot(snap);
    if (!v.ok) throw new Error("Snapshot internal tidak valid: " + v.errors.join("; "));
    return snap;
  }

  async exportJSON(): Promise<string> {
    return JSON.stringify(await this.snapshot(), null, 2);
  }

  /**
   * Impor/pemulihan atomik: validasi penuh dulu; snapshot corrupt atau
   * relasi rusak ditolak dan state berjalan tidak berubah sama sekali.
   * Antrean pending/dispatched pulih apa adanya (tidak diklaim terkirim),
   * tugas cancelled tetap cancelled beserta riwayat event-nya.
   */
  async restore(snapshot: GmOrchestrationSnapshot): Promise<void> {
    const v = validateGmSnapshot(snapshot);
    if (!v.ok || !v.snapshot)
      throw new Error("Snapshot tidak valid: " + v.errors.join("; "));
    const snap = v.snapshot;
    this.registry.restore(structuredClone(snap.registry));
    await this.store.replaceAll({
      runs: snap.runs, tasks: snap.tasks,
      responses: snap.responses, events: snap.events,
    });
    this.assignments = new Map(snap.assignments.map((a) => [a.id, structuredClone(a)]));
    this.byClientRequest = new Map();
    for (const a of snap.assignments) {
      const list = this.byClientRequest.get(a.clientRequestId) ?? [];
      list.push(a.id);
      this.byClientRequest.set(a.clientRequestId, list);
    }
    this.validated = new Map(snap.validatedResponses.map((r) => [r.taskId, structuredClone(r)]));
    this.rejected = structuredClone(snap.rejectedResponses);
  }

  async importJSON(jsonText: string): Promise<void> {
    await this.restore(parseGmSnapshot(jsonText));
  }

  private assignmentForTask(taskId: string): GmTaskAssignment | undefined {
    return [...this.assignments.values()].find((a) => a.taskId === taskId);
  }

  private recordRejected(
    task: RelayTask,
    sub: RelayInboxSubmission,
    outcome: RejectedRelayResponse["outcome"],
  ): void {
    this.rejected.push({
      taskId: task.id, runId: task.runId, accountId: sub.accountId,
      body: sub.body, outcome, at: sub.receivedAt ?? now(),
    });
  }

  private async transition(task: RelayTask, to: RelayTask["status"], error?: string): Promise<void> {
    assertTransition(task.status, to); // state machine kanonis P1
    const from = task.status;
    task.status = to;
    if (error) task.error = error;
    await this.store.saveTask(task);
    await this.store.appendEvent({
      id: nextId("evt"), type: "task_status_changed", runId: task.runId,
      taskId: task.id, participantId: task.participantId, from, to,
      detail: error, at: now(),
    });
  }

  private async refreshRun(runId: string): Promise<void> {
    const run = await this.mustGetRun(runId);
    if (run.status === "cancelled") return;
    const tasks = await this.store.listTasksByRun(runId);
    let status: RunStatus;
    if (tasks.every((t) => ["received", "failed", "cancelled"].includes(t.status))) {
      const received = tasks.filter((t) => t.status === "received").length;
      status = received === 0 ? "failed" : received < tasks.length ? "partial" : "completed";
    } else if (tasks.some((t) => t.status === "pending_relay")) {
      status = "waiting_for_relay";
    } else {
      status = "running"; // dispatched/timeout menunggu GM
    }
    if (status !== run.status) {
      const from = run.status;
      run.status = status;
      run.updatedAt = now();
      await this.store.saveRun(run);
      await this.store.appendEvent({
        id: nextId("evt"), type: "run_status_changed", runId,
        from, to: status, at: now(),
      });
    }
  }

  private async event(
    runId: string,
    type: "run_created" | "task_created" | "response_received" | "response_rejected" | "duplicate_ignored",
    taskId?: string,
    participantId?: string,
    detail?: string,
  ): Promise<void> {
    await this.store.appendEvent({
      id: nextId("evt"), type, runId, taskId, participantId, detail, at: now(),
    });
  }

  private async mustGetRun(runId: string): Promise<DiscussionRun> {
    const run = await this.store.getRun(runId);
    if (!run) throw new Error(`Run tidak ditemukan: ${runId}`);
    return run;
  }
}
