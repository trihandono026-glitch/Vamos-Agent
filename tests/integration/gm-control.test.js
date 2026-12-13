"use strict";
/* Acceptance P6.2 GM Control Center frontend statis.
 * Panel GM -> GmDispatchLayer (port P5) -> SATU state orkestrasi yang
 * sama dengan diskusi (runs/tasks/responses/events+assignments).
 * Jalankan: node --test tests/integration/gm-control.test.js */
const test = require("node:test");
const assert = require("node:assert/strict");
const S = require("../../frontend/storage.js");
const C = require("../../frontend/core.js");

async function gmFlow() {
  const adapter = new S.MemoryStorageAdapter();
  const state = S.emptyState();
  const layer = new C.GmDispatchLayer(state, new C.ManualRelayAdapter());
  const { run, assignments } = await layer.assign({
    clientRequestId: "p6-panel-1", objective: "Nilai peluang jual Vamos Agent",
    instruction: "Analisis dari peran akunmu", expectedOutput: "Hasil + posisi",
    completionCriteria: ["Posisi jelas", "Ada bukti"],
    accounts: [{ accountId: "A" }, { accountId: "B" }, { accountId: "C" }],
  });
  return { adapter, state, layer, run, assignments };
}

test("P6.2 Panel GM membuat tugas lewat layer: satu state, tanpa broadcast kedua", async () => {
  const { state, layer, run } = await gmFlow();
  assert.equal(state.broadcasts.length, 0);
  assert.equal(state.assignments.length, 3);
  assert.equal(state.runs.length, 1);
  assert.equal(state.tasks.length, 3);
  assert.ok(layer.queue(run.id).every((q) =>
    q.runId === run.id && q.status === "pending_relay" && q.stage === "queued"));
  // Idempoten: submit panel yang sama tidak menggandakan tugas.
  const again = await layer.assign({
    clientRequestId: "p6-panel-1", objective: "Nilai peluang jual Vamos Agent",
    instruction: "Analisis dari peran akunmu", expectedOutput: "Hasil + posisi",
    completionCriteria: ["Posisi jelas"],
    accounts: [{ accountId: "A" }, { accountId: "B" }, { accountId: "C" }],
  });
  assert.equal(again.duplicate, true);
  assert.equal(state.tasks.length, 3);
});

test("P6.2 relay inbox validator P5 + laporan gabungan konsisten", async () => {
  const { state, layer, run, assignments } = await gmFlow();
  const [a, b, c] = assignments;
  assert.equal((await layer.submitResponse(
    { taskId: a.taskId, accountId: "A", body: "dini" })).outcome,
    "rejected_not_dispatched");
  await layer.dispatchQueue(run.id);
  assert.equal((await layer.submitResponse(
    { taskId: a.taskId, accountId: "B", body: "salah akun" })).outcome,
    "rejected_wrong_account");
  assert.equal((await layer.submitResponse({ taskId: a.taskId, accountId: "A",
    body: "Pasar ada", position: "Lanjut", disagreement: "Harga B ketinggian" })).outcome,
    "validated");
  assert.equal((await layer.submitResponse({ taskId: a.taskId, accountId: "A",
    body: "Pasar ada", position: "Lanjut" })).outcome, "duplicate");
  await layer.submitResponse({ taskId: b.taskId, accountId: "B",
    body: "Bangun dulu", position: "Tunda" });
  await layer.cancelTask(c.taskId);
  assert.equal((await layer.submitResponse(
    { taskId: c.taskId, accountId: "C", body: "sudah batal" })).outcome,
    "rejected_cancelled");

  const report = layer.combinedReport(run.id);
  assert.equal(report.runStatus, "partial");
  assert.equal(report.validatedCount, 2);
  assert.equal(report.failedCount, 1);
  assert.deepEqual(report.accounts.map((x) => x.position), ["Lanjut", "Tunda", undefined]);
  assert.ok(report.disagreements.some((d) => d.includes("Harga B")));
  assert.equal(report.rejectedResponses.length, 1);
  // Laporan panel = turunan state yang sama, bukan salinan UI.
  assert.equal(layer.gmReport().validatedCount, 2);
  assert.equal(state.responses.length, 2);
  assert.equal(state.relayValidated.length, 2);
});

test("P6.2 reload + ekspor/impor: antrean pulih, relasi utuh, impor rusak ditolak", async () => {
  const { adapter, state, layer, run, assignments } = await gmFlow();
  await layer.dispatchQueue(run.id);
  await layer.submitResponse({ taskId: assignments[0].taskId, accountId: "A",
    body: "hasil A", position: "Lanjut" });
  await adapter.save(state);

  const restored = await adapter.load();
  const layer2 = new C.GmDispatchLayer(restored, new C.ManualRelayAdapter());
  assert.deepEqual(layer2.queue(run.id).map((q) => [q.accountId, q.status, q.stage]),
    [["A", "received", "validated"], ["B", "dispatched", "dispatched"],
     ["C", "dispatched", "dispatched"]]);
  // Tugas dispatched sebelum reload dijawab sesudah reload.
  assert.equal((await layer2.submitResponse({ taskId: assignments[1].taskId,
    accountId: "B", body: "hasil B", position: "Tunda" })).outcome, "validated");

  const imported = await new S.MemoryStorageAdapter()
    .importJSON(await adapter.exportJSON());
  assert.deepEqual(imported.assignments.map((x) => x.id),
    state.assignments.map((x) => x.id));

  const broken = JSON.parse(await adapter.exportJSON());
  broken.assignments[0].runId = "run-hantu";
  await assert.rejects(adapter.importJSON(JSON.stringify(broken)), /tidak valid/);
  const cred = JSON.parse(await adapter.exportJSON());
  cred.gm.token = "rahasia";
  await assert.rejects(adapter.importJSON(JSON.stringify(cred)), /kredensial/);
  assert.equal((await adapter.load()).assignments.length, 3); // utuh
});

test("P6.2 broadcast lama dimigrasi ke assignment, koleksi lama dikosongkan", async () => {
  const state = S.emptyState();
  state.broadcasts = [{ id: "bc-lama", target: "akun-b", accountIds: ["akun-b"],
    message: "Fokus Blox Rush", status: "diteruskan",
    createdAt: "2026-12-13T00:00:00.000Z" }];
  C.ensureAccounts(state);
  assert.equal(state.broadcasts.length, 0);
  assert.equal(state.assignments.length, 1);
  assert.equal(state.assignments[0].accountId, "B");
  assert.equal(state.tasks[0].status, "dispatched");
  C.ensureAccounts(state); // idempoten
  assert.equal(state.assignments.length, 1);
  assert.equal(S.validateState(state).ok, true);
});
