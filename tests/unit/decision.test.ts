/**
 * Unit test Decision Engine P2. Jalankan dari root repo:
 * node --test tests/unit/decision.test.ts
 */
import { test } from "node:test";
import assert from "node:assert/strict";
import { buildDecision, approveDecision } from "../../server/decisions/decision-builder.ts";
import { validateDecision } from "../../server/decisions/decision-validator.ts";
import { InMemoryDecisionStore, exportDecisionsJSON, importDecisionsJSON } from "../../server/decisions/decision-store.ts";
import type { Evidence, EvidenceType } from "../../shared/types/decision.ts";

let n = 0;
const ev = (type: EvidenceType, statement: string, participantId = "chatgpt"): Evidence => ({
  id: `ev-${++n}`, decisionId: "d1", participantId, type, statement,
  source: "uji", createdAt: "2026-12-13T00:00:00.000Z",
});
const base = { id: "d1", channelId: "strategi", title: "Hero produk", decision: "Fokus 72 Prompt",
  rationale: "Klik terbanyak", testPlan: "7 hari ukur klik", decidedBy: "muse",
  successMetrics: ["100 klik relevan"], createdAt: "2026-12-13T00:00:00.000Z" };

test("support masuk posisi peserta", () => {
  const d = buildDecision(base, [ev("support", "Setuju hero tunggal")]);
  assert.match(d.record.positions[0].position, /support/);
});
test("objection ditampilkan, bukan auto-tolak", () => {
  const d = buildDecision(base, [ev("objection", "Traffic belum cukup", "gemini")]);
  const v = validateDecision(d);
  assert.equal(v.valid, true);
  assert.equal(v.objections.length, 1);
  assert.equal(d.record.disagreements.length, 1);
});
test("assumption masuk assumptions", () => {
  const d = buildDecision(base, [ev("assumption", "Pembeli mau DIY")]);
  assert.deepEqual(d.record.assumptions, ["Pembeli mau DIY"]);
});
test("risk masuk risks", () => {
  const d = buildDecision(base, [ev("risk", "Checkout bocor")]);
  assert.deepEqual(d.record.risks, ["Checkout bocor"]);
});
test("unknown masuk disagreements", () => {
  const d = buildDecision(base, [ev("unknown", "Harga optimal belum tahu", "gemini")]);
  assert.match(d.record.disagreements[0], /Harga optimal/);
});
test("tanpa judul gagal validasi", () => {
  const v = validateDecision(buildDecision({ ...base, title: "  " }, [ev("support", "ok")]));
  assert.equal(v.valid, false);
  assert.ok(v.issues.some((i) => i.code === "missing_title" && i.level === "error"));
});
test("tanpa metrik hanya peringatan", () => {
  const v = validateDecision(buildDecision({ ...base, successMetrics: [] }, [ev("support", "ok")]));
  assert.equal(v.valid, true);
  assert.ok(v.issues.some((i) => i.code === "missing_metrics" && i.level === "warning"));
});
test("belum approve manusia tetap pending, approve mengubah status", () => {
  const d = buildDecision(base, [ev("support", "ok")]);
  assert.equal(validateDecision(d).approvalStatus, "pending_human");
  assert.equal(approveDecision(d, "awang").approvalStatus, "approved");
});
test("export-import JSON hasilnya sama + store in-memory", async () => {
  const d = buildDecision(base, [ev("support", "ok"), ev("objection", "tapi", "gemini")]);
  assert.deepEqual(importDecisionsJSON(exportDecisionsJSON([d])), [d]);
  const store = new InMemoryDecisionStore();
  await store.save(d);
  assert.deepEqual(await store.get("d1"), d);
  assert.equal((await store.list()).length, 1);
});
