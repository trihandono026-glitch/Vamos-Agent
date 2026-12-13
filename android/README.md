# Vamos Agent — Android (pengelola akun Muse simple)

Arah produk: `docs/PRODUCT-RESET.md`. Satu layar daftar akun Muse milik pengguna,
ketuk untuk masuk, tiap akun terisolasi di profil WebView sendiri. Identitas visual
orisinal Vamos (tinta gelap + sinyal amber, daftar lintasan vertikal) — bukan tiruan
aplikasi pengelola akun lain. Lapisan GM/broadcast tersembunyi di label tugas opsional.

## Isi proyek

- Kotlin + Jetpack Compose (Material 3), minSdk 26, compile/targetSdk 34.
- `app/src/main/java/id/vamos/agent/MainActivity.kt` — UI simple: daftar akun,
  tambah/ubah/hapus, strip monitor RAM/profil/sesi, layar WebView per akun.
- `ProfileGate.kt` — gerbang isolasi: cek `WebViewFeature.MULTI_PROFILE`,
  `ProfileStore.getOrCreateProfile` + `WebViewCompat.setProfile` **sebelum** load
  pertama; bila tidak didukung, akun ditolak dibuka (tidak jatuh ke profil bersama).
  Hapus akun menghapus profil + sesinya.
- `Accounts.kt` — metadata lokal saja (id, nama, label tugas, waktu); tanpa
  password/cookie/token. Kuota berstatus jujur "belum tersedia" sampai ada sumber
  resmi terhubung.
- `Monitor.kt` — angka nyata perangkat: heap aplikasi, RAM HP, jumlah profil,
  sesi WebView aktif.
- Manifest minim: hanya izin INTERNET, `allowBackup=false`, cleartext mati,
  tanpa izin install paket/notifikasi.
- `network/` (P2 Network Manager) — konfigurasi proxy per akun dipisah dari
  status aktual jujur (`configured` ≠ `applied` ≠ `verified`), `VpnState` /
  `ProxyState` / `NetworkEvent`, Emergency Disconnect + auto-reconnect
  berbatas sebagai state machine teruji, panel Network & Security sederhana
  tanpa klaim anti-ban. Password proxy hanya di memori: tidak di log,
  snapshot, ekspor, atau penyimpanan. Endpoint nyata belum diintegrasikan —
  menunggu persetujuan Awang; tunnel belum aktif. Audit P0:
  `docs/ANDROID-AUDIT.md`.

## Status jujur build

**APK belum dibangun di VM Muse** — VM ini tidak punya Java/Android SDK/Gradle
(tercek 13 Desember 2026). Source lengkap; build di mesin dengan tooling Android:

1. Install JDK 17 dan Android SDK 34 (atau Android Studio terbaru).
2. Dari folder `android/`, bila `gradlew` belum ada, generate wrapper sekali:
   `gradle wrapper --gradle-version 8.7` (butuh Gradle terpasang), atau buka folder
   ini di Android Studio dan biarkan sync membuat wrapper.
3. Build debug: `./gradlew :app:assembleDebug`
   APK keluar di `app/build/outputs/apk/debug/app-debug.apk`.
4. Unit test JVM: `./gradlew :app:testDebugUnitTest`

Versi terkunci di `build.gradle.kts` / `app/build.gradle.kts`: AGP 8.5.2,
Kotlin 2.0.20, Compose BOM 2024.09.00, AndroidX WebKit 1.12.1 (multi-profile
sejak 1.9.0), Gradle 8.7 (`gradle/wrapper/gradle-wrapper.properties`).

## Uji gerbang isolasi di HP nyata (wajib sebelum dianggap berfungsi)

1. Tambah 2 akun, login akun berbeda di masing-masing.
2. Berpindah antar akun: sesi tidak tercampur, tidak diminta login ulang silang.
3. Hapus satu akun: membuka lagi akun itu (tambah ulang) mulai dari halaman login.
4. Di WebView lama tanpa MULTI_PROFILE: aplikasi menolak membuka akun dengan
   pesan perbarui Android System WebView — tidak pernah membuka profil bersama.

Belum dijual; rilis komersial menunggu persetujuan Awang (lihat PRODUCT-RESET).
