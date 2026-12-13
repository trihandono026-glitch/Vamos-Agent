# Network Per Account (P4.0 audit + P4.1 spike)

Keputusan Awang (13 Desember 2026): **VPN/proxy dibuat per akun saja**,
bukan global — supaya tidak semua akun langsung memakai VPN/proxy.
Tiap akun punya mode (Normal/Proxy/Tunnel), on/off, dan emergency
disconnect sendiri. Mengubah satu akun tidak boleh menyentuh akun lain.
Tidak ada endpoint berbayar yang diintegrasikan; status selalu jujur.

## P4.0 — Audit struktur proses Android (sebelum spike)

Keadaan sebelum P4.1:

- `AndroidManifest.xml`: satu activity (`MainActivity`, launcher),
  tanpa `android:process` — semua berjalan di proses utama
  `id.vamos.agent`. Izin hanya `INTERNET`, `allowBackup=false`,
  `usesCleartextTraffic=false`.
- WebView dibuat di proses utama (`AccountWebScreen` di
  `MainActivity.kt`), profil per akun via AndroidX WebKit
  `ProfileStore`/`MULTI_PROFILE` (`ProfileGate.kt`), dipasang sebelum
  `loadUrl` pertama. Bila MULTI_PROFILE tidak didukung, akun ditolak
  dibuka (tidak ada fallback profil bersama).
- Tidak ada `WebView.setDataDirectorySuffix` di mana pun; semua profil
  hidup di data directory default proses utama.
- Tidak ada pemakaian `ProxyController` sama sekali. P2 Network Manager
  baru state machine + konfigurasi per akun (`network/NetworkManager.kt`),
  belum diterapkan ke runtime WebView.
- Temuan kunci yang menentukan arsitektur: **`ProxyController
  .setProxyOverride()` berlaku untuk semua WebView dalam satu proses**,
  bukan per WebView/ProfileStore. Proxy per akun yang nyata karena itu
  butuh proses browser terpisah per slot akun. Android juga melarang dua
  proses memakai WebView dengan data directory yang sama, jadi tiap
  proses browser wajib `setDataDirectorySuffix` sendiri sebelum WebView
  pertama dibuat di proses itu.

## P4.1 — Spike dua proses WebView

Diagram proses setelah spike:

```
Proses utama  id.vamos.agent
  MainActivity — daftar akun, tambah/ubah/hapus, Network & Security
  TIDAK pernah membuat WebView
        │  Intent (id akun + konfigurasi proxy ter-redaksi, tanpa password)
        ├──────────────────────────────┐
        ▼                              ▼
Proses :browser_a                Proses :browser_b
  AccountBrowserActivityA          AccountBrowserActivityB
  data dir suffix "browser_a"      data dir suffix "browser_b"
  ProfileStore slot A              ProfileStore slot B
  ProxyController slot A           ProxyController slot B
  AccountNetworkControl akun       AccountNetworkControl akun
```

- Akun dipin ke satu slot secara stabil (`BrowserSlots.slotFor`,
  hash id akun mod 2). Dua akun di slot berbeda bisa jalan bersamaan
  dengan mode/proxy berbeda; akun yang berbagi slot bergantian di
  proses yang sama (proxy override diganti/dibersihkan saat akun dibuka
  dan mode dipilih). Naik ke empat akun bersamaan = deklarasi
  `:browser_c`/`:browser_d` + biaya RAM per proses hidup — langkah
  lanjutan yang disengaja, bukan diam-diam.
- `VamosApplication.onCreate` mendeteksi nama proses dan memasang
  `WebView.setDataDirectorySuffix("browser_a"|"browser_b")` sebelum ada
  WebView di proses itu. Proses utama tidak memasang suffix dan tidak
  membuat WebView.
- Kontrol per akun di layar browser (`AccountNetworkControl`, murni
  Kotlin, teruji JVM):
  - **Normal** — koneksi langsung; proxy override proses ini dibersihkan
    dulu, baru halaman dimuat.
  - **Proxy** — konfigurasi akun ini diterapkan via `ProxyController`
    di proses akun ini saja; halaman dimuat hanya setelah callback
    penerapan. Status jujur "proxy aktif di proses akun ini (belum
    terverifikasi)" — belum ada bukti IP keluar, jadi tidak diklaim
    terverifikasi. Tanpa konfigurasi atau WebView tidak mendukung
    `PROXY_OVERRIDE`: **fail closed**, halaman ditahan.
  - **Tunnel** — belum ada endpoint yang disetujui/dibeli: status
    "tunnel belum dikonfigurasi", halaman ditahan. Tidak ada fallback
    diam-diam ke koneksi langsung.
  - **Matikan/Nyalakan** — on/off jaringan akun ini saja.
  - **Emergency Disconnect** — per akun: hentikan muatan, bersihkan
    proxy override proses ini, tahan halaman sampai pemilik menekan
    "Aktifkan lagi". Akun di slot lain tidak terpengaruh.
- Hapus akun: profil hidup di data directory slotnya, jadi penghapusan
  dijalankan di proses slot itu (`deleteProfileIntent`), bukan proses
  utama. Monitor di proses utama tidak lagi menanyakan `ProfileStore`.
- Password proxy tidak pernah menyeberang intent, tidak dipersist,
  tidak di-log (aturan P2 tetap). Aturan proxy AndroidX tidak membawa
  autentikasi; username hanya label, proxy ber-autentikasi tidak
  diklaim bekerja.

### Daftar file

| File | Peran |
| --- | --- |
| `android/.../network/PerAccountNetwork.kt` | State machine per akun + `BrowserSlots` (baru) |
| `android/.../VamosApplication.kt` | Deteksi proses + `setDataDirectorySuffix` (baru) |
| `android/.../browser/AccountBrowserActivity.kt` | Activity slot A/B, UI kontrol, `ProxyController` (baru) |
| `android/app/src/main/AndroidManifest.xml` | `android:name` aplikasi + 2 activity `android:process` |
| `android/.../MainActivity.kt` | Buka/hapus akun via intent slot; WebView keluar dari proses utama |
| `android/.../Monitor.kt` | Jumlah profil dari jumlah akun, bukan `ProfileStore` |
| `android/.../network/PerAccountNetworkTest.kt` | Unit test isolasi per akun + fail-closed (baru) |
| `docs/NETWORK-PER-ACCOUNT.md` | Dokumen ini |

## Persistensi + auto-reconnect per akun (syarat Awang, 13 Des 2026)

Syarat Awang: proxy/tunnel per akun **otomatis mencari endpoint yang
dikonfigurasi dan reconnect sendiri**; menutup APK atau meninggalkan
aplikasi **tidak mengubah/mengganggu akun yang sudah disetting**
proxy/tunnel-nya.

- **Pengaturan persisten per akun** (`AccountNetworkSettings`): mode
  (Normal/Proxy/Tunnel), on/off, auto-reconnect on/off, dan latch
  emergency disconnect disimpan per `accountId`
  (`AccountNetworkSettingsStore`, satu file SharedPreferences per slot
  browser supaya hanya proses slot itu yang menulis; `commit()` agar
  perubahan selamat walau APK langsung ditutup). Menyimpan satu akun
  tidak menyentuh pengaturan akun lain di slot yang sama.
- **Dipulihkan saat dibuka**: pengaturan tersimpan menang atas mode awal
  dari intent. Akun Proxy langsung menerapkan lagi endpoint yang
  dikonfigurasi (`ProxyApplying` → diterapkan, belum terverifikasi);
  akun Off tetap off; latch emergency tetap terkunci sampai pemilik
  menekan "Aktifkan lagi". Yang dipersist hanya pengaturan yang
  diinginkan pemilik — tidak pernah klaim "terhubung", password,
  cookie, atau sesi.
- **Auto-reconnect berbatas**: kegagalan menerapkan endpoint atau
  koneksi halaman utama putus saat proxy aktif menjadwalkan retry ke
  **endpoint yang sama** (bukan acak/ganti lokasi) dengan kebijakan
  `ReconnectPolicy` (maks 3x, jeda 2/5/15 detik), halaman ditahan
  selama reconnect (tidak ada fallback diam-diam ke koneksi langsung).
  Berhasil → hitungan attempt reset. Habis → fail closed dengan alasan.
  Sakelar "Auto-reconnect: ON/OFF" per akun di layar browser, ikut
  persisten.
- **Pembatalan aman**: Matikan/Emergency Disconnect/ganti mode
  menaikkan `reconnectGeneration`; retry terjadwal generasi lama tidak
  akan pernah jalan. Menutup layar/APK hanya membatalkan timer proses
  itu — pengaturan di disk tidak diubah.
- File: `network/AccountNetworkSettings.kt` (model + codec murni),
  `network/PerAccountNetwork.kt` (restore/snapshot/reconnect),
  `network/NetworkStore.kt` (`AccountNetworkSettingsStore`),
  `browser/AccountBrowserActivity.kt` (muat/simpan pengaturan, timer
  reconnect, deteksi putus di `onReceivedError`),
  `network/AccountNetworkPersistenceTest.kt` (test tutup-buka,
  reconnect berbatas, pembatalan, isolasi akun).

## Batas jujur spike ini

- **Sesi lama tidak ikut pindah.** Profil yang dulu dibuat di data
  directory proses utama tidak terlihat dari proses browser; tiap akun
  login ulang sekali di slotnya. Ini konsekuensi isolasi proses, bukan
  bug — dan tidak ada jalan pintas yang aman untuk memindahkan cookie.
- **Belum terverifikasi di HP nyata.** Unit test JVM + build membuktikan
  state machine dan kompilasi; isolasi dua proses, penerapan proxy, dan
  perilaku RAM wajib diuji di perangkat (dua akun beda slot, mode beda,
  emergency disconnect satu akun, akun lain tetap jalan) sebelum klaim
  apa pun ke pengguna.
- **Proxy belum terverifikasi jalurnya.** "Diterapkan" ≠ IP keluar
  berubah; verifikasi butuh endpoint sah milik pemilik dan pengamatan
  IP keluar. Tanpa endpoint, mode Proxy hanya bekerja bila pemilik
  mengisi konfigurasi proxy sahnya sendiri di Network & Security.
- **Tunnel belum ada.** Mode Tunnel sengaja fail-closed sampai endpoint
  disetujui Awang. Tidak ada layanan dibeli, tidak ada proxy publik
  acak, tidak ada klaim anti-ban/bebas pembatasan.
- SharedPreferences metadata ditulis proses utama saja; konfigurasi
  proxy menyeberang ke proses browser lewat intent ter-redaksi, jadi
  tidak ada baca-tulis prefs lintas proses yang rawan basi.
- **Android bisa membunuh proses background.** Persistensi menjamin
  pengaturan akun tidak berubah dan dipulihkan saat akun dibuka lagi,
  bukan menjamin proses browser/proxy tetap hidup saat APK ditutup
  atau HP menghemat baterai: proxy override adalah state runtime
  proses, jadi setelah proses mati ia diterapkan ulang otomatis saat
  akun dibuka. Reconnect hanya berjalan selama proses akun itu hidup;
  tidak ada foreground service yang dijanjikan di spike ini.

## P0–P1 Zero-Cost Per-Account Network (13 Des 2026)

Keputusan Awang: tanpa biaya, tanpa proxy publik acak, tanpa endpoint
berbayar. Proxy/tunnel per akun saja, otomatis reconnect, menutup APK
atau meninggalkan aplikasi tidak mengganggu akun yang sudah disetting.

### Route jujur terpisah

| Route | Arti | Biaya | IP keluar |
| --- | --- | --- | --- |
| `DIRECT` | WebView koneksi langsung, tanpa forwarder | 0 | perangkat ini |
| `LOCAL_PROXY` | Forwarder loopback per akun dial target sendiri | 0 | **tetap perangkat ini — bukan VPN, region tidak berubah** |
| `UPSTREAM_PROXY` | Forwarder chain ke upstream milik pemilik yang disetujui (HTTP CONNECT/SOCKS5) | endpoint pemilik | upstream itu (belum terverifikasi sampai diamati) |
| `TUNNEL` | Belum ada endpoint tunnel disetujui | — | halaman ditahan (fail closed) |

### P1 — Proxy lokal loopback per akun

- Forwarder HTTP nyata (`network/LoopbackProxy.kt`, java.net murni,
  teruji socket JVM): bind **127.0.0.1 saja**, lane tetap per akun
  **A=18081, B=18082, C=18083, D=18084** (lane = posisi akun di daftar).
  CONNECT tunneling + HTTP absolute-URI; upstream HTTP CONNECT dan
  SOCKS5 (auth hanya dari memori, password tidak dipersist/di-log/
  menyeberang intent). Upstream HTTPS (TLS ke proxy) belum didukung dan
  gagal jujur, tidak diklaim jalan.
- WebView proses slot akun menunjuk `ProxyController` ke
  `http://127.0.0.1:<port lane>`; on/off, mode, dan emergency disconnect
  per akun — mematikan satu akun hanya menghentikan forwarder akun itu.
- **Supervisor foreground service** (`NetworkSupervisorServiceA/B`,
  satu per proses slot, `dataSync`, notifikasi terlihat
  "… — bukan VPN") menjaga forwarder tetap hidup saat layar akun/APK
  ditinggalkan. `START_STICKY`: proses yang dibunuh Android dan
  direstart menyambung lagi ke endpoint yang sama yang disetujui.
- **Auto-reconnect berbatas** (`ReconnectPolicy`, maks 3x, jeda
  2/5/15 detik) hanya ke endpoint/port yang sama yang dikonfigurasi;
  tidak pernah mencari proxy publik/acak, tidak ganti lokasi diam-diam.
  Habis → fail closed, halaman ditahan, tidak fallback direct diam-diam.
- **Konfigurasi persisten**: pengaturan kartu akun (route/on-off/
  auto-reconnect/emergency/lane) disimpan `commit()` di proses utama
  (`AccountNetworkCardStore`), pengaturan slot di proses browser;
  yang lebih baru menang saat akun dibuka (`mergeAccountNetworkSettings`,
  seri → latch emergency menang). Membuka aplikasi memulihkan akun
  ber-route aktif otomatis lewat supervisor.
- **UI pengaturan jaringan di kartu tiap akun** (MainActivity):
  chip Direkt/Lokal/Upstream/Tunnel, label lane+port+route, Matikan/
  Nyalakan, Auto-reconnect ON/OFF, Emergency Disconnect/Aktifkan lagi,
  penjelasan jujur per route. Layar browser punya kontrol yang sama.
- Izin baru hanya `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_DATA_SYNC`,
  `POST_NOTIFICATIONS` (diminta saat mengaktifkan route). Tetap tanpa
  izin install paket/storage/kontak dan tanpa VpnService.

### Batas jujur P1

- **Loopback bukan VPN.** `LOCAL_PROXY` tidak mengubah IP/region dan
  tidak menyembunyikan koneksi dari jaringan; nilainya isolasi jalur
  per akun + fondasi chain upstream yang sah. Tidak ada klaim
  anti-ban/bebas pembatasan, dan ini tidak membuka gerbang wilayah
  built-in video Muse (lihat `docs/VIDEO-403-AUDIT.md`).
- **Force stop tidak dijamin.** Supervisor + persistensi membuat
  forwarder bertahan saat aplikasi ditinggalkan/ditutup biasa dan
  dipulihkan saat dibuka lagi; force stop, pembatasan baterai agresif,
  atau Android membunuh proses bisa menghentikannya sampai aplikasi
  dibuka kembali. Itu batas platform, tidak dijanjikan sebaliknya.
- Maksimal 4 lane bersamaan (A–D); akun kelima berbagi lane dan bind
  port yang bentrok gagal fail-closed, bukan diam-diam direct.
- Dua slot proses browser tetap: akun se-slot bergantian membuka
  WebView, forwarder per akun tetap terpisah port-nya.
- Belum terverifikasi di HP nyata: FGS/notifikasi, perilaku baterai,
  dan IP keluar upstream wajib diuji di perangkat sebelum klaim apa pun.
