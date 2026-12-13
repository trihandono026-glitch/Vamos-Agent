"use strict";
/* Integration test P3.1+P3.2: frontend storage adapter + port P1/P2.
 * Alur: create discussion -> task -> pending relay -> dispatch -> receive
 * response -> validate -> save message -> evidence -> build decision ->
 * save -> reload/restore -> export/import JSON.
 * Negatif: corrupt JSON, invalid import, duplicate record — data lama utuh.
 * Jalankan: node --test tests/integration/frontend-flow.test.js
 */
const test = require("node:test");
const assert = require("node:assert/strict");
const S = require("../../frontend/storage.js");
const C = require("../../frontend/core.js");

function fakeLocalStorage(seed) {
  const map = new Map(Object.entries(seed || {}));
  return {
    getItem: (k) => (map.has(k) ? map.get(k) : null),
    setItem: (k, v) => map.set(k, String(v)),
    removeItem: (k) => map.delete(k),
    _map: map,
  };
}

async function fullFlow() {
  const adapter = new S.MemoryStorageAdapter();
  const state = S.emptyState();
  state.network = { region: "Indonesia", protocol: "WireGuard" };
  const store = new C.StateOrchestrationStore(state);
  const relay = new C.ManualRelayAdapter();
  const orch = new C.DiscussionOrchestrator(store,
    new Map([["manual-relay", relay]]),
    new Map([["chatgpt", "manual-relay"], ["gemini", "manual-relay"]]));

  // create discussion -> tasks pending_relay
  const run = await orch.createRun({ channelId: "Vamos Agent",
    topic: "Hosting gratis Vamos Agent", participantIds: ["chatgpt", "gemini"],
    prompt: "Analisis independen: hosting gratis untuk repo private?" });
  let tasks = await store.listTasksByRun(run.id);
  assert.equal(tasks.length, 2);
  assert.ok(tasks.every((t) => t.status === "pending_relay"));
  assert.equal((await store.getRun(run.id)).status, "waiting_for_relay");

  // pending_relay tidak boleh langsung received
  await assert.rejects(() => orch.receiveResponse({ taskId: tasks[0].id,
    participantId: "chatgpt", body: "terlalu dini", kind: "analysis",
    receivedAt: new Date().toISOString() }), /tidak valid/);

  // dispatch (relay manual) -> receive -> validate -> save message
  await orch.dispatchPending(run.id);
  tasks = await store.listTasksByRun(run.id);
  assert.ok(tasks.every((t) => t.status === "dispatched"));
  assert.equal(relay.pendingQueue().length, 2);
  const bodies = { chatgpt: "Cloudflare Pages Free cocok untuk repo private.",
                   gemini: "Setuju, tapi website hasil deploy tidak otomatis private." };
  for (const task of tasks) {
    const response = { taskId: task.id, participantId: task.participantId,
      body: bodies[task.participantId], kind: "analysis",
      receivedAt: new Date().toISOString() };
    relay.submitResponse(response);
    const received = await orch.receiveResponse(response);
    assert.equal(received.status, "received");
    C.saveResponseMessage(state, received, response, task.participantId);
  }
  assert.equal(state.messages.length, 2);
  // kritik silang putaran 2 otomatis dibuat (policy 1 putaran)
  tasks = await store.listTasksByRun(run.id);
  assert.equal(tasks.filter((t) => t.round === 2).length, 2);

  // evidence -> build decision -> validate -> save
  const ev = [
    C.createEvidence({ id: "ev1", participantId: "chatgpt", type: "support",
      statement: "Cloudflare Pages Free mendukung repo private", source: "analisis chatgpt" }),
    C.createEvidence({ id: "ev2", participantId: "gemini", type: "objection",
      statement: "Website hasil deploy tidak otomatis private", source: "analisis gemini" }),
    C.createEvidence({ id: "ev3", participantId: "muse", type: "risk",
      statement: "Data lokal hilang bila browser dibersihkan", source: "audit P3" }),
  ];
  ev.forEach((e) => C.addEvidence(state, e));
  const draft = C.buildDecision({ id: "dec_hosting", channelId: "Vamos Agent",
    title: "Hosting Cloudflare Pages Free", decision: "Pakai Cloudflare Pages Free, repo tetap private",
    rationale: "Zero-Cost First", testPlan: "Deploy frontend, cek URL + reload data",
    decidedBy: "awang", successMetrics: ["URL aktif", "data bertahan setelah reload"] }, ev);
  const validation = C.saveDecision(state, draft);
  assert.equal(validation.valid, true);
  assert.equal(validation.objections.length, 1); // sanggahan ditampilkan
  assert.equal(draft.approvalStatus, "pending_human");

  await adapter.save(state);
  return { adapter, state, run };
}

test("alur penuh diskusi->relay->pesan->evidence->keputusan->simpan", async () => {
  const { state } = await fullFlow();
  assert.equal(state.decisions.length, 1);
  assert.equal(state.evidence.length, 3);
  assert.ok(state.events.length >= 8);
});

test("reload/restore: data bertahan lewat adapter", async () => {
  const { adapter, state } = await fullFlow();
  const restored = await adapter.load();
  assert.deepEqual(restored.messages, state.messages);
  assert.deepEqual(restored.decisions, state.decisions);
  assert.equal(restored.schemaVersion, S.SCHEMA_VERSION);
});

test("export/import JSON round-trip sama", async () => {
  const { adapter, state } = await fullFlow();
  const json = await adapter.exportJSON();
  const other = new S.MemoryStorageAdapter();
  const imported = await other.importJSON(json);
  assert.deepEqual(imported.messages, state.messages);
  assert.deepEqual(imported.tasks.map((t) => t.id), state.tasks.map((t) => t.id));
  assert.deepEqual(imported.decisions, state.decisions);
});

test("corrupt JSON: impor gagal, data lama utuh", async () => {
  const { adapter, state } = await fullFlow();
  await assert.rejects(() => adapter.importJSON("{ini bukan json"), /corrupt/);
  assert.deepEqual((await adapter.load()).messages, state.messages);
});

test("invalid import: skema salah ditolak, data lama utuh", async () => {
  const { adapter, state } = await fullFlow();
  await assert.rejects(() => adapter.importJSON(JSON.stringify(
    { app: "vamos-agent", schemaVersion: 99, messages: [] })), /tidak valid/);
  await assert.rejects(() => adapter.importJSON(JSON.stringify(
    { app: "lain", messages: "bukan array" })), /tidak valid/);
  assert.deepEqual((await adapter.load()).decisions, state.decisions);
});

test("duplicate record ditolak: respons, pesan, evidence, keputusan, impor", async () => {
  const { adapter, state, run } = await fullFlow();
  const store = new C.StateOrchestrationStore(state);
  const task = (await store.listTasksByRun(run.id)).find((t) => t.status === "received");
  await assert.rejects(() => store.saveResponse({ taskId: task.id,
    participantId: task.participantId, body: "duplikat", kind: "analysis",
    receivedAt: new Date().toISOString() }), /duplikat/);
  assert.throws(() => C.saveResponseMessage(state, task,
    { body: "duplikat", kind: "analysis" }), /duplikat/);
  assert.throws(() => C.addEvidence(state, state.evidence[0]), /duplikat/);
  assert.throws(() => C.saveDecision(state, state.decisions[0]), /duplikat/);
  const dup = JSON.parse(await adapter.exportJSON());
  dup.tasks.push(dup.tasks[0]); // id tugas duplikat di file impor
  await assert.rejects(() => adapter.importJSON(JSON.stringify(dup)), /duplikat/);
  assert.equal((await adapter.load()).tasks.length, state.tasks.length);
});

test("migrasi localStorage v1 aman: terverifikasi, data lama tidak dihapus", async () => {
  const legacy = { channel: "Strategi Umum",
    messages: [{ channel: "Strategi Umum", who: "Awang", text: "halo", at: "13 Des", status: "catatan" }],
    network: { region: "Jepang", protocol: "WireGuard" } };
  const ls = fakeLocalStorage({ [S.LEGACY_KEY]: JSON.stringify(legacy) });
  const adapter = new S.MemoryStorageAdapter();
  const result = await S.migrateFromLocalStorage(adapter, ls);
  assert.equal(result.migrated, true);
  assert.equal(result.state.messages.length, 1);
  assert.equal(result.state.network.region, "Jepang");
  assert.equal(result.state.schemaVersion, S.SCHEMA_VERSION);
  assert.ok(ls.getItem(S.LEGACY_KEY)); // backup lama dipertahankan
  // migrasi kedua tidak menimpa data yang sudah ada
  const again = await S.migrateFromLocalStorage(adapter, ls);
  assert.equal(again.migrated, false);
});

test("migrasi data lama corrupt: dibiarkan utuh, adapter tetap kosong", async () => {
  const ls = fakeLocalStorage({ [S.LEGACY_KEY]: "{corrupt" });
  const adapter = new S.MemoryStorageAdapter();
  const result = await S.migrateFromLocalStorage(adapter, ls);
  assert.equal(result.migrated, false);
  assert.equal(await adapter.load(), null);
  assert.equal(ls.getItem(S.LEGACY_KEY), "{corrupt");
});

test("impor format lama v1 dimigrasi dan tervalidasi", async () => {
  const adapter = new S.MemoryStorageAdapter();
  const imported = await adapter.importJSON(JSON.stringify({ channel: "Clipper",
    messages: [{ channel: "Clipper", who: "Muse", text: "catatan", at: "x", status: "catatan" }],
    network: null }));
  assert.equal(imported.schemaVersion, S.SCHEMA_VERSION);
  assert.equal(imported.messages.length, 1);
});

test("model 4 akun A/B/C/D: tugas ditentukan Awang, GM broadcast antre relay", async () => {
  const adapter = new S.MemoryStorageAdapter();
  const state = S.emptyState();
  C.ensureAccounts(state);
  assert.deepEqual(state.accounts.map((a) => a.label), ["A", "B", "C", "D"]);
  assert.ok(state.accounts.every((a) => a.task === "" && a.status === "belum_ditentukan"));
  assert.equal(state.gm.name, "Muse GM");

  // Awang menentukan tugas per akun (bukan akun tahu dari awal)
  C.setAccountTask(state, "akun-a", "Sekejap Fakta + HQ");
  C.setAccountTask(state, "akun-b", "Blox Rush", "berjalan");
  assert.equal(state.accounts[0].status, "antre_broadcast");
  assert.throws(() => C.setAccountTask(state, "akun-z", "x"), /tidak dikenal/);
  assert.throws(() => C.setAccountTask(state, "akun-a", "x", "ngawur"), /tidak dikenal/);

  // Broadcast semua + per akun masuk antrean relay GM
  const all = C.createBroadcast(state, { target: "semua", message: "Laporan angka hari ini ke GM." });
  assert.equal(all.accountIds.length, 4);
  assert.equal(all.status, "antre_relay_gm");
  const one = C.createBroadcast(state, { target: "akun-c", message: "Fokus hero Produk Digital." });
  assert.deepEqual(one.accountIds, ["akun-c"]);
  assert.throws(() => C.createBroadcast(state, { target: "semua", message: "  " }), /kosong/);
  assert.throws(() => C.createBroadcast(state, { target: "akun-z", message: "x" }), /tidak dikenal/);
  const summary = C.accountTaskSummary(state);
  assert.equal(summary.find((a) => a.label === "C").queuedBroadcasts, 2);
  assert.equal(summary.find((a) => a.label === "A").queuedBroadcasts, 1);

  // Awang off: GM handle (status tersimpan), tugas diteruskan lewat layer
  state.gm.awangOnline = false;
  await C.setBroadcastStatus(state, all.id, "diteruskan");
  assert.equal(state.broadcasts.length, 0); // bukan state UI kedua
  assert.equal(state.assignments.length, 5);
  assert.equal(state.tasks.filter((t) => t.status === "dispatched").length, 4);
  await adapter.save(state);
  const restored = await adapter.load();
  assert.equal(restored.accounts.length, 4);
  assert.equal(restored.accounts[1].task, "Blox Rush");
  assert.equal(restored.assignments.length, 5);
  assert.equal(restored.gm.awangOnline, false);

  // Ekspor/impor JSON mempertahankan akun/broadcast/GM
  const imported = await new S.MemoryStorageAdapter().importJSON(await adapter.exportJSON());
  assert.deepEqual(imported.accounts.map((a) => a.id), restored.accounts.map((a) => a.id));
  assert.deepEqual(imported.assignments.map((a) => a.id), restored.assignments.map((a) => a.id));
  assert.equal(imported.gm.awangOnline, false);

  // Impor akun/status tidak valid ditolak, data lama utuh
  const bad = JSON.parse(await adapter.exportJSON());
  bad.accounts.push({ id: "akun-z", label: "Z", name: "Z", task: "", status: "berjalan" });
  await assert.rejects(() => adapter.importJSON(JSON.stringify(bad)), /tidak dikenal/);
  assert.equal((await adapter.load()).accounts.length, 4);
});
