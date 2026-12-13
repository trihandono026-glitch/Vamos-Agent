/**
 * Unit test orkestrasi P1. Jalankan: node --test (Node >=22, type stripping)
 * dari root repo: node --test tests/unit/orchestration.test.ts
 */

import { test } from "node:test";
import assert from "node:assert/strict";
import { canTransition, assertTransition } from "../../server/orchestration/state-machine.ts";
import { DiscussionOrchestrator } from "../../server/orchestration/orchestrator.ts";
import { InMemoryOrchestrationStore } from "../../server/orchestration/store.ts";
import { ManualRelayAdapter } from "../../server/providers/relay/manual-relay.ts";

function setup() {
  const store = new InMemoryOrchestrationStore();
  const relay = new ManualRelayAdapter();
  const orchestrator = new DiscussionOrchestrator(
    store,
    new Map([["manual-relay", relay]]),
    new Map([["chatgpt", "manual-relay"], ["gemini", "manual-relay"]]),
  );
  return { store, relay, orchestrator };
}

test("state machine: pending_relay tidak boleh langsung received", () => {
  assert.equal(canTransition("pending_relay", "received"), false);
  assert.equal(canTransition("pending_relay", "dispatched"), true);
  assert.equal(canTransition("dispatched", "received"), true);
  assert.throws(() => assertTransition("pending_relay", "received"));
  assert.throws(() => assertTransition("received", "dispatched"));
});

test("respons peserta lain ditolak", async () => {
  const { store, orchestrator } = setup();
  const run = await orchestrator.createRun({
    channelId: "strategi", topic: "uji", participantIds: ["chatgpt", "gemini"],
    prompt: "analisis",
  });
  await orchestrator.dispatchPending(run.id);
  const tasks = await store.listTasksByRun(run.id);
  const chatgptTask = tasks.find((t) => t.participantId === "chatgpt")!;
  await assert.rejects(
    orchestrator.receiveResponse({
      taskId: chatgptTask.id, participantId: "gemini", body: "nyasar",
      kind: "analysis", receivedAt: new Date().toISOString(),
    }),
    /Respons ditolak/,
  );
});

test("respons sebelum dispatched ditolak (pending_relay)", async () => {
  const { store, orchestrator } = setup();
  const run = await orchestrator.createRun({
    channelId: "strategi", topic: "uji", participantIds: ["chatgpt"],
    prompt: "analisis",
  });
  const [task] = await store.listTasksByRun(run.id);
  await assert.rejects(
    orchestrator.receiveResponse({
      taskId: task.id, participantId: "chatgpt", body: "terlalu cepat",
      kind: "analysis", receivedAt: new Date().toISOString(),
    }),
    /tidak valid/,
  );
});

test("duplikat idempotencyKey tidak membuat tugas baru", async () => {
  const { store, orchestrator } = setup();
  const run = await orchestrator.createRun({
    channelId: "strategi", topic: "uji", participantIds: ["chatgpt"],
    prompt: "analisis",
  });
  const again = await orchestrator.createTask(run, "chatgpt", 1, "analysis", "analisis");
  const tasks = await store.listTasksByRun(run.id);
  assert.equal(tasks.length, 1);
  assert.equal(again.id, tasks[0].id);
});

test("alur penuh: analisis + kritik silang 1 putaran = completed", async () => {
  const { store, orchestrator } = setup();
  const run = await orchestrator.createRun({
    channelId: "strategi", topic: "uji", participantIds: ["chatgpt", "gemini"],
    prompt: "analisis",
  });
  for (let round = 1; round <= 2; round++) {
    await orchestrator.dispatchPending(run.id);
    const pending = (await store.listTasksByRun(run.id))
      .filter((t) => t.status === "dispatched");
    for (const task of pending)
      await orchestrator.receiveResponse({
        taskId: task.id, participantId: task.participantId,
        body: `respons putaran ${round}`, kind: task.kind,
        receivedAt: new Date().toISOString(),
      });
  }
  const final = await store.getRun(run.id);
  assert.equal(final?.status, "completed");
  assert.equal(final?.round, 2);
});
