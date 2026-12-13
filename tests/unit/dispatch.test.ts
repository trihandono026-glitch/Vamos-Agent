/**
 * Acceptance test P5 GM Task Dispatch & Relay Workflow.
 * Jalankan: node --test tests/unit/dispatch.test.ts
 */

import { test } from "node:test";
import assert from "node:assert/strict";
import { AccountRegistry } from "../../server/accounts/registry.ts";
import { GmTaskDispatch } from "../../server/dispatch/gm-dispatch.ts";
import { InMemoryOrchestrationStore } from "../../server/orchestration/store.ts";
import { ManualRelayAdapter } from "../../server/providers/relay/manual-relay.ts";
import type { ProviderAdapter } from "../../shared/types/provider.ts";
import type { RelayTask } from "../../shared/types/orchestration.ts";

function setup(adapter: ProviderAdapter = new ManualRelayAdapter()) {
  const registry = new AccountRegistry();
  registry.assign("A", "Riset");
  registry.assign("B", "Builder");
  registry.assign("C", "QA");
  registry.assign("D", "Strategi");
  const store = new InMemoryOrchestrationStore();
  return { registry, store, gm: new GmTaskDispatch(registry, store, adapter) };
}

const input = (accounts: ("A" | "B" | "C" | "D")[], id = "req-1") => ({
  clientRequestId: id,
  objective: "Nilai peluang produk",
  instruction: "Analisis dari peranmu",
  expectedOutput: "Ringkasan + posisi",
  completionCriteria: ["Ada posisi jelas", "Ada bukti"],
  accounts: accounts.map((accountId) => ({ accountId })),
});

test("assignment GM: tujuan/instruksi/output/kriteria, antrean terikat account+task+run", async () => {
  const { gm, registry } = setup();
  const { run, assignments, duplicate } = await gm.assign(input(["A", "B"]));
  assert.equal(duplicate, false);
  assert.equal(assignments.length, 2);
  const queue = await gm.queue(run.id);
  assert.equal(queue.length, 2);
  for (const entry of queue) {
    assert.equal(entry.runId, run.id);
    assert.ok(entry.taskId);
    assert.equal(entry.status, "pending_relay");
    assert.equal(entry.stage, "queued"); // belum diteruskan, jujur
  }
  assert.deepEqual(queue.map((q) => q.accountId), ["A", "B"]);
  // Antrean registry terisolasi per slot.
  assert.equal(registry.get("A").queue.length, 1);
  assert.equal(registry.get("C").queue.length, 0);
  // Assignment idempotent: request sama tidak menggandakan tugas.
  const again = await gm.assign(input(["A", "B"]));
  assert.equal(again.duplicate, true);
  assert.equal((await gm.queue(run.id)).length, 2);
  assert.equal(registry.get("A").queue.length, 1);
});

test("lifecycle jujur: queued -> dispatched -> validated, tidak bisa loncat", async () => {
  const { gm, registry } = setup();
  const { run, assignments } = await gm.assign(input(["A"]));
  const taskId = assignments[0].taskId;
  // Respons sebelum dispatch ditolak.
  const early = await gm.submitResponse({ taskId, accountId: "A", body: "terlalu cepat" });
  assert.equal(early.outcome, "rejected_not_dispatched");
  assert.equal(registry.get("A").connectionStatus, "configured"); // bukan connected

  await gm.dispatchQueue(run.id);
  assert.equal((await gm.queue(run.id))[0].stage, "dispatched");

  const ok = await gm.submitResponse({
    taskId, accountId: "A", body: "Hasil riset", position: "Lanjut",
  });
  assert.equal(ok.outcome, "validated");
  assert.equal((await gm.queue(run.id))[0].stage, "validated");
  // Bukti respons tervalidasi -> connected; tugas registry done.
  assert.equal(registry.get("A").connectionStatus, "connected");
  assert.equal(registry.get("A").queue[0].status, "done");
});

test("inbox: akun salah ditolak, duplikat idempotent, konflik mempertahankan yang pertama", async () => {
  const { gm, store } = setup();
  const { run, assignments } = await gm.assign(input(["A", "B"]));
  await gm.dispatchQueue(run.id);
  const [a] = assignments;

  const wrong = await gm.submitResponse({ taskId: a.taskId, accountId: "B", body: "punya B" });
  assert.equal(wrong.outcome, "rejected_wrong_account");
  assert.equal((await store.getTask(a.taskId))?.status, "dispatched"); // tidak berubah

  assert.equal(
    (await gm.submitResponse({ taskId: a.taskId, accountId: "A", body: "jawaban A" })).outcome,
    "validated",
  );
  assert.equal(
    (await gm.submitResponse({ taskId: a.taskId, accountId: "A", body: "jawaban A" })).outcome,
    "duplicate",
  );
  assert.equal((await store.listResponsesByRun(run.id)).length, 1); // tidak tercatat dua kali
  assert.equal(
    (await gm.submitResponse({ taskId: a.taskId, accountId: "A", body: "jawaban lain" })).outcome,
    "duplicate_conflict",
  );
  const report = await gm.combinedReport(run.id);
  assert.equal(report.accounts.find((x) => x.accountId === "A")?.response, "jawaban A");
});

test("terlambat/dibatalkan dicatat untuk audit, tidak divalidasi", async () => {
  const { gm } = setup();
  const { run, assignments } = await gm.assign(input(["A", "B"]));
  await gm.dispatchQueue(run.id);
  const [a, b] = assignments;

  await gm.sweepTimeouts(run.id, new Date(Date.now() + 60 * 60 * 1000));
  const late = await gm.submitResponse({ taskId: a.taskId, accountId: "A", body: "telat" });
  assert.equal(late.outcome, "late_timeout");

  const second = await gm.assign(input(["C"], "req-2"));
  await gm.dispatchQueue(second.run.id);
  await gm.cancelTask(second.assignments[0].taskId);
  const cancelled = await gm.submitResponse({
    taskId: second.assignments[0].taskId, accountId: "C", body: "sudah batal",
  });
  assert.equal(cancelled.outcome, "rejected_cancelled");
  assert.equal(b.accountId, "B");

  const report = await gm.combinedReport(run.id);
  assert.equal(report.validatedCount, 0);
  assert.equal(report.rejectedResponses.length, 1);
  assert.equal(report.rejectedResponses[0].body, "telat");
});

test("kegagalan dispatch satu akun tidak menghentikan akun lain", async () => {
  const flaky: ProviderAdapter = {
    providerId: "flaky",
    available: async () => true,
    dispatch: async (task: RelayTask) =>
      task.participantId === "account-B"
        ? { ok: false, error: "relay B gagal", retryable: false }
        : { ok: true, dispatchedAt: new Date().toISOString() },
    poll: async () => null,
  };
  const { gm } = setup(flaky);
  const { run, assignments } = await gm.assign(input(["A", "B", "C"]));
  const queue = await gm.dispatchQueue(run.id);
  assert.equal(queue.find((q) => q.accountId === "A")?.status, "dispatched");
  assert.equal(queue.find((q) => q.accountId === "B")?.status, "failed");
  assert.equal(queue.find((q) => q.accountId === "C")?.status, "dispatched");

  // A dan C tetap bisa menyelesaikan; laporan partial, kegagalan B tampil.
  for (const acc of assignments.filter((x) => x.accountId !== "B"))
    await gm.submitResponse({ taskId: acc.taskId, accountId: acc.accountId, body: `hasil ${acc.accountId}` });
  const report = await gm.combinedReport(run.id);
  assert.equal(report.runStatus, "partial");
  assert.equal(report.validatedCount, 2);
  assert.equal(report.failedCount, 1);
  assert.match(report.accounts.find((x) => x.accountId === "B")?.error ?? "", /relay B gagal/);
});

test("laporan gabungan mempertahankan perbedaan pendapat apa adanya", async () => {
  const { gm } = setup();
  const { run, assignments } = await gm.assign(input(["A", "B", "C", "D"]));
  await gm.dispatchQueue(run.id);
  const replies = {
    A: { body: "Pasar ada", position: "Lanjut jual", disagreement: "Harga usul B terlalu tinggi" },
    B: { body: "Bangun dulu", position: "Tunda jual" },
    C: { body: "Risiko sesi", position: "Tunda jual", disagreement: "Klaim VPN belum terbukti" },
    D: { body: "Fokus niche", position: "Lanjut jual" },
  } as const;
  for (const acc of assignments)
    await gm.submitResponse({ taskId: acc.taskId, accountId: acc.accountId, ...replies[acc.accountId] });

  const report = await gm.combinedReport(run.id);
  assert.equal(report.runStatus, "completed");
  assert.equal(report.validatedCount, 4);
  // Semua posisi tampil, tidak diratakan jadi satu kesimpulan.
  assert.deepEqual(
    report.accounts.map((a) => a.position),
    ["Lanjut jual", "Tunda jual", "Tunda jual", "Lanjut jual"],
  );
  assert.ok(report.disagreements.some((d) => d.includes("Harga usul B")));
  assert.ok(report.disagreements.some((d) => d.includes("Klaim VPN")));
  assert.ok(report.disagreements.some((d) => d.includes("Posisi akun B: Tunda jual")));
});

test("validasi assignment: kriteria kosong/akun duplikat ditolak", async () => {
  const { gm } = setup();
  await assert.rejects(
    gm.assign({ ...input(["A"]), completionCriteria: [] }),
    /completionCriteria/,
  );
  await assert.rejects(gm.assign(input(["A", "A"])), /duplikat/);
  await assert.rejects(gm.assign({ ...input(["A"]), expectedOutput: " " }), /expectedOutput/);
});
