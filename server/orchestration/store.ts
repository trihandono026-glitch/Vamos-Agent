/**
 * Interface penyimpanan orkestrasi (P1). Implementasi nyata menyusul:
 * saat ini data diskusi masih tersimpan di runtime Muse, belum di sini.
 * Spesifikasi ChatGPT, ditulis Muse, 13 Desember 2026.
 */

import type { OrchestrationEvent } from "../../shared/types/events.ts";
import type {
  DiscussionRun,
  ProviderResponse,
  RelayTask,
} from "../../shared/types/orchestration.ts";

export interface OrchestrationStore {
  saveRun(run: DiscussionRun): Promise<void>;
  getRun(runId: string): Promise<DiscussionRun | null>;
  saveTask(task: RelayTask): Promise<void>;
  getTask(taskId: string): Promise<RelayTask | null>;
  /** Cari tugas berdasarkan idempotencyKey (anti duplikat). */
  getTaskByIdempotencyKey(key: string): Promise<RelayTask | null>;
  listTasksByRun(runId: string): Promise<RelayTask[]>;
  saveResponse(response: ProviderResponse): Promise<void>;
  listResponsesByRun(runId: string): Promise<ProviderResponse[]>;
  appendEvent(event: OrchestrationEvent): Promise<void>;
  listEventsByRun(runId: string): Promise<OrchestrationEvent[]>;
  /** P6.1 snapshot persisten: enumerasi + ganti atomik setelah validasi. */
  listRuns(): Promise<DiscussionRun[]>;
  listTasks(): Promise<RelayTask[]>;
  listResponses(): Promise<ProviderResponse[]>;
  listEvents(): Promise<OrchestrationEvent[]>;
  replaceAll(data: {
    runs: DiscussionRun[]; tasks: RelayTask[];
    responses: ProviderResponse[]; events: OrchestrationEvent[];
  }): Promise<void>;
}

/** Implementasi in-memory untuk test dan pengembangan lokal. */
export class InMemoryOrchestrationStore implements OrchestrationStore {
  private runs = new Map<string, DiscussionRun>();
  private tasks = new Map<string, RelayTask>();
  private responses: ProviderResponse[] = [];
  private events: OrchestrationEvent[] = [];

  async saveRun(run: DiscussionRun): Promise<void> {
    this.runs.set(run.id, structuredClone(run));
  }
  async getRun(runId: string): Promise<DiscussionRun | null> {
    const r=this.runs.get(runId); return r?structuredClone(r):null;
  }
  async saveTask(task: RelayTask): Promise<void> {
    this.tasks.set(task.id, structuredClone(task));
  }
  async getTask(taskId: string): Promise<RelayTask | null> {
    const t=this.tasks.get(taskId); return t?structuredClone(t):null;
  }
  async getTaskByIdempotencyKey(key: string): Promise<RelayTask | null> {
    for (const task of this.tasks.values())
      if (task.idempotencyKey === key) return task;
    return null;
  }
  async listTasksByRun(runId: string): Promise<RelayTask[]> {
    return [...this.tasks.values()].filter((t) => t.runId === runId);
  }
  async saveResponse(response: ProviderResponse): Promise<void> {
    this.responses.push({ ...response });
  }
  async listResponsesByRun(runId: string): Promise<ProviderResponse[]> {
    const taskIds = new Set(
      (await this.listTasksByRun(runId)).map((t) => t.id),
    );
    return this.responses.filter((r) => taskIds.has(r.taskId));
  }
  async appendEvent(event: OrchestrationEvent): Promise<void> {
    this.events.push({ ...event });
  }
  async listEventsByRun(runId: string): Promise<OrchestrationEvent[]> {
    return this.events.filter((e) => e.runId === runId);
  }
  async listRuns(): Promise<DiscussionRun[]> { return structuredClone([...this.runs.values()]); }
  async listTasks(): Promise<RelayTask[]> { return structuredClone([...this.tasks.values()]); }
  async listResponses(): Promise<ProviderResponse[]> { return structuredClone(this.responses); }
  async listEvents(): Promise<OrchestrationEvent[]> { return structuredClone(this.events); }
  async replaceAll(data: {
    runs: DiscussionRun[]; tasks: RelayTask[];
    responses: ProviderResponse[]; events: OrchestrationEvent[];
  }): Promise<void> {
    const copy = structuredClone(data);
    this.runs = new Map(copy.runs.map((r) => [r.id, r]));
    this.tasks = new Map(copy.tasks.map((t) => [t.id, t]));
    this.responses = copy.responses;
    this.events = copy.events;
  }
}
