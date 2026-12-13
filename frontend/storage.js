"use strict";
/* Vamos Agent — storage adapter frontend (P3.1, Zero-Cost First).
 *
 * Utama: IndexedDB (schema versioning). Cadangan: localStorage.
 * Migrasi aman dari localStorage v1 ("vamos-agent-v1"): data lama TIDAK
 * dihapus sebelum hasil migrasi terverifikasi baca-balik; sesudah pun
 * salinan localStorage dipertahankan sebagai backup.
 * Impor JSON divalidasi penuh SEBELUM menimpa data; impor gagal/corrupt
 * tidak mengubah data yang ada.
 *
 * File ini jalan di browser (window.VamosStorage) dan Node (module.exports)
 * agar logika validasi/migrasi bisa diuji integration test lokal.
 * IndexedDB sendiri hanya ada di browser; di Node dipakai Memory adapter.
 */
(function (global) {
  const SCHEMA_VERSION = 3;
  const DB_NAME = "vamos-agent";
  const DB_VERSION = 3; // naikkan + tambah langkah migrasi bila skema berubah
  const STORE = "kv";
  const STATE_KEY = "state";
  const LEGACY_KEY = "vamos-agent-v1";
  const EVIDENCE_TYPES = ["support", "objection", "assumption", "risk", "unknown"];
  const TASK_STATUSES = ["pending_relay", "dispatched", "received", "timeout", "failed", "cancelled"];
  const ACCOUNT_STATUSES = ["belum_ditentukan", "antre_broadcast", "berjalan", "menunggu_awang", "selesai"];
  const BROADCAST_STATUSES = ["antre_relay_gm", "diteruskan", "selesai"];
  const ACCOUNT_IDS = ["akun-a", "akun-b", "akun-c", "akun-d"];

  const isObj = (x) => x !== null && typeof x === "object" && !Array.isArray(x);
  const clone = (x) => JSON.parse(JSON.stringify(x));

  function emptyState() {
    return {
      app: "vamos-agent", schemaVersion: SCHEMA_VERSION,
      channel: "Vamos Agent", messages: [], network: null,
      runs: [], tasks: [], responses: [], evidence: [], decisions: [], events: [],
      accounts: [], broadcasts: [], assignments: [], relayValidated: [], relayRejected: [], gm: null,
      meta: { createdAt: new Date().toISOString(), migratedFrom: null },
    };
  }

  /* Normalisasi data lama v1 {channel, messages, network} ke skema v2. */
  function migrateLegacy(data) {
    const s = emptyState();
    s.channel = typeof data.channel === "string" ? data.channel : s.channel;
    s.messages = Array.isArray(data.messages) ? clone(data.messages) : [];
    s.network = isObj(data.network) ? clone(data.network) : null;
    s.meta.migratedFrom = "localStorage-v1";
    return s;
  }

  function checkCollection(errors, data, field, idOf) {
    if (data[field] === undefined) return;
    if (!Array.isArray(data[field])) { errors.push(field + " harus array"); return; }
    const seen = new Set();
    data[field].forEach((item, i) => {
      if (!isObj(item)) { errors.push(field + "[" + i + "] harus objek"); return; }
      const id = idOf(item);
      if (typeof id !== "string" || !id) errors.push(field + "[" + i + "] tanpa id valid");
      else if (seen.has(id)) errors.push(field + " id duplikat: " + id);
      else seen.add(id);
    });
  }

  /* Validasi penuh state v2 / ekspor JSON. Mengembalikan {ok, errors, state}
     dengan state ternormalisasi (hanya bila ok). Tidak mengubah input. */
  function validateState(data) {
    const errors = [];
    if (!isObj(data)) return { ok: false, errors: ["data bukan objek"], state: null };
    if (data.app !== undefined && data.app !== "vamos-agent")
      errors.push("app tidak dikenal: " + data.app);
    if (data.schemaVersion !== undefined &&
        (!Number.isInteger(data.schemaVersion) || data.schemaVersion < 1 ||
         data.schemaVersion > SCHEMA_VERSION))
      errors.push("schemaVersion tidak didukung: " + data.schemaVersion);
    if (data.channel !== undefined && typeof data.channel !== "string")
      errors.push("channel harus string");
    if (!Array.isArray(data.messages)) errors.push("messages harus array");
    else data.messages.forEach((m, i) => {
      if (!isObj(m)) { errors.push("messages[" + i + "] harus objek"); return; }
      for (const f of ["channel", "who", "text"])
        if (typeof m[f] !== "string") errors.push("messages[" + i + "]." + f + " harus string");
    });
    if (data.network !== undefined && data.network !== null && !isObj(data.network))
      errors.push("network harus objek atau null");
    checkCollection(errors, data, "runs", (r) => r.id);
    checkCollection(errors, data, "tasks", (t) => t.id);
    checkCollection(errors, data, "responses", (r) => r.taskId);
    checkCollection(errors, data, "evidence", (e) => e.id);
    checkCollection(errors, data, "decisions", (d) => d && d.record && d.record.id);
    checkCollection(errors, data, "events", (e) => e.id);
    checkCollection(errors, data, "accounts", (a) => a.id);
    checkCollection(errors, data, "broadcasts", (b) => b.id);
    checkCollection(errors, data, "assignments", (a) => a.id);
    checkCollection(errors, data, "relayValidated", (v) => v.taskId);
    if (data.gm !== undefined && data.gm !== null && !isObj(data.gm))
      errors.push("gm harus objek atau null");
    if (Array.isArray(data.accounts)) data.accounts.forEach((a, i) => {
      if (!isObj(a)) return;
      if (a.id !== undefined && !ACCOUNT_IDS.includes(a.id))
        errors.push("accounts[" + i + "].id tidak dikenal: " + a.id);
      for (const f of ["label", "name", "task"])
        if (a[f] !== undefined && typeof a[f] !== "string")
          errors.push("accounts[" + i + "]." + f + " harus string");
      if (a.status !== undefined && !ACCOUNT_STATUSES.includes(a.status))
        errors.push("accounts[" + i + "].status tidak dikenal: " + a.status);
      // Konfigurasi proxy per akun: status jujur saja, tanpa kredensial
      // (kredensial juga ditolak pemindaian rekursif di bawah).
      if (a.network !== undefined) {
        const n = a.network;
        if (!isObj(n)) errors.push("accounts[" + i + "].network harus objek");
        else {
          if (!["none", "http", "https", "socks"].includes(n.proxyType))
            errors.push("accounts[" + i + "].network.proxyType tidak dikenal: " + n.proxyType);
          if (!["not_configured", "configured_not_connected"].includes(n.status))
            errors.push("accounts[" + i + "].network.status harus not_configured/configured_not_connected, bukan klaim terhubung");
          if (n.proxyType && n.proxyType !== "none") {
            if (typeof n.host !== "string" || !n.host || /[\s/@:?#]/.test(n.host.replace(/^\[|\]$/g, "")))
              errors.push("accounts[" + i + "].network.host tidak valid");
            if (!Number.isInteger(n.port) || n.port < 1 || n.port > 65535)
              errors.push("accounts[" + i + "].network.port harus 1-65535");
            if (n.status !== "configured_not_connected")
              errors.push("accounts[" + i + "].network proxy terisi harus configured_not_connected");
          }
        }
      }
    });
    if (Array.isArray(data.broadcasts)) data.broadcasts.forEach((b, i) => {
      if (!isObj(b)) return;
      if (typeof b.message !== "string" || !b.message.trim())
        errors.push("broadcasts[" + i + "].message kosong");
      if (b.status !== undefined && !BROADCAST_STATUSES.includes(b.status))
        errors.push("broadcasts[" + i + "].status tidak dikenal: " + b.status);
      if (!Array.isArray(b.accountIds) || !b.accountIds.length ||
          b.accountIds.some((id) => !ACCOUNT_IDS.includes(id)))
        errors.push("broadcasts[" + i + "].accountIds tidak valid");
    });
    if (Array.isArray(data.tasks)) data.tasks.forEach((t, i) => {
      if (isObj(t) && t.status !== undefined && !TASK_STATUSES.includes(t.status))
        errors.push("tasks[" + i + "].status tidak dikenal: " + t.status);
      if (isObj(t) && typeof t.idempotencyKey !== "string")
        errors.push("tasks[" + i + "] tanpa idempotencyKey");
    });
    if (Array.isArray(data.evidence)) data.evidence.forEach((e, i) => {
      if (isObj(e) && !EVIDENCE_TYPES.includes(e.type))
        errors.push("evidence[" + i + "].type tidak dikenal: " + e.type);
    });
    // P6: kredensial tidak pernah boleh ikut snapshot/impor.
    (function scan(value, path) {
      if (Array.isArray(value)) value.forEach((v, i) => scan(v, path + "[" + i + "]"));
      else if (isObj(value)) for (const [k, v] of Object.entries(value)) {
        if (/^(password|passwd|cookie|cookies|token|accessToken|refreshToken|sessionToken|apiKey|secret|authorization|credential|credentials|privateKey)$/i.test(k))
          errors.push("kredensial dilarang di data: " + path + "." + k);
        scan(v, path + "." + k);
      }
    })(data, "state");
    // P6.2 relasi assignment<->run<->task<->respons harus utuh.
    const runIds = new Set((Array.isArray(data.runs) ? data.runs : []).map((r) => r && r.id));
    const taskById = new Map((Array.isArray(data.tasks) ? data.tasks : [])
      .filter(isObj).map((t) => [t.id, t]));
    if (Array.isArray(data.tasks)) data.tasks.forEach((t, i) => {
      if (isObj(t) && !runIds.has(t.runId))
        errors.push("tasks[" + i + "].runId tidak ditemukan: " + t.runId);
    });
    if (Array.isArray(data.assignments)) data.assignments.forEach((a, i) => {
      if (!isObj(a)) return;
      if (!["A", "B", "C", "D"].includes(a.accountId))
        errors.push("assignments[" + i + "].accountId tidak dikenal: " + a.accountId);
      if (!runIds.has(a.runId)) errors.push("assignments[" + i + "].runId tidak ditemukan");
      const task = taskById.get(a.taskId);
      if (!task) errors.push("assignments[" + i + "].taskId tidak ditemukan");
      else {
        if (task.runId !== a.runId) errors.push("assignments[" + i + "] task bukan milik run-nya");
        if (task.participantId !== a.participantId)
          errors.push("assignments[" + i + "].participantId tidak cocok dengan tugas");
      }
      if (a.participantId !== "account-" + a.accountId)
        errors.push("assignments[" + i + "].participantId bukan akun " + a.accountId);
    });
    if (Array.isArray(data.relayValidated)) data.relayValidated.forEach((v, i) => {
      if (!isObj(v)) return;
      const task = taskById.get(v.taskId);
      if (!task) errors.push("relayValidated[" + i + "].taskId tidak ditemukan");
      else if (task.status !== "received")
        errors.push("relayValidated[" + i + "] tugas belum received");
    });
    if (data.relayRejected !== undefined && !Array.isArray(data.relayRejected))
      errors.push("relayRejected harus array");
    if (errors.length) return { ok: false, errors, state: null };
    const s = emptyState();
    s.channel = data.channel || s.channel;
    s.messages = clone(data.messages);
    s.network = data.network ? clone(data.network) : null;
    for (const f of ["runs", "tasks", "responses", "evidence", "decisions", "events",
                     "accounts", "broadcasts", "assignments", "relayValidated", "relayRejected"])
      s[f] = Array.isArray(data[f]) ? clone(data[f]) : [];
    s.gm = isObj(data.gm) ? clone(data.gm) : null;
    if (isObj(data.meta)) s.meta = Object.assign(s.meta, clone(data.meta));
    return { ok: true, errors: [], state: s };
  }

  /* Parse + validasi teks impor. Melempar Error; tidak menyentuh data ada. */
  function parseImport(jsonText) {
    let data;
    try { data = JSON.parse(jsonText); }
    catch (e) { throw new Error("JSON corrupt/tidak bisa dibaca: " + e.message); }
    // Format lama v1 (tanpa schemaVersion, ada messages) dimigrasi dulu.
    const candidate = isObj(data) && data.schemaVersion === undefined &&
      Array.isArray(data.messages) ? migrateLegacy(data) : data;
    const v = validateState(candidate);
    if (!v.ok) throw new Error("Impor tidak valid: " + v.errors.join("; "));
    return v.state;
  }

  function exportJSON(state) {
    const v = validateState(state);
    if (!v.ok) throw new Error("State tidak valid untuk diekspor: " + v.errors.join("; "));
    return JSON.stringify(Object.assign(v.state, { exportedAt: new Date().toISOString() }), null, 2);
  }

  /* Adapter in-memory: test Node + fallback bila IndexedDB/localStorage absen. */
  class MemoryStorageAdapter {
    constructor(initial) { this.kind = "memory"; this._state = initial ? clone(initial) : null; }
    async load() { return this._state ? clone(this._state) : null; }
    async save(state) {
      const v = validateState(state);
      if (!v.ok) throw new Error("Simpan ditolak, state tidak valid: " + v.errors.join("; "));
      this._state = v.state;
    }
    async importJSON(jsonText) {
      const next = parseImport(jsonText); // validasi dulu; gagal = data lama utuh
      await this.save(next);
      return clone(next);
    }
    async exportJSON() {
      if (!this._state) throw new Error("Belum ada data untuk diekspor");
      return exportJSON(this._state);
    }
  }

  /* Adapter localStorage (cadangan + sumber migrasi v1). */
  class LocalStorageAdapter extends MemoryStorageAdapter {
    constructor(ls, key) {
      super(); this.kind = "localStorage"; this.ls = ls; this.key = key || "vamos-agent-v2";
    }
    async load() {
      const raw = this.ls.getItem(this.key);
      if (!raw) return null;
      const v = validateState(JSON.parse(raw));
      return v.ok ? v.state : null;
    }
    async save(state) {
      await super.save(state);
      this.ls.setItem(this.key, JSON.stringify(this._state));
    }
  }

  /* Adapter IndexedDB utama (browser, skema v3 P6). Satu object store "kv";
     state utuh di kunci "state", versi skema di DB_VERSION + schemaVersion. */
  class IndexedDBStorageAdapter {
    constructor(idb) { this.kind = "indexedDB"; this.idb = idb; this._db = null; }
    _open() {
      if (this._db) return Promise.resolve(this._db);
      return new Promise((resolve, reject) => {
        const req = this.idb.open(DB_NAME, DB_VERSION);
        req.onupgradeneeded = (e) => {
          const db = e.target.result;
          // Migrasi skema: v1 belum punya store; v2 membuat "kv".
          // Langkah berikutnya ditambah per oldVersion, data lama tidak dihapus.
          if (!db.objectStoreNames.contains(STORE)) db.createObjectStore(STORE, { keyPath: "key" });
        };
        req.onsuccess = () => { this._db = req.result; resolve(this._db); };
        req.onerror = () => reject(req.error);
      });
    }
    _tx(mode, fn) {
      return this._open().then((db) => new Promise((resolve, reject) => {
        const tx = db.transaction(STORE, mode);
        const req = fn(tx.objectStore(STORE));
        tx.oncomplete = () => resolve(req && req.result);
        tx.onerror = () => reject(tx.error);
        tx.onabort = () => reject(tx.error);
      }));
    }
    async load() {
      const row = await this._tx("readonly", (s) => s.get(STATE_KEY));
      if (!row || !row.value) return null;
      const v = validateState(row.value);
      return v.ok ? v.state : null;
    }
    async save(state) {
      const v = validateState(state);
      if (!v.ok) throw new Error("Simpan ditolak, state tidak valid: " + v.errors.join("; "));
      await this._tx("readwrite", (s) => s.put({ key: STATE_KEY, value: v.state }));
    }
    async importJSON(jsonText) {
      const next = parseImport(jsonText);
      await this.save(next);
      return clone(next);
    }
    async exportJSON() {
      const state = await this.load();
      if (!state) throw new Error("Belum ada data untuk diekspor");
      return exportJSON(state);
    }
  }

  /* Migrasi aman localStorage v1 -> adapter tujuan.
     Urutan: baca lama -> migrasi+validasi -> simpan -> baca balik verifikasi.
     Data lama TIDAK dihapus (tetap backup) dan kegagalan di tengah tidak
     merusak data lama maupun data tujuan yang sudah ada. */
  async function migrateFromLocalStorage(adapter, ls) {
    const existing = await adapter.load();
    if (existing) return { migrated: false, reason: "adapter sudah berisi data", state: existing };
    const raw = ls && ls.getItem(LEGACY_KEY);
    if (!raw) return { migrated: false, reason: "tidak ada data localStorage v1", state: null };
    let legacy;
    try { legacy = JSON.parse(raw); }
    catch (e) { return { migrated: false, reason: "data lama corrupt, dibiarkan utuh: " + e.message, state: null }; }
    const v = validateState(migrateLegacy(legacy));
    if (!v.ok) return { migrated: false, reason: "data lama tidak valid: " + v.errors.join("; "), state: null };
    await adapter.save(v.state);
    const back = await adapter.load();
    const verified = back && back.messages.length === v.state.messages.length &&
      JSON.stringify(back.messages) === JSON.stringify(v.state.messages);
    if (!verified) return { migrated: false, reason: "verifikasi baca-balik gagal; data lama dipertahankan", state: null };
    return { migrated: true, reason: "migrasi v1->v2 terverifikasi; salinan localStorage dipertahankan sebagai backup", state: back };
  }

  /* Pilih adapter terbaik di browser: IndexedDB > localStorage > memory. */
  function createBrowserStorage(win) {
    const w = win || global;
    if (w.indexedDB) return new IndexedDBStorageAdapter(w.indexedDB);
    if (w.localStorage) return new LocalStorageAdapter(w.localStorage);
    return new MemoryStorageAdapter();
  }

  const api = {
    SCHEMA_VERSION, DB_NAME, DB_VERSION, LEGACY_KEY, ACCOUNT_IDS, ACCOUNT_STATUSES, BROADCAST_STATUSES,
    emptyState, migrateLegacy, validateState, parseImport, exportJSON,
    MemoryStorageAdapter, LocalStorageAdapter, IndexedDBStorageAdapter,
    migrateFromLocalStorage, createBrowserStorage,
  };
  if (typeof module !== "undefined" && module.exports) module.exports = api;
  global.VamosStorage = api;
})(typeof window !== "undefined" ? window : globalThis);
