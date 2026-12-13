"use strict";
/* Vamos Agent — port browser logika P1/P2 (P3.2, Zero-Cost First).
 *
 * JUJUR: ini PORT JavaScript vanilla dari modul TypeScript server
 * (server/orchestration/, server/providers/relay/, server/decisions/,
 * shared/types/), BUKAN impor langsung modul TS tersebut. Kontrak dan
 * aturan disamakan: policy, state machine (pending_relay tidak boleh
 * langsung received), idempotencyKey anti-duplikat, respons peserta lain
 * ditolak, evidence -> decision deterministik, sanggahan ditampilkan,
 * keputusan pending_human sampai Awang menyetujui.
 * Bila aturan TS berubah, port ini harus diubah mengikuti (test integrasi
 * menjaga perilaku intinya). Relay tetap manual oleh Muse via browser;
 * tidak ada API, tidak ada peserta yang menjawab otomatis.
 */
(function (global) {
  let seq = 0;
  const nextId = (p) => p + "_" + Date.now().toString(36) + "_" + (++seq);
  const nowISO = () => new Date().toISOString();
  const clone = (x) => JSON.parse(JSON.stringify(x));

  /* --- P1 policy (port server/orchestration/policy.ts) --- */
  const DEFAULT_POLICY = {
    crossCritiqueRounds: 1, maxParticipants: 10, maxResponsesPerRun: 30,
    responseTimeoutMs: 10 * 60 * 1000, maxAttempts: 3,
  };
  function validatePolicy(p) {
    const e = [];
    if (p.crossCritiqueRounds < 0 || p.crossCritiqueRounds > 3) e.push("crossCritiqueRounds harus 0-3");
    if (p.maxParticipants < 1 || p.maxParticipants > 20) e.push("maxParticipants harus 1-20");
    if (p.maxResponsesPerRun < 1) e.push("maxResponsesPerRun minimal 1");
    if (p.responseTimeoutMs < 1000) e.push("responseTimeoutMs minimal 1000");
    if (p.maxAttempts < 1 || p.maxAttempts > 5) e.push("maxAttempts harus 1-5");
    return e;
  }

  /* --- P1 state machine (port server/orchestration/state-machine.ts) --- */
  const ALLOWED = {
    pending_relay: ["dispatched", "cancelled", "failed"],
    dispatched: ["received", "timeout", "failed", "cancelled"],
    received: [], timeout: ["pending_relay", "cancelled"],
    failed: ["pending_relay", "cancelled"], cancelled: [],
  };
  const canTransition = (from, to) => (ALLOWED[from] || []).includes(to);
  function assertTransition(from, to) {
    if (!canTransition(from, to))
      throw new Error("Transisi tugas tidak valid: " + from + " -> " + to);
  }

  /* Store orkestrasi di atas koleksi state frontend (runs/tasks/responses/
     events) sehingga hasil orkestrasi ikut tersimpan storage adapter.
     Respons duplikat per taskId ditolak. */
  class StateOrchestrationStore {
    constructor(state) { this.state = state; }
    async saveRun(run) { upsert(this.state.runs, run); }
    async getRun(id) { return find(this.state.runs, id); }
    async saveTask(task) { upsert(this.state.tasks, task); }
    async getTask(id) { return find(this.state.tasks, id); }
    async getTaskByIdempotencyKey(key) {
      return this.state.tasks.find((t) => t.idempotencyKey === key) || null;
    }
    async listTasksByRun(runId) { return this.state.tasks.filter((t) => t.runId === runId); }
    async saveResponse(response) {
      if (this.state.responses.some((r) => r.taskId === response.taskId))
        throw new Error("Respons duplikat ditolak untuk tugas " + response.taskId);
      this.state.responses.push(clone(response));
    }
    async listResponsesByRun(runId) {
      const ids = new Set((await this.listTasksByRun(runId)).map((t) => t.id));
      return this.state.responses.filter((r) => ids.has(r.taskId));
    }
    async appendEvent(event) { this.state.events.push(clone(event)); }
    async listEventsByRun(runId) { return this.state.events.filter((e) => e.runId === runId); }
  }
  function upsert(arr, item) {
    const i = arr.findIndex((x) => x.id === item.id);
    if (i >= 0) arr[i] = clone(item); else arr.push(clone(item));
  }
  function find(arr, id) { const x = arr.find((y) => y.id === id); return x ? clone(x) : null; }

  /* --- Manual relay adapter (port server/providers/relay/manual-relay.ts).
     available() = antrean tersedia, BUKAN sesi login provider terverifikasi. */
  class ManualRelayAdapter {
    constructor() { this.providerId = "manual-relay"; this.queue = []; this.inbox = new Map(); }
    async available() { return true; }
    async dispatch(task) {
      if (!this.queue.some((t) => t.id === task.id)) this.queue.push(clone(task));
      return { ok: true, dispatchedAt: nowISO() };
    }
    pendingQueue() { return clone(this.queue); }
    submitResponse(response) {
      this.inbox.set(response.taskId, clone(response));
      this.queue = this.queue.filter((t) => t.id !== response.taskId);
    }
    async poll(task) { return this.inbox.get(task.id) || null; }
  }

  /* --- DiscussionOrchestrator (port server/orchestration/orchestrator.ts) --- */
  class DiscussionOrchestrator {
    constructor(store, adapters, participantProvider, policy) {
      this.store = store; this.adapters = adapters;
      this.participantProvider = participantProvider;
      this.policy = policy || DEFAULT_POLICY;
      const errors = validatePolicy(this.policy);
      if (errors.length) throw new Error("Policy tidak valid: " + errors.join("; "));
    }
    async createRun(input) {
      if (!input.participantIds.length) throw new Error("Run butuh minimal 1 peserta");
      if (input.participantIds.length > this.policy.maxParticipants)
        throw new Error("Peserta melebihi batas " + this.policy.maxParticipants);
      const now = nowISO();
      const run = { id: nextId("run"), channelId: input.channelId, topic: input.topic,
        status: "queued", participantIds: [...input.participantIds], round: 1,
        createdAt: now, updatedAt: now };
      await this.store.saveRun(run);
      await this._event(run.id, "run_created");
      for (const pid of run.participantIds)
        await this.createTask(run, pid, 1, "analysis", input.prompt);
      await this._refreshRunStatus(run);
      return this.store.getRun(run.id);
    }
    async createTask(run, participantId, round, kind, prompt) {
      const idempotencyKey = [run.id, participantId, round, kind].join(":");
      const existing = await this.store.getTaskByIdempotencyKey(idempotencyKey);
      if (existing) {
        await this._event(run.id, "duplicate_ignored", existing.id, participantId);
        return existing;
      }
      const tasks = await this.store.listTasksByRun(run.id);
      if (tasks.length >= this.policy.maxResponsesPerRun)
        throw new Error("Batas respons per run (" + this.policy.maxResponsesPerRun + ") tercapai");
      const task = { id: nextId("task"), runId: run.id, channelId: run.channelId,
        participantId, round, kind, prompt, status: "pending_relay",
        idempotencyKey, attempts: 0, createdAt: nowISO() };
      await this.store.saveTask(task);
      await this._event(run.id, "task_created", task.id, participantId);
      return clone(task);
    }
    async dispatchPending(runId) {
      const run = await this._mustGetRun(runId);
      const dispatched = [];
      for (const task of await this.store.listTasksByRun(runId)) {
        if (task.status !== "pending_relay") continue;
        const adapter = this.adapters.get(this.participantProvider.get(task.participantId));
        if (!adapter) { await this._transition(task, "failed", "Adapter tidak ada untuk " + task.participantId); continue; }
        const result = await adapter.dispatch(task);
        task.attempts += 1;
        if (result.ok) {
          task.dispatchedAt = result.dispatchedAt;
          task.deadlineAt = new Date(Date.now() + this.policy.responseTimeoutMs).toISOString();
          await this._transition(task, "dispatched");
          dispatched.push(task);
        } else if (!result.retryable || task.attempts >= this.policy.maxAttempts) {
          await this._transition(task, "failed", result.error);
        } else await this.store.saveTask(task);
      }
      await this._refreshRunStatus(run);
      return dispatched;
    }
    async receiveResponse(response) {
      const task = await this.store.getTask(response.taskId);
      if (!task) throw new Error("Tugas tidak ditemukan: " + response.taskId);
      if (response.participantId !== task.participantId) {
        await this._event(task.runId, "response_rejected", task.id, response.participantId,
          "Respons peserta lain: tugas milik " + task.participantId);
        throw new Error("Respons ditolak: tugas milik " + task.participantId +
          ", respons dari " + response.participantId);
      }
      if (!response.body || !response.body.trim()) throw new Error("Respons kosong ditolak");
      assertTransition(task.status, "received"); // pending_relay -> received dilarang
      await this.store.saveResponse(response); // duplikat per taskId ditolak di store
      await this._transition(task, "received");
      await this._event(task.runId, "response_received", task.id, task.participantId);
      const run = await this._mustGetRun(task.runId);
      await this._maybeStartCrossCritique(run);
      await this._refreshRunStatus(run);
      return this.store.getTask(task.id);
    }
    async sweepTimeouts(runId, now) {
      now = now || new Date();
      let count = 0;
      for (const task of await this.store.listTasksByRun(runId))
        if (task.status === "dispatched" && task.deadlineAt && new Date(task.deadlineAt) < now) {
          await this._transition(task, "timeout", "Melewati deadline respons"); count += 1;
        }
      if (count) await this._refreshRunStatus(await this._mustGetRun(runId));
      return count;
    }
    async cancelRun(runId) {
      const run = await this._mustGetRun(runId);
      for (const task of await this.store.listTasksByRun(runId))
        if (task.status === "pending_relay" || task.status === "dispatched")
          await this._transition(task, "cancelled");
      await this._setRunStatus(run, "cancelled");
    }
    async _maybeStartCrossCritique(run) {
      const maxRound = 1 + this.policy.crossCritiqueRounds;
      if (run.round >= maxRound) return;
      const roundTasks = (await this.store.listTasksByRun(run.id)).filter((t) => t.round === run.round);
      if (!roundTasks.length || !roundTasks.every((t) => t.status === "received")) return;
      run.round += 1; run.updatedAt = nowISO();
      await this.store.saveRun(run);
      for (const pid of run.participantIds)
        await this.createTask(run, pid, run.round, "critique",
          "Kritik silang putaran " + run.round + ": tanggapi analisis peserta lain tentang \"" +
          run.topic + "\". Sebutkan kesepakatan dan perbedaan pendapat.");
    }
    async _refreshRunStatus(run) {
      const fresh = await this.store.getRun(run.id) || run;
      if (fresh.status === "cancelled") return;
      const tasks = await this.store.listTasksByRun(fresh.id);
      const maxRound = 1 + this.policy.crossCritiqueRounds;
      const finalDone = fresh.round >= maxRound &&
        tasks.filter((t) => t.round === fresh.round)
          .every((t) => ["received", "timeout", "failed", "cancelled"].includes(t.status));
      let status;
      if (finalDone && tasks.length) {
        const received = tasks.filter((t) => t.status === "received").length;
        const expected = fresh.participantIds.length * maxRound;
        status = received === 0 ? "failed" : received < expected ? "partial" : "completed";
      } else if (tasks.some((t) => t.status === "pending_relay")) status = "waiting_for_relay";
      else if (tasks.some((t) => t.status === "dispatched")) status = "running";
      else status = fresh.status;
      if (status !== fresh.status) await this._setRunStatus(fresh, status);
    }
    async _transition(task, to, error) {
      assertTransition(task.status, to);
      const from = task.status;
      task.status = to; if (error) task.error = error;
      await this.store.saveTask(task);
      await this.store.appendEvent({ id: nextId("evt"), type: "task_status_changed",
        runId: task.runId, taskId: task.id, participantId: task.participantId,
        from, to, detail: error, at: nowISO() });
    }
    async _setRunStatus(run, to) {
      const from = run.status;
      run.status = to; run.updatedAt = nowISO();
      await this.store.saveRun(run);
      await this.store.appendEvent({ id: nextId("evt"), type: "run_status_changed",
        runId: run.id, from, to, at: nowISO() });
    }
    async _event(runId, type, taskId, participantId, detail) {
      await this.store.appendEvent({ id: nextId("evt"), type, runId, taskId,
        participantId, detail, at: nowISO() });
    }
    async _mustGetRun(runId) {
      const run = await this.store.getRun(runId);
      if (!run) throw new Error("Run tidak ditemukan: " + runId);
      return run;
    }
  }

  /* --- P2 evidence + decision (port server/decisions/) --- */
  const EVIDENCE_TYPES = ["support", "objection", "assumption", "risk", "unknown"];
  function createEvidence(input) {
    if (!EVIDENCE_TYPES.includes(input.type))
      throw new Error("Evidence type tidak dikenal: " + input.type);
    if (!input.statement || !input.statement.trim()) throw new Error("Evidence kosong ditolak");
    return { id: input.id || nextId("ev"), decisionId: input.decisionId || "",
      participantId: input.participantId, type: input.type,
      statement: input.statement.trim(), source: input.source || "frontend manual",
      createdAt: input.createdAt || nowISO() };
  }
  const uniq = (xs) => [...new Set(xs.map((x) => String(x).trim()).filter(Boolean))];
  function buildDecision(input, evidence) {
    const by = (t) => evidence.filter((e) => e.type === t);
    const positions = uniq(evidence.map((e) => e.participantId)).map((pid) => ({
      participantId: pid,
      position: evidence.filter((e) => e.participantId === pid)
        .map((e) => "[" + e.type + "] " + e.statement).join("; "),
    }));
    const record = { id: input.id, channelId: input.channelId, title: input.title,
      positions,
      disagreements: uniq([...by("objection"), ...by("unknown")]
        .map((e) => e.participantId + ": " + e.statement)),
      decision: input.decision, rationale: input.rationale,
      assumptions: uniq(by("assumption").map((e) => e.statement)),
      risks: uniq(by("risk").map((e) => e.statement)),
      successMetrics: uniq(input.successMetrics || []),
      testPlan: input.testPlan, decidedBy: input.decidedBy,
      createdAt: input.createdAt || nowISO() };
    return { record, evidence: clone(evidence), approvalStatus: "pending_human" };
  }
  function validateDecision(draft) {
    const issues = [], r = draft.record;
    if (!r.title || !r.title.trim()) issues.push({ level: "error", code: "missing_title", message: "Keputusan tanpa judul tidak valid." });
    if (!r.decision || !r.decision.trim()) issues.push({ level: "error", code: "missing_decision", message: "Isi keputusan kosong." });
    if (!r.successMetrics || !r.successMetrics.length) issues.push({ level: "warning", code: "missing_metrics", message: "Belum ada metrik keberhasilan." });
    if (!r.testPlan || !r.testPlan.trim()) issues.push({ level: "warning", code: "missing_test_plan", message: "Belum ada cara pengujian." });
    if (!draft.evidence.length) issues.push({ level: "warning", code: "no_evidence", message: "Belum ada evidence peserta." });
    return { valid: !issues.some((i) => i.level === "error"), issues,
      objections: draft.evidence.filter((e) => e.type === "objection"),
      approvalStatus: draft.approvalStatus };
  }
  function approveDecision(draft, humanId, at) {
    return Object.assign(clone(draft),
      { approvalStatus: "approved", approvedBy: humanId, approvedAt: at || nowISO() });
  }
  /* Simpan keputusan ke state; id duplikat ditolak, validasi error ditolak. */
  function saveDecision(state, draft) {
    const v = validateDecision(draft);
    if (!v.valid) throw new Error("Keputusan tidak valid: " +
      v.issues.filter((i) => i.level === "error").map((i) => i.message).join("; "));
    if (state.decisions.some((d) => d.record.id === draft.record.id))
      throw new Error("Keputusan duplikat ditolak: " + draft.record.id);
    state.decisions.push(clone(draft));
    return v;
  }
  function addEvidence(state, evidence) {
    if (state.evidence.some((e) => e.id === evidence.id))
      throw new Error("Evidence duplikat ditolak: " + evidence.id);
    state.evidence.push(clone(evidence));
    return evidence;
  }
  /* Respons tervalidasi -> pesan channel (dedupe per taskId). */
  function saveResponseMessage(state, task, response, displayName) {
    if (state.messages.some((m) => m.taskId === task.id))
      throw new Error("Pesan duplikat ditolak untuk tugas " + task.id);
    const msg = { id: nextId("msg"), taskId: task.id, runId: task.runId,
      channel: task.channelId, who: displayName || task.participantId,
      text: response.body, at: response.receivedAt || nowISO(),
      status: "relay manual · diterima", kind: response.kind };
    state.messages.push(msg);
    return msg;
  }


  /* --- Model final Awang: 4 akun Muse A/B/C/D ---
   * Awang menentukan tugas tiap akun (bukan akun yang tahu dari awal),
   * Muse GM broadcast tugas ke akun tujuan/semua, Awang off GM tetap
   * handle antrean. Jujur: sesi akun lain tidak tertampung di web ini;
   * broadcast masuk antrean relay manual GM, bukan terkirim otomatis. */
  const ACCOUNT_DEFS = [
    ["akun-a", "A", "Muse Account A", "#d4af5f"],
    ["akun-b", "B", "Muse Account B", "#2dd4bf"],
    ["akun-c", "C", "Muse Account C", "#7dd3fc"],
    ["akun-d", "D", "Muse Account D", "#c4b5fd"],
  ];
  const ACCOUNT_STATUSES = ["belum_ditentukan", "antre_broadcast", "berjalan", "menunggu_awang", "selesai"];
  const BROADCAST_STATUSES = ["antre_relay_gm", "diteruskan", "selesai"];
  function defaultAccounts() {
    return ACCOUNT_DEFS.map(([id, label, name, color]) => ({
      id, label, name, color, task: "", status: "belum_ditentukan", updatedAt: nowISO(),
    }));
  }
  function defaultGm() {
    return { name: "Muse GM", awangOnline: true,
      note: "Awang menentukan tugas A/B/C/D; GM broadcast dan handle antrean saat Awang off.",
      updatedAt: nowISO() };
  }
  /* Lengkapi state lama: 4 kartu akun + panel GM selalu ada, data lama utuh. */
  function ensureAccounts(state) {
    if (!Array.isArray(state.accounts)) state.accounts = [];
    for (const def of defaultAccounts())
      if (!state.accounts.some((a) => a.id === def.id)) state.accounts.push(def);
    state.accounts.sort((a, b) => a.label.localeCompare(b.label));
    if (!Array.isArray(state.broadcasts)) state.broadcasts = [];
    if (!state.gm || typeof state.gm !== "object") state.gm = defaultGm();
    return state;
  }
  function setAccountTask(state, accountId, task, status) {
    ensureAccounts(state);
    const acc = state.accounts.find((a) => a.id === accountId);
    if (!acc) throw new Error("Akun tidak dikenal: " + accountId);
    if (status !== undefined && !ACCOUNT_STATUSES.includes(status))
      throw new Error("Status akun tidak dikenal: " + status);
    acc.task = String(task || "").trim();
    acc.status = status || (acc.task ? "antre_broadcast" : "belum_ditentukan");
    acc.updatedAt = nowISO();
    return clone(acc);
  }
  /* Broadcast GM: target "semua" atau satu akun; masuk antrean relay GM. */
  function createBroadcast(state, input) {
    ensureAccounts(state);
    const message = String((input && input.message) || "").trim();
    if (!message) throw new Error("Broadcast kosong ditolak");
    const target = input.target || "semua";
    const accountIds = target === "semua"
      ? state.accounts.map((a) => a.id)
      : [target];
    if (accountIds.some((id) => !state.accounts.some((a) => a.id === id)))
      throw new Error("Target broadcast tidak dikenal: " + target);
    const broadcast = { id: nextId("bc"), target, accountIds, message,
      status: "antre_relay_gm", createdAt: nowISO() };
    state.broadcasts.push(broadcast);
    for (const id of accountIds) {
      const acc = state.accounts.find((a) => a.id === id);
      if (acc.status === "belum_ditentukan" || acc.status === "selesai")
        acc.status = "antre_broadcast";
      acc.updatedAt = nowISO();
    }
    state.messages.push({ id: nextId("msg"), channel: "Vamos Agent", who: "Muse GM",
      to: accountIds.map((id) => "Akun " + id.slice(-1).toUpperCase()).join(", "),
      text: message, at: broadcast.createdAt, status: "broadcast · antre relay GM" });
    return clone(broadcast);
  }
  function setBroadcastStatus(state, broadcastId, status) {
    ensureAccounts(state);
    if (!BROADCAST_STATUSES.includes(status))
      throw new Error("Status broadcast tidak dikenal: " + status);
    const b = state.broadcasts.find((x) => x.id === broadcastId);
    if (!b) throw new Error("Broadcast tidak ditemukan: " + broadcastId);
    b.status = status; b.updatedAt = nowISO();
    return clone(b);
  }
  function accountTaskSummary(state) {
    ensureAccounts(state);
    return state.accounts.map((a) => ({
      id: a.id, label: a.label, task: a.task, status: a.status,
      queuedBroadcasts: state.broadcasts.filter((b) =>
        b.accountIds.includes(a.id) && b.status === "antre_relay_gm").length,
    }));
  }

  const api = { DEFAULT_POLICY, validatePolicy, canTransition, assertTransition,
    StateOrchestrationStore, ManualRelayAdapter, DiscussionOrchestrator,
    EVIDENCE_TYPES, createEvidence, buildDecision, validateDecision,
    approveDecision, saveDecision, addEvidence, saveResponseMessage, nextId,
    ACCOUNT_DEFS, ACCOUNT_STATUSES, BROADCAST_STATUSES, defaultAccounts, defaultGm,
    ensureAccounts, setAccountTask, createBroadcast, setBroadcastStatus, accountTaskSummary };
  if (typeof module !== "undefined" && module.exports) module.exports = api;
  global.VamosCore = api;
})(typeof window !== "undefined" ? window : globalThis);
