// Static QC for the Android simple account manager (no Android SDK in this VM,
// so these checks guard the isolation gate and honest-status rules in source).
const test = require("node:test");
const assert = require("node:assert/strict");
const fs = require("node:fs");
const path = require("node:path");

const root = path.join(__dirname, "..", "..");
const read = (p) => fs.readFileSync(path.join(root, p), "utf8");

test("android: gerbang isolasi MULTI_PROFILE menolak fallback profil bersama", () => {
  const gate = read("android/app/src/main/java/id/vamos/agent/ProfileGate.kt");
  assert.match(gate, /WebViewFeature\.MULTI_PROFILE/);
  assert.match(gate, /isFeatureSupported/);
  assert.match(gate, /getOrCreateProfile/);
  assert.match(gate, /setProfile/);
  assert.match(gate, /deleteProfile/);
});

test("android: profil dipasang sebelum loadUrl pertama", () => {
  const browser = read(
    "android/app/src/main/java/id/vamos/agent/browser/AccountBrowserActivity.kt"
  );
  const attach = browser.indexOf("ProfileGate.attachProfile");
  const load = browser.indexOf("loadUrl(MUSE_HOME)", attach);
  assert.ok(attach > -1 && load > attach, "attachProfile harus sebelum loadUrl");
  assert.match(browser, /profileAttached = ProfileGate\.attachProfile/);
  // Proses utama tidak boleh membuat WebView lagi (P4.1).
  const main = read("android/app/src/main/java/id/vamos/agent/MainActivity.kt");
  assert.doesNotMatch(main, /WebView\(/);
});

test("android P4.1: dua proses browser, suffix data dir, proxy per akun fail-closed", () => {
  const manifest = read("android/app/src/main/AndroidManifest.xml");
  assert.match(manifest, /android:process=":browser_a"/);
  assert.match(manifest, /android:process=":browser_b"/);
  assert.match(manifest, /android:name="\.VamosApplication"/);
  const app = read("android/app/src/main/java/id/vamos/agent/VamosApplication.kt");
  assert.match(app, /setDataDirectorySuffix/);
  const browser = read(
    "android/app/src/main/java/id/vamos/agent/browser/AccountBrowserActivity.kt"
  );
  assert.match(browser, /ProxyController\.getInstance\(\)\.setProxyOverride/);
  assert.match(browser, /clearProxyOverride/);
  assert.match(browser, /Emergency Disconnect/);
  const control = read(
    "android/app/src/main/java/id/vamos/agent/network/PerAccountNetwork.kt"
  );
  assert.match(control, /TunnelNotConfigured/);
  assert.match(control, /emergencyDisconnect/);
  assert.match(control, /mayLoadPage/);
  const doc = read("docs/NETWORK-PER-ACCOUNT.md");
  assert.match(doc, /per akun saja/);
  assert.match(doc, /ProxyController/);
});

test("android: manifest minim izin, backup mati, cleartext mati", () => {
  const manifest = read("android/app/src/main/AndroidManifest.xml");
  assert.match(manifest, /android:allowBackup="false"/);
  assert.match(manifest, /android:usesCleartextTraffic="false"/);
  assert.match(manifest, /android\.permission\.INTERNET/);
  assert.doesNotMatch(manifest, /REQUEST_INSTALL_PACKAGES/);
  // Supervisor FGS ber-notifikasi: izin FGS + notifikasi memang disengaja.
  assert.match(manifest, /FOREGROUND_SERVICE_DATA_SYNC/);
  assert.match(manifest, /POST_NOTIFICATIONS/);
  assert.match(manifest, /NetworkSupervisorServiceA/);
  assert.match(manifest, /foregroundServiceType="dataSync"/);
});

test("android: kuota jujur belum tersedia, tanpa kredensial di metadata", () => {
  const accounts = read("android/app/src/main/java/id/vamos/agent/Accounts.kt");
  assert.match(accounts, /QuotaState\.Unavailable/);
  assert.doesNotMatch(accounts, /\b(val|var)\s+(password|cookie|token)\b/i);
  assert.doesNotMatch(accounts, /put\("(password|cookie|token)"/i);
});

test("produk: reset simple + diferensiasi + belum dijual tercatat", () => {
  const reset = read("docs/PRODUCT-RESET.md");
  assert.match(reset, /pengelola akun Muse yang simple/);
  assert.match(reset, /tidak meniru/i);
  assert.match(reset, /setelah Awang menyetujui/);
  assert.match(reset, /Gerbang isolasi profil/);
});

test("android P2: network manager pisah konfigurasi vs status, tanpa klaim anti-ban", () => {
  const mgr = read("android/app/src/main/java/id/vamos/agent/network/NetworkManager.kt");
  assert.match(mgr, /sealed interface VpnState/);
  assert.match(mgr, /sealed interface ProxyState/);
  assert.match(mgr, /sealed interface NetworkEvent/);
  assert.match(mgr, /ConfiguredNotConnected/);
  assert.match(mgr, /AppliedUnverified/);
  assert.match(mgr, /emergencyDisconnect/);
  assert.match(mgr, /ReconnectPolicy/);
  assert.match(mgr, /redacted\(\)/);
});

test("android P2: password proxy tidak dipersist, panel jujur", () => {
  const store = read("android/app/src/main/java/id/vamos/agent/network/NetworkStore.kt");
  assert.doesNotMatch(store, /put\("password"/i);
  const panel = read("android/app/src/main/java/id/vamos/agent/network/NetworkPanel.kt");
  assert.match(panel, /Network & Security/);
  assert.match(panel, /tidak menjanjikan bebas pembatasan atau anti-ban/);
  assert.match(panel, /Emergency Disconnect/);
  assert.match(panel, /belum terhubung/);
});

test("android P0: audit tercatat", () => {
  const audit = read("docs/ANDROID-AUDIT.md");
  assert.match(audit, /MULTI_PROFILE/);
  assert.match(audit, /ProfileStore/);
  assert.match(audit, /Lifecycle & RAM/);
});

test("android P1 zero-cost: loopback per akun, route jujur, supervisor", () => {
  const loop = read(
    "android/app/src/main/java/id/vamos/agent/network/LoopbackProxy.kt"
  );
  assert.match(loop, /18081/);
  assert.match(loop, /18084/);
  assert.match(loop, /127\.0\.0\.1/);
  assert.match(loop, /LOCAL_PROXY/);
  assert.match(loop, /UPSTREAM_PROXY/);
  assert.match(loop, /bukan VPN|NOT a VPN/);
  const svc = read(
    "android/app/src/main/java/id/vamos/agent/network/NetworkSupervisorService.kt"
  );
  assert.match(svc, /startForeground/);
  assert.match(svc, /START_STICKY/);
  assert.match(svc, /ReconnectPolicy/);
  const main = read("android/app/src/main/java/id/vamos/agent/MainActivity.kt");
  assert.match(main, /AccountNetworkSection/);
  assert.match(main, /Emergency Disconnect/);
});
