"use strict";
/* Konfigurasi proxy per akun: validasi host/port, status jujur
   configured_not_connected (tidak pernah connected dari konfigurasi),
   password ditolak, ekspor/impor mempertahankan konfigurasi. */
const test = require("node:test");
const assert = require("node:assert/strict");
const core = require("../../frontend/core.js");
const storage = require("../../frontend/storage.js");

function freshState() {
  const s = storage.emptyState();
  core.ensureAccounts(s);
  return s;
}

test("default: 4 akun langsung tanpa proxy, status not_configured", () => {
  const s = freshState();
  const summary = core.accountNetworkSummary(s);
  assert.equal(summary.length, 4);
  for (const row of summary) {
    assert.equal(row.mode, "direct");
    assert.equal(row.status, "not_configured");
    assert.equal(row.host, "");
  }
  assert.equal(core.proxyRuleForAccount(s, "A").proxyUrl, null);
});

test("set proxy socks valid: configured_not_connected, aturan siap Android", () => {
  const s = freshState();
  const net = core.setAccountNetwork(s, "akun-b", {
    proxyType: "socks", host: "Proxy.Contoh.ID", regionLabel: "SG",
  });
  assert.equal(net.status, "configured_not_connected");
  assert.equal(net.host, "proxy.contoh.id");
  assert.equal(net.port, 1080); // default SOCKS Android
  const rule = core.proxyRuleForAccount(s, "B");
  assert.equal(rule.proxyUrl, "socks://proxy.contoh.id:1080");
  assert.equal(rule.applyScope, "process_wide_switch_on_open");
  assert.equal(rule.authSupported, false);
  // Akun lain tidak ikut berubah.
  assert.equal(core.accountNetworkSummary(s)[0].status, "not_configured");
});

test("port eksplisit dan host IPv4/IPv6 diterima", () => {
  const s = freshState();
  assert.equal(core.setAccountNetwork(s, "A",
    { proxyType: "http", host: "203.0.113.10", port: 8080 }).port, 8080);
  assert.equal(core.setAccountNetwork(s, "C",
    { proxyType: "https", host: "[2001:db8::1]", port: "8443" }).host, "[2001:db8::1]");
});

test("host/port/jenis tidak valid ditolak, konfigurasi lama utuh", () => {
  const s = freshState();
  core.setAccountNetwork(s, "A", { proxyType: "http", host: "proxy.contoh.id", port: 8080 });
  const before = JSON.stringify(s.accounts[0].network);
  for (const bad of [
    { proxyType: "http", host: "http://proxy.contoh.id", port: 8080 },
    { proxyType: "http", host: "user:pass@proxy.contoh.id", port: 8080 },
    { proxyType: "http", host: "proxy.contoh.id/path", port: 8080 },
    { proxyType: "http", host: "999.1.1.1", port: 8080 },
    { proxyType: "http", host: "", port: 8080 },
    { proxyType: "http", host: "proxy.contoh.id", port: 0 },
    { proxyType: "http", host: "proxy.contoh.id", port: 65536 },
    { proxyType: "http", host: "proxy.contoh.id", port: 80.5 },
    { proxyType: "openvpn", host: "proxy.contoh.id", port: 1194 },
    { proxyType: "none", host: "proxy.contoh.id" },
  ]) assert.throws(() => core.setAccountNetwork(s, "A", bad), Error, JSON.stringify(bad));
  assert.equal(JSON.stringify(s.accounts[0].network), before);
});

test("password/kredensial proxy tidak pernah diterima atau disimpan", () => {
  const s = freshState();
  assert.throws(() => core.setAccountNetwork(s, "A",
    { proxyType: "http", host: "proxy.contoh.id", port: 8080, password: "x" }),
    /tidak boleh disimpan/);
  assert.throws(() => core.setAccountNetwork(s, "A",
    { proxyType: "http", host: "proxy.contoh.id", port: 8080, privateKey: "x" }),
    /tidak boleh disimpan/);
  assert.equal(s.accounts[0].network.status, "not_configured");
});

test("status connected dari data tersimpan diturunkan jadi jujur", () => {
  const s = freshState();
  s.accounts[0].network = { proxyType: "http", host: "proxy.contoh.id", port: 8080,
    status: "connected" };
  core.ensureAccounts(s);
  assert.equal(s.accounts[0].network.status, "configured_not_connected");
});

test("clear mengembalikan akun ke langsung tanpa proxy", () => {
  const s = freshState();
  core.setAccountNetwork(s, "D", { proxyType: "socks", host: "proxy.contoh.id" });
  const net = core.clearAccountNetwork(s, "D");
  assert.equal(net.mode, "direct");
  assert.equal(net.status, "not_configured");
  assert.equal(core.proxyRuleForAccount(s, "D").proxyUrl, null);
});

test("ekspor/impor mempertahankan konfigurasi; klaim connected/password ditolak", async () => {
  const s = freshState();
  core.setAccountNetwork(s, "B", { proxyType: "socks", host: "proxy.contoh.id",
    port: 1080, regionLabel: "SG" });
  const adapter = new storage.MemoryStorageAdapter();
  await adapter.save(s);
  const exported = await adapter.exportJSON();
  const restored = storage.parseImport(exported);
  core.ensureAccounts(restored);
  assert.equal(core.proxyRuleForAccount(restored, "B").proxyUrl,
    "socks://proxy.contoh.id:1080");
  const tampered = JSON.parse(exported);
  tampered.accounts[1].network.status = "connected";
  assert.throws(() => storage.parseImport(JSON.stringify(tampered)), /bukan klaim terhubung/);
  const withPassword = JSON.parse(exported);
  withPassword.accounts[1].network.password = "x";
  assert.throws(() => storage.parseImport(JSON.stringify(withPassword)), /kredensial dilarang/);
});

test("opsi aktivasi: sah tanpa modal, tanpa proxy publik acak", () => {
  const ids = core.NETWORK_ACTIVATION_OPTIONS.map((o) => o.id);
  assert.deepEqual(ids, ["cloudflare-warp", "proton-vpn-free",
    "wireguard-own-endpoint", "proxy-per-account"]);
  for (const o of core.NETWORK_ACTIVATION_OPTIONS) {
    assert.ok(o.needsAwangTap, o.id + " harus menyebut tap Awang");
    assert.ok(!/publik|gratisan/i.test(o.name));
  }
  const warp = core.NETWORK_ACTIVATION_OPTIONS[0];
  assert.equal(warp.regionChoice, false);
  assert.equal(warp.perAccount, false);
  assert.equal(core.NETWORK_ACTIVATION_OPTIONS[3].perAccount, true);
});
