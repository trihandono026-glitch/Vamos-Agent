/**
 * Unit test P4.1 Account Registry + Persistent Slot Manager.
 * Jalankan: node --test tests/unit/accounts.test.ts
 */

import { test } from "node:test";
import assert from "node:assert/strict";
import { AccountRegistry } from "../../server/accounts/registry.ts";
import { InMemorySlotStore, SlotManager } from "../../server/accounts/slot-manager.ts";

test("4 slot A/B/C/D ada, awal offline tanpa tugas", () => {
  const reg = new AccountRegistry();
  const accounts = reg.list();
  assert.deepEqual(accounts.map((a) => a.slotId), ["A", "B", "C", "D"]);
  for (const acc of accounts) {
    assert.equal(acc.connectionStatus, "offline");
    assert.equal(acc.assignment, "");
    assert.equal(acc.queue.length, 0);
  }
});

test("isolasi akun: tugas dan riwayat slot A tidak bocor ke B", () => {
  const reg = new AccountRegistry();
  reg.assign("A", "Sekejap Fakta");
  reg.enqueue("A", "Produksi slot 19.00");
  const b = reg.get("B");
  assert.equal(b.assignment, "");
  assert.equal(b.queue.length, 0);
  assert.equal(b.history.length, 0);
  assert.equal(reg.get("A").queue.length, 1);
});

test("broadcast semua: tiap slot antrean sendiri-sendiri", () => {
  const reg = new AccountRegistry();
  const tasks = reg.broadcastAll("Laporan harian");
  assert.equal(tasks.length, 4);
  assert.equal(new Set(tasks.map((t) => t.id)).size, 4);
  reg.setTaskStatus("A", tasks[0].id, "done");
  assert.equal(reg.get("B").queue[0].status, "queued");
});

test("status jujur: assign jadi configured, bukan connected", () => {
  const reg = new AccountRegistry();
  const acc = reg.assign("C", "Produk Digital");
  assert.equal(acc.connectionStatus, "configured");
});

test("connected hanya dengan bukti; tanpa bukti ditolak", () => {
  const reg = new AccountRegistry();
  reg.assign("D", "Blox Rush");
  assert.throws(
    () => reg.markConnected("D", { kind: "", summary: "", at: new Date().toISOString() }),
    /bukti koneksi wajib/,
  );
  assert.equal(reg.get("D").connectionStatus, "configured");
  const ok = reg.markConnected("D", {
    kind: "validated_response",
    summary: "Respons charter diterima dan tervalidasi GM",
    at: new Date().toISOString(),
  });
  assert.equal(ok.connectionStatus, "connected");
});

test("persistensi: snapshot dipulihkan utuh setelah reload", async () => {
  const store = new InMemorySlotStore();
  const first = await SlotManager.open(store);
  first.registry.assign("A", "Sekejap Fakta + HQ");
  first.registry.enqueue("A", "Slot 12.00");
  first.registry.assign("B", "Blox Rush");
  await first.persist();

  const reopened = await SlotManager.open(store);
  assert.equal(reopened.registry.get("A").assignment, "Sekejap Fakta + HQ");
  assert.equal(reopened.registry.get("A").queue.length, 1);
  assert.equal(reopened.registry.get("B").assignment, "Blox Rush");
  assert.ok(reopened.registry.get("A").history.length >= 2);
});

test("restore: connected tanpa bukti diturunkan, slot asing/duplikat ditolak", () => {
  const reg = new AccountRegistry();
  const snap = reg.snapshot();
  snap.accounts[0].assignment = "X";
  snap.accounts[0].connectionStatus = "connected";
  delete snap.accounts[0].lastEvidence;
  const restored = new AccountRegistry(snap);
  assert.equal(restored.get("A").connectionStatus, "configured");

  const bad = reg.snapshot();
  (bad.accounts[0] as { slotId: string }).slotId = "Z";
  assert.throws(() => new AccountRegistry(bad), /tidak dikenal/);

  const dup = reg.snapshot();
  dup.accounts.push(structuredClone(dup.accounts[0]));
  assert.throws(() => new AccountRegistry(dup), /duplikat/);
});

test("GM proaktif: antrean kerja tanpa waiting_owner", async () => {
  const store = new InMemorySlotStore();
  const mgr = await SlotManager.open(store);
  mgr.registry.enqueue("A", "Tugas antre");
  const held = mgr.registry.enqueue("B", "Butuh tap Awang");
  mgr.registry.setTaskStatus("B", held.id, "waiting_owner");
  const work = mgr.gmWorkQueue();
  assert.deepEqual(work.map((w) => w.title), ["Tugas antre"]);
  const summary = mgr.summary();
  assert.equal(summary.find((s) => s.slotId === "B")?.waitingOwner, 1);
});

test("kontrak tanpa kredensial: snapshot tidak memuat password/cookie/token", () => {
  const reg = new AccountRegistry();
  reg.assign("A", "HQ");
  const json = JSON.stringify(reg.snapshot()).toLowerCase();
  for (const forbidden of ["password", "cookie", "token", "secret"]) {
    assert.equal(json.includes(forbidden), false, `snapshot memuat ${forbidden}`);
  }
});
