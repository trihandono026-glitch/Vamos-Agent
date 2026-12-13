/**
 * Acceptance test P6.1 Persistent Orchestration.
 * Jalankan: node --test tests/unit/persistence.test.ts
 */
import { test } from "node:test";
import assert from "node:assert/strict";
import { AccountRegistry } from "../../server/accounts/registry.ts";
import { GmTaskDispatch } from "../../server/dispatch/gm-dispatch.ts";
import { validateGmSnapshot } from "../../server/dispatch/persistence.ts";
import { InMemoryOrchestrationStore } from "../../server/orchestration/store.ts";
import { ManualRelayAdapter } from "../../server/providers/relay/manual-relay.ts";

function setup() {
  const registry = new AccountRegistry();
  for (const s of ["A", "B", "C", "D"] as const) registry.assign(s, `Tugas ${s}`);
  const store = new InMemoryOrchestrationStore();
  return { registry, store, gm: new GmTaskDispatch(registry, store, new ManualRelayAdapter()) };
}
const input = (id = "req-p6") => ({
  clientRequestId: id, objective: "Laporan gabungan", instruction: "Kerjakan peranmu",
  expectedOutput: "Hasil + posisi", completionCriteria: ["Posisi jelas"],
  accounts: [{ accountId: "A" as const }, { accountId: "B" as const }, { accountId: "C" as const }],
});

async function mixedState() {
  const ctx = setup();
  const { run, assignments } = await ctx.gm.assign(input());
  await ctx.gm.dispatchQueue(run.id);
  await ctx.gm.submitResponse({ taskId: assignments[0].taskId, accountId: "A",
    body: "hasil A", position: "Lanjut", disagreement: "B terlalu lambat" });
  await ctx.gm.cancelTask(assignments[2].taskId); // pembatalan = riwayat, bukan hapus
  await ctx.gm.submitResponse({ taskId: assignments[2].taskId, accountId: "C", body: "telat batal" });
  const second = await ctx.gm.assign({ ...input("req-p6-2"),
    accounts: [{ accountId: "D" as const }] }); // tetap queued/pending_relay
  return { ...ctx, run, assignments, second };
}

test("P6.1 ekspor/impor: identitas, relasi, status, laporan utuh setelah reload", async () => {
  const { gm, run, assignments } = await mixedState();
  const json = await gm.exportJSON();
  assert.ok(!/password|cookie|token/i.test(json));

  // Reload: registry+store+dispatch baru, hanya dari snapshot JSON.
  const fresh = setup();
  await fresh.gm.importJSON(json);
  const queue = await fresh.gm.queue(run.id);
  assert.deepEqual(queue.map((q) => [q.accountId, q.taskId, q.runId, q.status, q.stage]),
    [["A", assignments[0].taskId, run.id, "received", "validated"],
     ["B", assignments[1].taskId, run.id, "dispatched", "dispatched"],
     ["C", assignments[2].taskId, run.id, "cancelled", "cancelled"]]);
  const report = await fresh.gm.combinedReport(run.id);
  assert.equal(report.accounts[0].response, "hasil A");
  assert.ok(report.disagreements.some((d) => d.includes("B terlalu lambat")));
  assert.equal(report.rejectedResponses.length, 1); // audit penolakan ikut pulih
  // Idempotensi assignment ikut pulih: request sama tidak menggandakan.
  const again = await fresh.gm.assign(input());
  assert.equal(again.duplicate, true);
  assert.equal((await fresh.gm.queue(run.id)).length, 3);
});

test("P6.1 pemulihan antrean: queued bisa didispatch, dispatched bisa dijawab, cancelled tetap", async () => {
  const { gm, run, assignments, second } = await mixedState();
  const fresh = setup();
  await fresh.gm.importJSON(await gm.exportJSON());
  // Tugas D yang queued sebelum reload diteruskan setelah reload.
  await fresh.gm.dispatchQueue(second.run.id);
  assert.equal((await fresh.gm.queue(second.run.id))[0].status, "dispatched");
  // Tugas B dispatched sebelum reload dijawab setelah reload (validator P5).
  const ok = await fresh.gm.submitResponse({ taskId: assignments[1].taskId,
    accountId: "B", body: "hasil B", position: "Tunda" });
  assert.equal(ok.outcome, "validated");
  // Duplikat respons A yang sudah validated sebelum reload tetap idempotent.
  const dup = await fresh.gm.submitResponse({ taskId: assignments[0].taskId,
    accountId: "A", body: "hasil A", position: "Lanjut" });
  assert.equal(dup.outcome, "duplicate");
  // Cancelled tidak hidup lagi dan riwayat event-nya masih ada.
  const snap = await fresh.gm.snapshot();
  assert.equal(snap.tasks.find((t) => t.id === assignments[2].taskId)?.status, "cancelled");
  assert.ok(snap.events.some((e) => e.taskId === assignments[2].taskId &&
    e.type === "task_status_changed" && e.to === "cancelled"));
  assert.equal((await fresh.gm.combinedReport(run.id)).runStatus, "partial");
});

test("P6.1 impor corrupt/relasi rusak/kredensial ditolak, state berjalan utuh", async () => {
  const { gm, run } = await mixedState();
  const before = await gm.queue(run.id);
  await assert.rejects(gm.importJSON("{corrupt"), /corrupt/);

  const broken = JSON.parse(await gm.exportJSON());
  broken.assignments[0].taskId = "task-hantu";
  assert.equal(validateGmSnapshot(broken).ok, false);
  await assert.rejects(gm.importJSON(JSON.stringify(broken)), /tidak valid/);

  const dup = JSON.parse(await gm.exportJSON());
  dup.tasks.push(dup.tasks[0]);
  await assert.rejects(gm.importJSON(JSON.stringify(dup)), /duplikat/);

  const cred = JSON.parse(await gm.exportJSON());
  cred.registry.accounts[0].token = "rahasia";
  await assert.rejects(gm.importJSON(JSON.stringify(cred)), /kredensial/);

  assert.deepEqual(await gm.queue(run.id), before); // tidak berubah sama sekali
});
