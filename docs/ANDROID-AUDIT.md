# Audit Proyek Android Vamos Agent (P0)

Audit 13 Desember 2026, sebelum P2 Network Manager. Kesepakatan
Muse + ChatGPT: arsitektur jaringan final dibangun bertahap — P0 audit,
P2 Network Manager (konfigurasi vs status aktual dipisah jujur), endpoint
nyata hanya setelah disetujui Awang. Tidak ada layanan dibeli, tidak ada
klaim anti-ban/bebas pembatasan.

## Struktur

```
android/
  settings.gradle.kts        rootProject VamosAgent, include :app
  build.gradle.kts           AGP 8.5.2, Kotlin 2.0.20, Compose plugin
  gradle/wrapper/            Gradle 8.7
  app/build.gradle.kts       namespace/applicationId id.vamos.agent
  app/src/main/
    AndroidManifest.xml      1 activity, izin INTERNET saja
    java/id/vamos/agent/
      MainActivity.kt        UI Compose: daftar akun + layar WebView
      Accounts.kt            MuseAccount + AccountStore (metadata lokal)
      ProfileGate.kt         gerbang isolasi MULTI_PROFILE/ProfileStore
      Monitor.kt             strip monitor RAM/profil/sesi (angka nyata)
      network/               P2: NetworkManager, state, panel (baru)
    res/                     ikon adaptif orisinal, tema, warna, string
  app/src/test/              unit test JVM (JUnit 4)
```

- compileSdk/targetSdk 34, minSdk 26, Java/Kotlin target 17.
- Satu modul `:app`, satu activity (`MainActivity`, exported, launcher).
  `configChanges=orientation|screenSize|keyboardHidden` — rotasi tidak
  membuat ulang activity/WebView.
- Manifest minim: hanya `INTERNET`, `allowBackup=false`,
  `usesCleartextTraffic=false`. Tidak ada izin install paket, notifikasi,
  storage, atau VPN service. P2 tidak menambah izin: Network Manager
  adalah state machine + konfigurasi, belum tunnel.

## Dependensi

| Dependensi | Versi | Guna |
| --- | --- | --- |
| androidx.core:core-ktx | 1.13.1 | util AndroidX |
| androidx.activity:activity-compose | 1.9.2 | ComponentActivity + Compose |
| androidx.webkit:webkit | 1.12.1 | MULTI_PROFILE/ProfileStore (sejak 1.9.0) |
| Compose BOM | 2024.09.00 | ui, ui-graphics, material3 |
| junit (test) | 4.13.2 | unit test JVM |

Tidak ada library jaringan pihak ketiga, tidak ada analytics/tracker,
tidak ada SDK proxy/VPN. P2 murni Kotlin + Compose yang sudah ada.

## MULTI_PROFILE & ProfileStore

- `ProfileGate.isMultiProfileSupported()` memeriksa
  `WebViewFeature.MULTI_PROFILE` pada WebView perangkat. Fitur ini
  bergantung versi Android System WebView, bukan cuma versi Android.
- `attachProfile()` dipanggil sebelum `loadUrl` pertama:
  `ProfileStore.getOrCreateProfile("vamos_<id>")` lalu
  `WebViewCompat.setProfile`, diverifikasi nama profil terpasang sama.
- Bila tidak didukung atau verifikasi gagal: akun **ditolak dibuka**.
  Tidak ada fallback ke profil bersama — itu aturan produk yang tidak
  boleh dilanggar, karena sesi antar akun akan tercampur.
- `deleteProfile()` menghapus profil + sesi login akun itu; metadata
  akun dihapus terpisah dari `AccountStore`.
- Metadata akun (`Accounts.kt`) hanya id, nama, label tugas, waktu.
  Tidak ada password/cookie/token; sesi hidup di profil WebView.
  `allowBackup=false` menjaga metadata keluar dari backup perangkat.
- Gerbang isolasi wajib diuji di HP nyata (2 akun login berbeda, tutup
  aplikasi, buka lagi, sesi tidak tertukar) sebelum klaim apa pun —
  lihat `android/README.md`. Audit kode saja bukan bukti runtime.

## Lifecycle & RAM

- Hanya satu WebView hidup pada satu waktu: layar akun menggantikan
  daftar, `DisposableEffect` menghancurkan WebView saat keluar; sesi
  persisten di profil, bukan di RAM. Ini keputusan RAM yang disengaja —
  empat akun terkelola bukan empat WebView berjalan bersamaan.
- `Monitor.kt` membaca angka nyata: heap aplikasi, % RAM HP
  (ActivityManager), jumlah profil ada, sesi WebView aktif (0/1).
- State UI di `remember` (tidak persisten); metadata akun persisten di
  SharedPreferences JSON. Konfigurasi jaringan P2 mengikuti pola sama:
  persisten tanpa password, status aktual tidak pernah dipulihkan
  sebagai "terhubung" setelah restart.
- Risiko lifecycle yang belum ditangani (di luar P2): proses dibunuh
  Android saat WebView terbuka (state layar hilang, sesi profil aman);
  WebView renderer crash belum ada pemulihan khusus; unduhan file dan
  file-chooser di WebView belum didukung.

## Temuan untuk P2

1. Proxy WebView Android (`ProxyController`) berlaku se-proses, bukan
   per profil: proxy per akun berarti diganti saat akun dibuka, tunggu
   callback, baru muat halaman. P2 menyiapkan konfigurasi + state-nya;
   penerapan ke WebView menunggu endpoint disetujui Awang.
2. Format aturan proxy Android tidak membawa autentikasi; username hanya
   label, password tidak disimpan persisten/log/ekspor.
3. Status harus jujur berlapis: `configured` ≠ `applied` ≠ `verified`.
   "Terhubung" hanya dengan bukti runtime (mis. IP keluar teramati).
4. Emergency Disconnect dan auto-reconnect berbatas dimodelkan sebagai
   state machine teruji dulu, sebelum ada tunnel sungguhan.
