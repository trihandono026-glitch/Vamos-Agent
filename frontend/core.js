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


  /* --- P6.2 GM Control Center: port browser P5 dispatch ---
   * SATU sumber state: Panel GM membuat tugas lewat layer ini ke koleksi
   * yang sama dengan orkestrasi diskusi (runs/tasks/responses/events)
   * + assignments/relayValidated/relayRejected. Tidak ada state broadcast
   * UI kedua: broadcast lama dimigrasi sekali ke assignment/task, lalu
   * koleksi broadcasts dikosongkan. Relay manual GM, bukan API/real-time;
   * sesi akun lain tidak tertampung di web statis ini. */
  const ACCOUNT_DEFS = [
    ["akun-a", "A", "Muse Account A", "#d4af5f"],
    ["akun-b", "B", "Muse Account B", "#2dd4bf"],
    ["akun-c", "C", "Muse Account C", "#7dd3fc"],
    ["akun-d", "D", "Muse Account D", "#c4b5fd"],
  ];
  const ACCOUNT_STATUSES = ["belum_ditentukan", "antre_broadcast", "berjalan", "menunggu_awang", "selesai"];
  const BROADCAST_STATUSES = ["antre_relay_gm", "diteruskan", "selesai"]; // label turunan status tugas
  const labelOf = (accountId) => accountId.slice(-1).toUpperCase();
  const participantIdFor = (label) => "account-" + label;
  /* --- Jaringan per akun: konfigurasi proxy, BUKAN tunnel ---
   * Web statis tidak bisa menjalankan VPN/proxy. Modul ini hanya
   * menyimpan + memvalidasi konfigurasi per akun untuk dipakai aplikasi
   * Android nanti (ProxyController AndroidX WebKit). Status tidak pernah
   * "connected" hanya karena konfigurasi terisi: connected butuh bukti
   * runtime Android (tunnel/proxy benar-benar diterapkan + IP keluar
   * terverifikasi). Password proxy tidak pernah diterima/disimpan.
   * Rencana aktivasi: docs/NETWORK-ACTIVATION.md. */
  const PROXY_TYPES = ["none", "http", "https", "socks"];
  const PROXY_DEFAULT_PORTS = { http: 80, https: 443, socks: 1080 };
  const NETWORK_STATUSES = ["not_configured", "configured_not_connected"];
  /* Opsi aktivasi sah tanpa modal (riset 13 Des 2026). Tidak ada proxy
     publik acak di daftar ini dan tidak akan ditambahkan. */
  const NETWORK_ACTIVATION_OPTIONS = [
    { id: "cloudflare-warp", name: "Cloudflare WARP (aplikasi 1.1.1.1 terpisah)",
      cost: "tanpa modal", perAccount: false, regionChoice: false,
      needsAwangTap: "install aplikasi resmi + izin VPN Android",
      note: "Tunnel terenkripsi untuk seluruh HP; negara IP keluar tetap negara asal, tidak bisa pilih region, bukan per akun." },
    { id: "proton-vpn-free", name: "Proton VPN Free (aplikasi terpisah)",
      cost: "tanpa modal", perAccount: false, regionChoice: false,
      needsAwangTap: "install aplikasi resmi + akun/guest + izin VPN Android",
      note: "1 perangkat; negara server dipilih acak aplikasi, tidak bisa dijanjikan region tertentu, bukan per akun." },
    { id: "wireguard-own-endpoint", name: "WireGuard endpoint sendiri",
      cost: "tanpa modal bila sudah punya server/router; server baru bisa butuh verifikasi kartu",
      perAccount: false, regionChoice: true,
      needsAwangTap: "sediakan endpoint sendiri + impor konfigurasi + izin VPN Android",
      note: "Kontrol penuh dan bisa khusus aplikasi Vamos; satu tunnel aktif pada satu waktu, ganti akun = ganti tunnel bila exit berbeda." },
    { id: "proxy-per-account", name: "Proxy per akun di dalam Vamos Android",
      cost: "tanpa modal bila proxy milik sendiri/sah sudah ada",
      perAccount: true, regionChoice: true,
      needsAwangTap: "sediakan host/port proxy sah milik sendiri per akun",
      note: "ProxyController Android berlaku se-proses: proxy diganti saat akun dibuka, bukan empat proxy aktif bersamaan." },
  ];
  function defaultAccountNetwork() {
    return { mode: "direct", proxyType: "none", host: "", port: null,
      username: "", regionLabel: "", status: "not_configured", updatedAt: nowISO() };
  }
  function isValidProxyHost(host) {
    if (typeof host !== "string" || !host || host.length > 253) return false;
    if (/[\s/@:?#[\]\\]/.test(host.replace(/^\[|\]$/g, "")) && !/^\[[0-9a-fA-F:]+\]$/.test(host))
      return false;
    if (/^\[[0-9a-fA-F:]+\]$/.test(host)) return host.includes(":");
    if (/^\d+\.\d+\.\d+\.\d+$/.test(host))
      return host.split(".").every((o) => Number(o) <= 255 && String(Number(o)) === o.replace(/^0+(?=\d)/, ""));
    return /^(?=.{1,253}$)[a-zA-Z0-9](?:[a-zA-Z0-9-]{0,61}[a-zA-Z0-9])?(?:\.[a-zA-Z0-9](?:[a-zA-Z0-9-]{0,61}[a-zA-Z0-9])?)+$/.test(host) ||
      /^[a-zA-Z0-9](?:[a-zA-Z0-9-]{0,61}[a-zA-Z0-9])?$/.test(host);
  }
  /* Validasi + normalisasi konfigurasi proxy. Melempar Error bila tidak
     valid; tidak mengubah input. Password/kredensial ditolak mentah. */
  function validateProxyConfig(input) {
    if (!input || typeof input !== "object" || Array.isArray(input))
      throw new Error("Konfigurasi proxy harus objek");
    for (const k of Object.keys(input))
      if (/^(password|passwd|secret|token|accessToken|refreshToken|sessionToken|apiKey|authorization|credential|credentials|privateKey)$/i.test(k))
        throw new Error("Kredensial proxy tidak boleh disimpan: " + k);
    const proxyType = String(input.proxyType || "none").toLowerCase();
    if (!PROXY_TYPES.includes(proxyType))
      throw new Error("Jenis proxy tidak dikenal: " + proxyType);
    const username = String(input.username || "").trim();
    if (username && /[\s:@/]/.test(username))
      throw new Error("Username proxy tidak valid");
    const regionLabel = String(input.regionLabel || "").trim().slice(0, 60);
    if (proxyType === "none") {
      if (String(input.host || "").trim() || input.port)
        throw new Error("Proxy nonaktif tidak boleh punya host/port");
      return { mode: "direct", proxyType, host: "", port: null, username: "",
        regionLabel, status: "not_configured", updatedAt: nowISO() };
    }
    const host = String(input.host || "").trim().toLowerCase();
    if (!isValidProxyHost(host))
      throw new Error("Host proxy tidak valid (tanpa skema, path, atau kredensial): " + host);
    let port = input.port === undefined || input.port === null || input.port === ""
      ? PROXY_DEFAULT_PORTS[proxyType] : Number(input.port);
    if (!Number.isInteger(port) || port < 1 || port > 65535)
      throw new Error("Port proxy harus bilangan 1-65535");
    return { mode: "proxy", proxyType, host, port, username, regionLabel,
      status: "configured_not_connected", updatedAt: nowISO() };
  }
  function findAccount(state, accountId) {
    ensureAccounts(state);
    const acc = state.accounts.find((a) => a.id === accountId || a.label === accountId);
    if (!acc) throw new Error("Akun tidak dikenal: " + accountId);
    return acc;
  }
  /* Simpan konfigurasi proxy satu akun (atomik: validasi dulu).
     Status hasil selalu configured_not_connected / not_configured. */
  function setAccountNetwork(state, accountId, input) {
    const acc = findAccount(state, accountId);
    acc.network = validateProxyConfig(input);
    acc.updatedAt = acc.network.updatedAt;
    return clone(acc.network);
  }
  function clearAccountNetwork(state, accountId) {
    return setAccountNetwork(state, accountId, { proxyType: "none" });
  }
  /* Aturan proxy siap pakai ProxyConfig.Builder.addProxyRule di Android.
     Tanpa username/password: format aturan Android tidak membawa auth,
     jadi proxy yang wajib auth belum didukung jalur ini. */
  function proxyRuleForAccount(state, accountId) {
    const acc = findAccount(state, accountId);
    const net = acc.network || defaultAccountNetwork();
    return { accountId: acc.id, label: acc.label, status: net.status,
      proxyUrl: net.mode === "proxy" ? net.proxyType + "://" + net.host + ":" + net.port : null,
      applyScope: "process_wide_switch_on_open",
      authSupported: false,
      note: net.mode === "proxy"
        ? "Terkonfigurasi, belum terhubung. Android menerapkan proxy se-proses saat akun ini dibuka."
        : "Langsung tanpa proxy." };
  }
  function accountNetworkSummary(state) {
    ensureAccounts(state);
    return state.accounts.map((a) => {
      const net = a.network || defaultAccountNetwork();
      return { id: a.id, label: a.label, mode: net.mode, proxyType: net.proxyType,
        host: net.host, port: net.port, regionLabel: net.regionLabel, status: net.status };
    });
  }
  function defaultAccounts() {
    return ACCOUNT_DEFS.map(([id, label, name, color]) => ({
      id, label, name, color, task: "", status: "belum_ditentukan",
      network: defaultAccountNetwork(), updatedAt: nowISO(),
    }));
  }
  function defaultGm() {
    return { name: "Muse GM", awangOnline: true,
      note: "Awang menentukan tugas A/B/C/D; GM broadcast dan handle antrean saat Awang off.",
      updatedAt: nowISO() };
  }
  function ensureAccounts(state) {
    if (!Array.isArray(state.accounts)) state.accounts = [];
    for (const def of defaultAccounts())
      if (!state.accounts.some((a) => a.id === def.id)) state.accounts.push(def);
    state.accounts.sort((a, b) => a.label.localeCompare(b.label));
    for (const acc of state.accounts) {
      if (!acc.network || typeof acc.network !== "object") acc.network = defaultAccountNetwork();
      else {
        // Status jaringan tidak pernah dipercaya dari data tersimpan:
        // "connected" tanpa bukti runtime diturunkan jadi jujur.
        const prevUpdatedAt = acc.network.updatedAt;
        try { acc.network = validateProxyConfig(acc.network);
          if (typeof prevUpdatedAt === "string") acc.network.updatedAt = prevUpdatedAt; }
        catch (e) { acc.network = defaultAccountNetwork(); }
      }
    }
    if (!Array.isArray(state.broadcasts)) state.broadcasts = [];
    if (!Array.isArray(state.assignments)) state.assignments = [];
    if (!Array.isArray(state.relayValidated)) state.relayValidated = [];
    if (!Array.isArray(state.relayRejected)) state.relayRejected = [];
    if (!state.gm || typeof state.gm !== "object") state.gm = defaultGm();
    migrateLegacyBroadcasts(state);
    return state;
  }
  /* Broadcast UI lama -> assignment/task orkestrasi (sekali, idempoten
     via clientRequestId legacy:<id>). "selesai" lama tanpa respons
     tervalidasi TIDAK diklaim received: jadi cancelled + catatan jujur,
     pesan riwayatnya tetap ada. */
  function migrateLegacyBroadcasts(state) {
    if (!state.broadcasts.length) return;
    const legacy = state.broadcasts;
    state.broadcasts = [];
    for (const b of legacy) {
      if (state.assignments.some((a) => a.clientRequestId === "legacy:" + b.id)) continue;
      const labels = (b.accountIds || []).map(labelOf);
      const { run, assignments } = assignGmSync(state, {
        clientRequestId: "legacy:" + b.id, objective: b.message,
        instruction: b.message, expectedOutput: "Respons akun ke GM",
        completionCriteria: ["Respons tervalidasi relay inbox"],
        accounts: labels.map((accountId) => ({ accountId })),
      }, false);
      for (const a of assignments) {
        const task = state.tasks.find((t) => t.id === a.taskId);
        if (b.status === "diteruskan") {
          task.status = "dispatched"; task.dispatchedAt = b.updatedAt || b.createdAt;
          task.attempts = 1;
        } else if (b.status === "selesai") {
          task.status = "cancelled";
          task.error = "Legacy broadcast ditandai selesai di UI lama tanpa respons tervalidasi";
        }
      }
      refreshGmRun(state, run.id);
    }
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
  function gmEvent(state, runId, type, taskId, participantId, detail) {
    state.events.push({ id: nextId("evt"), type, runId, taskId, participantId, detail, at: nowISO() });
  }
  function refreshGmRun(state, runId) {
    const run = state.runs.find((r) => r.id === runId);
    if (!run || run.status === "cancelled") return;
    const tasks = state.tasks.filter((t) => t.runId === runId);
    let status;
    if (tasks.length && tasks.every((t) => ["received", "failed", "cancelled"].includes(t.status))) {
      const received = tasks.filter((t) => t.status === "received").length;
      status = received === 0 ? "failed" : received < tasks.length ? "partial" : "completed";
    } else if (tasks.some((t) => t.status === "pending_relay")) status = "waiting_for_relay";
    else status = "running";
    if (status !== run.status) {
      const from = run.status;
      run.status = status; run.updatedAt = nowISO();
      state.events.push({ id: nextId("evt"), type: "run_status_changed", runId, from, to: status, at: nowISO() });
    }
  }
  function assignGmSync(state, input, addMessage = true) {
    ensureAccounts(state);
    if (!input.clientRequestId || !String(input.clientRequestId).trim())
      throw new Error("clientRequestId wajib ada");
    for (const f of ["objective", "instruction", "expectedOutput"])
      if (!input[f] || !String(input[f]).trim()) throw new Error(f + " wajib diisi");
    if (!Array.isArray(input.completionCriteria) || !input.completionCriteria.length ||
        input.completionCriteria.some((c) => !String(c).trim()))
      throw new Error("completionCriteria wajib ada dan tidak kosong");
    if (!Array.isArray(input.accounts) || !input.accounts.length)
      throw new Error("Minimal satu akun tujuan");
    const labels = input.accounts.map((a) =>
      typeof a === "string" ? a : a.accountId);
    if (new Set(labels).size !== labels.length) throw new Error("Akun tujuan duplikat ditolak");
    for (const l of labels)
      if (!["A", "B", "C", "D"].includes(l)) throw new Error("Akun tidak dikenal: " + l);
    const existing = state.assignments.filter((a) => a.clientRequestId === input.clientRequestId);
    if (existing.length)
      return { run: clone(state.runs.find((r) => r.id === existing[0].runId)),
        assignments: clone(existing), duplicate: true };
    const at = nowISO();
    const run = { id: nextId("run"), channelId: input.channelId || "gm-dispatch",
      topic: String(input.objective).trim(), status: "waiting_for_relay",
      participantIds: labels.map(participantIdFor), round: 1, createdAt: at, updatedAt: at };
    state.runs.push(run);
    gmEvent(state, run.id, "run_created", undefined, undefined, run.topic);
    const assignments = labels.map((label, i) => {
      const instruction = String((input.accounts[i] && input.accounts[i].instruction) ||
        input.instruction).trim();
      const task = { id: nextId("task"), runId: run.id, channelId: run.channelId,
        participantId: participantIdFor(label), round: 1, kind: "analysis",
        prompt: ["Tujuan: " + run.topic, "Instruksi untuk akun " + label + ": " + instruction,
          "Output yang diharapkan: " + String(input.expectedOutput).trim(),
          "Kriteria selesai: " + input.completionCriteria.map((c) => String(c).trim()).join("; ")].join("\n"),
        status: "pending_relay", idempotencyKey: input.clientRequestId + ":" + label,
        attempts: 0, createdAt: at };
      state.tasks.push(task);
      gmEvent(state, run.id, "task_created", task.id, task.participantId);
      const assignment = { id: nextId("assign"), clientRequestId: input.clientRequestId,
        runId: run.id, taskId: task.id, accountId: label,
        participantId: task.participantId, registryTaskId: "frontend-" + task.id,
        objective: run.topic, instruction,
        expectedOutput: String(input.expectedOutput).trim(),
        completionCriteria: input.completionCriteria.map((c) => String(c).trim()),
        createdAt: at };
      state.assignments.push(assignment);
      const acc = state.accounts.find((a) => a.label === label);
      if (acc && (acc.status === "belum_ditentukan" || acc.status === "selesai")) {
        acc.status = "antre_broadcast"; acc.updatedAt = at;
      }
      return assignment;
    });
    if (addMessage) state.messages.push({ id: nextId("msg"), channel: "Vamos Agent",
      who: "Muse GM", to: labels.map((l) => "Akun " + l).join(", "),
      text: run.topic + " — " + String(input.instruction).trim(), at,
      status: "broadcast · antre relay GM", runId: run.id });
    return { run: clone(run), assignments: clone(assignments), duplicate: false };
  }
  const dispatchStage = (status, validated) =>
    status === "pending_relay" ? "queued" : status === "received" && validated ? "validated" : status;

  /* Layer orkestrasi GM browser: port P5 di atas state yang sama. */
  class GmDispatchLayer {
    constructor(state, adapter, policy) {
      this.state = ensureAccounts(state);
      this.adapter = adapter || new ManualRelayAdapter();
      this.policy = policy || DEFAULT_POLICY;
    }
    async assign(input) { return assignGmSync(this.state, input); }
    queue(runId) {
      return this.state.assignments
        .filter((a) => !runId || a.runId === runId)
        .map((a) => {
          const task = this.state.tasks.find((t) => t.id === a.taskId);
          return task && { accountId: a.accountId, taskId: a.taskId, runId: a.runId,
            assignmentId: a.id, status: task.status,
            stage: dispatchStage(task.status,
              this.state.relayValidated.some((v) => v.taskId === a.taskId)),
            attempts: task.attempts, createdAt: task.createdAt,
            dispatchedAt: task.dispatchedAt, deadlineAt: task.deadlineAt, error: task.error };
        }).filter(Boolean)
        .sort((x, y) => x.createdAt.localeCompare(y.createdAt));
    }
    async dispatchQueue(runId) {
      for (const entry of this.queue(runId)) {
        if (entry.status !== "pending_relay") continue;
        const task = this.state.tasks.find((t) => t.id === entry.taskId);
        try {
          const result = await this.adapter.dispatch(clone(task));
          task.attempts += 1;
          if (result.ok) {
            task.dispatchedAt = result.dispatchedAt;
            task.deadlineAt = new Date(Date.now() + this.policy.responseTimeoutMs).toISOString();
            this._transition(task, "dispatched");
          } else if (!result.retryable || task.attempts >= this.policy.maxAttempts) {
            this._transition(task, "failed", result.error);
          } else task.error = result.error;
        } catch (err) {
          task.attempts += 1;
          const message = err instanceof Error ? err.message : String(err);
          if (task.attempts >= this.policy.maxAttempts) this._transition(task, "failed", message);
          else task.error = message;
        }
        refreshGmRun(this.state, task.runId);
      }
      return this.queue(runId);
    }
    async cancelTask(taskId) {
      const task = this.state.tasks.find((t) => t.id === taskId);
      if (!task) throw new Error("Tugas tidak ditemukan: " + taskId);
      this._transition(task, "cancelled", "Dibatalkan GM"); // riwayat tetap ada
      refreshGmRun(this.state, task.runId);
    }
    async sweepTimeouts(runId, at) {
      at = at || new Date();
      let count = 0;
      for (const entry of this.queue(runId))
        if (entry.status === "dispatched" && entry.deadlineAt &&
            new Date(entry.deadlineAt) < at) {
          this._transition(this.state.tasks.find((t) => t.id === entry.taskId),
            "timeout", "Melewati deadline respons");
          count += 1; refreshGmRun(this.state, entry.runId);
        }
      return count;
    }
    /* Relay inbox validator P5: akun salah/duplikat/terlambat/dibatalkan. */
    async submitResponse(sub) {
      const base = { taskId: sub.taskId, accountId: sub.accountId };
      const task = this.state.tasks.find((t) => t.id === sub.taskId);
      const assignment = this.state.assignments.find((a) => a.taskId === sub.taskId);
      if (!task || !assignment)
        return { ...base, outcome: "rejected_unknown_task", detail: "Tugas tidak dikenal inbox" };
      const withRun = { ...base, runId: task.runId, status: task.status };
      if (sub.accountId !== assignment.accountId) {
        gmEvent(this.state, task.runId, "response_rejected", task.id,
          participantIdFor(sub.accountId), "Respons akun lain");
        return { ...withRun, outcome: "rejected_wrong_account",
          detail: "Tugas milik akun " + assignment.accountId + ", respons dari akun " + sub.accountId };
      }
      if (!sub.body || !sub.body.trim())
        return { ...withRun, outcome: "rejected_empty", detail: "Respons kosong ditolak" };
      if (task.status === "received") {
        const first = this.state.relayValidated.find((v) => v.taskId === task.id);
        if (first && first.body === sub.body) {
          gmEvent(this.state, task.runId, "duplicate_ignored", task.id, task.participantId);
          return { ...withRun, outcome: "duplicate", detail: "Respons sama sudah tercatat" };
        }
        this._recordRejected(task, sub, "duplicate_conflict");
        return { ...withRun, outcome: "duplicate_conflict",
          detail: "Tugas sudah validated dengan isi berbeda; respons pertama dipertahankan" };
      }
      if (task.status === "pending_relay")
        return { ...withRun, outcome: "rejected_not_dispatched",
          detail: "Tugas belum diteruskan GM; respons tidak boleh mendahului dispatch" };
      if (["timeout", "cancelled", "failed"].includes(task.status)) {
        const outcome = task.status === "timeout" ? "late_timeout"
          : task.status === "cancelled" ? "rejected_cancelled" : "rejected_failed";
        this._recordRejected(task, sub, outcome);
        gmEvent(this.state, task.runId, "response_rejected", task.id, task.participantId,
          "Respons " + outcome + " dicatat, tidak divalidasi");
        return { ...withRun, outcome,
          detail: "Tugas berstatus " + task.status + "; respons dicatat untuk audit" };
      }
      const response = { taskId: task.id, participantId: task.participantId,
        body: sub.body, kind: "analysis",
        receivedAt: sub.receivedAt || nowISO(), externalRef: sub.externalRef };
      if (this.state.responses.some((r) => r.taskId === task.id))
        throw new Error("Respons duplikat ditolak untuk tugas " + task.id);
      this.state.responses.push(response);
      this.state.relayValidated.push(clone(sub));
      this._transition(task, "received");
      gmEvent(this.state, task.runId, "response_received", task.id, task.participantId);
      refreshGmRun(this.state, task.runId);
      return { ...base, runId: task.runId, status: "received",
        outcome: "validated", detail: "Respons diterima dan tervalidasi" };
    }
    combinedReport(runId) {
      const run = this.state.runs.find((r) => r.id === runId);
      if (!run) throw new Error("Run tidak ditemukan: " + runId);
      const accounts = this.state.assignments.filter((a) => a.runId === runId)
        .map((a) => {
          const task = this.state.tasks.find((t) => t.id === a.taskId);
          const sub = this.state.relayValidated.find((v) => v.taskId === a.taskId);
          return { accountId: a.accountId, assignmentId: a.id, taskId: a.taskId,
            status: task.status, stage: dispatchStage(task.status, Boolean(sub)),
            objective: a.objective, response: sub && sub.body,
            position: sub && sub.position, disagreement: sub && sub.disagreement,
            error: task.error };
        }).sort((x, y) => x.accountId.localeCompare(y.accountId));
      const disagreements = [];
      for (const acc of accounts)
        if (acc.disagreement) disagreements.push("Akun " + acc.accountId + ": " + acc.disagreement);
      const positions = accounts.filter((a) => a.position);
      if (new Set(positions.map((a) => a.position.trim().toLowerCase())).size > 1)
        for (const acc of positions)
          disagreements.push("Posisi akun " + acc.accountId + ": " + acc.position);
      return { runId, objective: run.topic, runStatus: run.status, accounts,
        validatedCount: accounts.filter((a) => a.stage === "validated").length,
        pendingCount: accounts.filter((a) =>
          ["pending_relay", "dispatched", "timeout"].includes(a.status)).length,
        failedCount: accounts.filter((a) =>
          ["failed", "cancelled"].includes(a.status)).length,
        disagreements,
        rejectedResponses: clone(this.state.relayRejected.filter((r) => r.runId === runId)),
        generatedAt: nowISO() };
    }
    /* Laporan gabungan semua run GM dari state yang sama (Panel GM). */
    gmReport() {
      const runIds = [...new Set(this.state.assignments.map((a) => a.runId))];
      const reports = runIds.map((id) => this.combinedReport(id));
      return { reports,
        validatedCount: reports.reduce((n, r) => n + r.validatedCount, 0),
        pendingCount: reports.reduce((n, r) => n + r.pendingCount, 0),
        failedCount: reports.reduce((n, r) => n + r.failedCount, 0),
        disagreements: reports.flatMap((r) => r.disagreements) };
    }
    _recordRejected(task, sub, outcome) {
      this.state.relayRejected.push({ taskId: task.id, runId: task.runId,
        accountId: sub.accountId, body: sub.body, outcome, at: sub.receivedAt || nowISO() });
    }
    _transition(task, to, error) {
      assertTransition(task.status, to);
      const from = task.status;
      task.status = to; if (error) task.error = error;
      this.state.events.push({ id: nextId("evt"), type: "task_status_changed",
        runId: task.runId, taskId: task.id, participantId: task.participantId,
        from, to, detail: error, at: nowISO() });
    }
  }

  /* Broadcast Panel GM = assignment lewat layer di atas (bukan state kedua).
     Return ringkasan turunan run untuk tampilan. */
  function createBroadcast(state, input) {
    ensureAccounts(state);
    const message = String((input && input.message) || "").trim();
    if (!message) throw new Error("Broadcast kosong ditolak");
    const target = input.target || "semua";
    const labels = target === "semua" ? ["A", "B", "C", "D"]
      : [target.startsWith("akun-") ? labelOf(target) : target];
    if (labels.some((l) => !["A", "B", "C", "D"].includes(l)))
      throw new Error("Target broadcast tidak dikenal: " + target);
    const { run, assignments } = assignGmSync(state, {
      clientRequestId: input.clientRequestId || nextId("bc"),
      objective: input.objective || message, instruction: message,
      expectedOutput: input.expectedOutput || "Respons akun ke GM",
      completionCriteria: input.completionCriteria || ["Respons tervalidasi relay inbox"],
      accounts: labels.map((accountId) => ({ accountId })),
    });
    return { id: run.id, runId: run.id, target,
      accountIds: assignments.map((a) => "akun-" + a.accountId.toLowerCase()),
      message, status: "antre_relay_gm", createdAt: run.createdAt, assignments };
  }
  async function setBroadcastStatus(state, runId, status) {
    ensureAccounts(state);
    if (!BROADCAST_STATUSES.includes(status))
      throw new Error("Status broadcast tidak dikenal: " + status);
    const layer = new GmDispatchLayer(state);
    if (status === "diteruskan") await layer.dispatchQueue(runId);
    else if (status === "selesai") {
      const report = layer.combinedReport(runId);
      if (report.pendingCount) throw new Error(
        "Belum bisa selesai: " + report.pendingCount + " tugas masih pending");
    }
    return layer.combinedReport(runId);
  }
  function accountTaskSummary(state) {
    ensureAccounts(state);
    const layer = new GmDispatchLayer(state);
    return state.accounts.map((a) => {
      const queued = layer.queue().filter((q) =>
        q.accountId === a.label && q.status === "pending_relay").length;
      return { id: a.id, label: a.label, task: a.task, status: a.status,
        queuedTasks: queued, queuedBroadcasts: queued };
    });
  }

  const api = { DEFAULT_POLICY, validatePolicy, canTransition, assertTransition,
    StateOrchestrationStore, ManualRelayAdapter, DiscussionOrchestrator,
    EVIDENCE_TYPES, createEvidence, buildDecision, validateDecision,
    approveDecision, saveDecision, addEvidence, saveResponseMessage, nextId,
    ACCOUNT_DEFS, ACCOUNT_STATUSES, BROADCAST_STATUSES, defaultAccounts, defaultGm,
    ensureAccounts, setAccountTask, createBroadcast, setBroadcastStatus, accountTaskSummary,
    PROXY_TYPES, PROXY_DEFAULT_PORTS, NETWORK_STATUSES, NETWORK_ACTIVATION_OPTIONS,
    defaultAccountNetwork, isValidProxyHost, validateProxyConfig,
    setAccountNetwork, clearAccountNetwork, proxyRuleForAccount, accountNetworkSummary,
    GmDispatchLayer, dispatchStage, participantIdFor };
  if (typeof module !== "undefined" && module.exports) module.exports = api;
  global.VamosCore = api;
})(typeof window !== "undefined" ? window : globalThis);
