/**
 * P6.1 — validasi snapshot orkestrasi GM sebelum impor/pemulihan.
 * Impor gagal tidak boleh menyentuh state yang sedang berjalan:
 * pemanggil wajib memvalidasi dulu, baru mengganti state (atomik).
 * Relasi assignment<->run<->task<->registry<->respons<->event dijaga;
 * pembatalan adalah status + riwayat, bukan penghapusan record.
 */
import { ACCOUNT_SLOTS } from "../../shared/types/account.ts";
import type {
  GmOrchestrationSnapshot,
  SnapshotValidation,
} from "../../shared/types/persistence.ts";

const RUN_STATUSES = ["queued", "running", "waiting_for_relay", "completed", "partial", "failed", "cancelled"];
const TASK_STATUSES = ["pending_relay", "dispatched", "received", "timeout", "failed", "cancelled"];
const CREDENTIAL_KEY = /^(password|passwd|cookie|cookies|token|accessToken|refreshToken|sessionToken|apiKey|secret|authorization|credential|credentials)$/i;

const isObj = (x: unknown): x is Record<string, unknown> =>
  x !== null && typeof x === "object" && !Array.isArray(x);
const isStr = (x: unknown): x is string => typeof x === "string" && x.length > 0;

function findCredentialKeys(value: unknown, path: string, errors: string[]): void {
  if (Array.isArray(value)) {
    value.forEach((v, i) => findCredentialKeys(v, `${path}[${i}]`, errors));
  } else if (isObj(value)) {
    for (const [k, v] of Object.entries(value)) {
      if (CREDENTIAL_KEY.test(k)) errors.push(`kredensial dilarang di snapshot: ${path}.${k}`);
      findCredentialKeys(v, `${path}.${k}`, errors);
    }
  }
}

function collection(
  errors: string[], data: Record<string, unknown>, field: string,
  idOf: (item: Record<string, unknown>) => unknown,
): Record<string, unknown>[] {
  const raw = data[field];
  if (!Array.isArray(raw)) { errors.push(`${field} harus array`); return []; }
  const seen = new Set<string>();
  raw.forEach((item, i) => {
    if (!isObj(item)) { errors.push(`${field}[${i}] harus objek`); return; }
    const id = idOf(item);
    if (!isStr(id)) errors.push(`${field}[${i}] tanpa id valid`);
    else if (seen.has(id)) errors.push(`${field} id duplikat: ${id}`);
    else seen.add(id);
  });
  return raw.filter(isObj);
}

export function validateGmSnapshot(data: unknown): SnapshotValidation {
  const errors: string[] = [];
  if (!isObj(data)) return { ok: false, errors: ["snapshot bukan objek"], snapshot: null };
  findCredentialKeys(data, "snapshot", errors);
  if (data.app !== "vamos-agent") errors.push("app tidak dikenal: " + String(data.app));
  if (data.kind !== "gm-orchestration-snapshot") errors.push("kind snapshot tidak dikenal");
  if (data.schemaVersion !== 1) errors.push("schemaVersion tidak didukung: " + String(data.schemaVersion));

  const runs = collection(errors, data, "runs", (r) => r.id);
  const tasks = collection(errors, data, "tasks", (t) => t.id);
  const responses = collection(errors, data, "responses", (r) => r.taskId);
  const events = collection(errors, data, "events", (e) => e.id);
  const assignments = collection(errors, data, "assignments", (a) => a.id);
  const validated = collection(errors, data, "validatedResponses", (v) => v.taskId);
  const rejected = Array.isArray(data.rejectedResponses)
    ? data.rejectedResponses.filter(isObj) : [];
  if (!Array.isArray(data.rejectedResponses)) errors.push("rejectedResponses harus array");

  const registry = isObj(data.registry) ? data.registry : null;
  if (!registry || registry.schemaVersion !== 1 || !Array.isArray(registry.accounts))
    errors.push("registry snapshot tidak valid");
  const accounts = registry && Array.isArray(registry.accounts)
    ? registry.accounts.filter(isObj) : [];
  const slots = new Set<string>();
  for (const acc of accounts) {
    if (!ACCOUNT_SLOTS.includes(acc.slotId as never))
      errors.push("slot registry tidak dikenal: " + String(acc.slotId));
    else if (slots.has(acc.slotId as string)) errors.push("slot registry duplikat: " + String(acc.slotId));
    else slots.add(acc.slotId as string);
    for (const q of Array.isArray(acc.queue) ? acc.queue.filter(isObj) : [])
      if (q.slotId !== acc.slotId)
        errors.push(`tugas registry ${String(q.id)} slotId tidak cocok dengan slot ${String(acc.slotId)}`);
  }
  for (const slot of ACCOUNT_SLOTS)
    if (!slots.has(slot)) errors.push("slot registry hilang: " + slot);
  const registryTaskIds = new Map<string, string>(); // registryTaskId -> slot
  for (const acc of accounts)
    for (const q of Array.isArray(acc.queue) ? acc.queue.filter(isObj) : [])
      if (isStr(q.id)) registryTaskIds.set(q.id, acc.slotId as string);

  const runById = new Map(runs.map((r) => [r.id as string, r]));
  const taskById = new Map(tasks.map((t) => [t.id as string, t]));
  for (const run of runs)
    if (!RUN_STATUSES.includes(run.status as string))
      errors.push(`runs ${String(run.id)} status tidak dikenal: ${String(run.status)}`);
  const idem = new Set<string>();
  for (const task of tasks) {
    if (!TASK_STATUSES.includes(task.status as string))
      errors.push(`tasks ${String(task.id)} status tidak dikenal: ${String(task.status)}`);
    if (!runById.has(task.runId as string))
      errors.push(`tasks ${String(task.id)} runId tidak ditemukan: ${String(task.runId)}`);
    if (!isStr(task.idempotencyKey)) errors.push(`tasks ${String(task.id)} tanpa idempotencyKey`);
    else if (idem.has(task.idempotencyKey)) errors.push("idempotencyKey duplikat: " + task.idempotencyKey);
    else idem.add(task.idempotencyKey);
  }
  for (const resp of responses) {
    const task = taskById.get(resp.taskId as string);
    if (!task) errors.push(`responses taskId tidak ditemukan: ${String(resp.taskId)}`);
    else if (resp.participantId !== task.participantId)
      errors.push(`responses ${String(resp.taskId)} participantId tidak cocok dengan tugas`);
  }
  for (const ev of events) {
    if (!runById.has(ev.runId as string))
      errors.push(`events ${String(ev.id)} runId tidak ditemukan`);
    if (ev.taskId !== undefined && !taskById.has(ev.taskId as string))
      errors.push(`events ${String(ev.id)} taskId tidak ditemukan`);
  }
  const assignmentTasks = new Set<string>();
  for (const a of assignments) {
    if (!ACCOUNT_SLOTS.includes(a.accountId as never)) {
      errors.push(`assignments ${String(a.id)} accountId tidak dikenal`); continue;
    }
    const run = runById.get(a.runId as string);
    const task = taskById.get(a.taskId as string);
    if (!run) errors.push(`assignments ${String(a.id)} runId tidak ditemukan`);
    if (!task) errors.push(`assignments ${String(a.id)} taskId tidak ditemukan`);
    if (task && task.runId !== a.runId)
      errors.push(`assignments ${String(a.id)} task bukan milik run-nya`);
    if (task && task.participantId !== a.participantId)
      errors.push(`assignments ${String(a.id)} participantId tidak cocok dengan tugas`);
    if (a.participantId !== `account-${a.accountId as string}`)
      errors.push(`assignments ${String(a.id)} participantId bukan akun ${String(a.accountId)}`);
    if (registryTaskIds.get(a.registryTaskId as string) !== a.accountId)
      errors.push(`assignments ${String(a.id)} registryTaskId tidak ada di slot ${String(a.accountId)}`);
    if (assignmentTasks.has(a.taskId as string))
      errors.push(`assignments taskId duplikat: ${String(a.taskId)}`);
    assignmentTasks.add(a.taskId as string);
    for (const f of ["clientRequestId", "objective", "instruction", "expectedOutput"])
      if (!isStr(a[f]) || !(a[f] as string).trim())
        errors.push(`assignments ${String(a.id)}.${f} kosong`);
    if (!Array.isArray(a.completionCriteria) || !a.completionCriteria.length)
      errors.push(`assignments ${String(a.id)}.completionCriteria kosong`);
  }
  for (const v of validated) {
    const task = taskById.get(v.taskId as string);
    if (!task) errors.push(`validatedResponses taskId tidak ditemukan: ${String(v.taskId)}`);
    else if (task.status !== "received")
      errors.push(`validatedResponses ${String(v.taskId)} tugas belum received`);
    if (!responses.some((r) => r.taskId === v.taskId))
      errors.push(`validatedResponses ${String(v.taskId)} tanpa respons tersimpan`);
  }
  for (const r of rejected) {
    if (!taskById.has(r.taskId as string))
      errors.push(`rejectedResponses taskId tidak ditemukan: ${String(r.taskId)}`);
    if (!runById.has(r.runId as string))
      errors.push(`rejectedResponses runId tidak ditemukan: ${String(r.runId)}`);
  }

  if (errors.length) return { ok: false, errors, snapshot: null };
  return {
    ok: true, errors: [],
    snapshot: structuredClone(data) as unknown as GmOrchestrationSnapshot,
  };
}

export function parseGmSnapshot(jsonText: string): GmOrchestrationSnapshot {
  let data: unknown;
  try { data = JSON.parse(jsonText); }
  catch (e) {
    throw new Error("Snapshot JSON corrupt: " + (e instanceof Error ? e.message : String(e)));
  }
  const v = validateGmSnapshot(data);
  if (!v.ok || !v.snapshot) throw new Error("Snapshot tidak valid: " + v.errors.join("; "));
  return v.snapshot;
}
