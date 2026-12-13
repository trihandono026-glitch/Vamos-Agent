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
  const main = read("android/app/src/main/java/id/vamos/agent/MainActivity.kt");
  const attach = main.indexOf("ProfileGate.attachProfile");
  const load = main.indexOf("loadUrl(MUSE_HOME)", attach);
  assert.ok(attach > -1 && load > attach, "attachProfile harus sebelum loadUrl");
  assert.match(main, /profileAttached == true/);
});

test("android: manifest minim izin, backup mati, cleartext mati", () => {
  const manifest = read("android/app/src/main/AndroidManifest.xml");
  assert.match(manifest, /android:allowBackup="false"/);
  assert.match(manifest, /android:usesCleartextTraffic="false"/);
  assert.match(manifest, /android\.permission\.INTERNET/);
  assert.doesNotMatch(manifest, /REQUEST_INSTALL_PACKAGES/);
  assert.doesNotMatch(manifest, /POST_NOTIFICATIONS/);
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
