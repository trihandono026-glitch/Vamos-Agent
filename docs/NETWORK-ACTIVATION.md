# Aktivasi Proxy/VPN Vamos Agent — rencana nyata tanpa modal

Perintah Awang (13 Desember 2026): aktifkan proxy/vpn, inisiatif tinggi,
tanpa modal. Dokumen ini hasil riset + persiapan yang sudah dikerjakan.
**Status hari ini: tunnel BELUM aktif.** Yang sudah siap adalah modul
konfigurasi proxy per akun (`frontend/core.js`, teruji) dan rencana
aktivasi di bawah. Tidak ada klaim terhubung sebelum ada bukti runtime.

## Batas yang menentukan pilihan

1. **Web statis tidak bisa menjalankan VPN/proxy.** GitHub Pages hanya
   menyimpan konfigurasi. Tunnel sungguhan hanya mungkin di aplikasi
   Android (VpnService) atau aplikasi VPN terpisah di HP.
2. **Android hanya mengizinkan satu VPN aktif** per profil pengguna.
   Menyalakan VPN lain mematikan VPN sebelumnya. Jadi "VPN Vamos +
   WARP bersamaan" tidak mungkin; pilih satu jalur pada satu waktu.
3. **Proxy WebView Android berlaku se-proses, bukan per profil.**
   `ProxyController.setProxyOverride` mengatur semua WebView di aplikasi.
   Proxy per akun karena itu berarti: saat akun dibuka, proxy diganti ke
   konfigurasi akun itu (atau dibersihkan untuk akun langsung), tunggu
   callback selesai, baru muat halaman. Bukan empat proxy aktif bersamaan.
4. **Region muse.ai bukan cuma soal IP.** Akses Muse terikat akun Meta
   dan sinyal lokasi lain; VPN/proxy tidak menjamin region berubah dan
   memakai VPN untuk menyamarkan region bisa bertentangan dengan
   ketentuan Meta. Jalur di dokumen ini untuk keamanan koneksi dan
   pengelolaan akun milik sendiri, bukan janji pindah region.
5. **Tidak ada proxy publik acak.** Proxy gratis dari daftar publik bisa
   membaca metadata tujuan, menyisipkan konten, dan IP-nya kotor
   (CAPTCHA/penolakan login). Hanya endpoint milik sendiri atau layanan
   sah yang dipakai. Password proxy dan private key WireGuard tidak
   pernah masuk repo, frontend, atau ekspor JSON.

## Opsi sah tanpa modal (riset 13 Desember 2026)

| Opsi | Biaya | Per akun? | Pilih region? | Yang dibutuhkan |
| --- | --- | --- | --- | --- |
| Cloudflare WARP (aplikasi 1.1.1.1) | Tanpa modal, tanpa akun | Tidak, seluruh HP | Tidak, negara IP tetap negara asal | Install aplikasi resmi + izin VPN |
| Proton VPN Free | Tanpa modal, 1 perangkat | Tidak, seluruh HP | Tidak, negara dipilih acak aplikasi | Install aplikasi resmi + akun/guest + izin VPN |
| WireGuard endpoint sendiri | Tanpa modal bila server/router sudah ada | Tidak, satu tunnel; bisa khusus aplikasi Vamos | Ya, sesuai lokasi server | Endpoint sendiri + impor konfigurasi + izin VPN |
| Proxy per akun di Vamos Android | Tanpa modal bila proxy sah sudah ada | Ya, bergantian saat akun dibuka | Ya, sesuai lokasi proxy | Host/port proxy sah per akun |

### 1. Cloudflare WARP — aktivasi tercepat hari ini

Aplikasi resmi 1.1.1.1 dari Cloudflare: mode WARP mengenkripsi lalu
lintas HP lewat jaringan Cloudflare, tanpa akun dan tanpa batas data
untuk tingkat dasar. Batasnya tegas: tidak bisa memilih negara/server,
IP keluar tetap sesuai negara asal, jadi ini pengaman koneksi (Wi-Fi
publik, jaringan tidak tepercaya), bukan pemindah region dan bukan per
akun. WARP berjalan sebagai aplikasi VPN terpisah; ia tidak bisa
ditanam ke dalam Vamos dan tidak bisa jalan bersamaan dengan VPN lain.

Langkah aktivasi (tap Awang, ±2 menit): install "1.1.1.1" resmi
Cloudflare dari Play Store → buka → setujui ketentuan → aktifkan mode
WARP (bukan DNS saja) → setujui dialog izin VPN Android → verifikasi
status aplikasi menunjukkan terhubung. Matikan kembali dari aplikasi
yang sama bila ingin jalur langsung.

### 2. Proton VPN Free — alternatif tunnel terpisah

Tingkat gratis permanen: tanpa batas data, 1 perangkat terhubung,
server di 10 negara tetapi aplikasi yang memilih (acak, ada jeda
ganti server), tanpa P2P/streaming terjamin. Karena region tidak bisa
dipilih, tidak bisa dijanjikan negara tertentu untuk akun mana pun.
Sama seperti WARP: aplikasi terpisah, seluruh HP, satu VPN aktif.

### 3. WireGuard endpoint sendiri — kontrol penuh

Jalur paling terkendali bila Awang punya endpoint: VPS yang sudah ada,
router rumah dengan server WireGuard dan IP publik, atau VM gratis
(mis. Oracle Always Free, tetapi pendaftaran butuh verifikasi kartu
identitas — tap dan keputusan Awang, bukan tanpa syarat). Di Android,
tunnel WireGuard bisa dibatasi hanya untuk aplikasi Vamos
(per-app VPN), sehingga aplikasi lain tetap jalur langsung. Satu
tunnel aktif pada satu waktu: exit berbeda per akun berarti ganti
tunnel saat ganti akun, bukan empat tunnel bersamaan.

Konfigurasi WireGuard berisi private key: file `.conf`/QR hanya
diimpor di HP (aplikasi WireGuard resmi untuk sementara, atau Vamos
Android nanti), tidak pernah disimpan di repo/frontend/ekspor.

### 4. Proxy per akun di Vamos Android — sesuai model A/B/C/D

Sudah disiapkan sekarang di `frontend/core.js`:

- `setAccountNetwork(state, akun, {proxyType, host, port, username,
  regionLabel})` — validasi host (hostname/IPv4/IPv6, tanpa skema,
  path, atau kredensial di host), port 1–65535 (default HTTP 80,
  HTTPS 443, SOCKS 1080 mengikuti Android), jenis `http/https/socks`.
- Password/private key ditolak mentah; tidak ada yang disimpan.
- Status jujur: `not_configured` atau `configured_not_connected`.
  Status `connected` dari data tersimpan/impor diturunkan/ditolak —
  terhubung hanya boleh dinyatakan runtime Android dengan bukti.
- `proxyRuleForAccount()` menghasilkan aturan siap
  `ProxyConfig.Builder.addProxyRule("socks://host:port")` dengan
  lingkup `process_wide_switch_on_open`.
- Ekspor/impor JSON mempertahankan konfigurasi; impor berisi password
  atau klaim `connected` ditolak, data lama utuh.
- `NETWORK_ACTIVATION_OPTIONS` mengodekan tabel opsi di atas.

Batas jalur proxy: format aturan Android tidak membawa autentikasi,
jadi proxy yang wajib username/password belum didukung jalur ini
(username hanya label). Proxy HTTP melihat metadata tujuan koneksi
HTTPS; isi tetap terenkripsi TLS, tetapi operator proxy tetap pihak
yang dipercaya — alasan proxy publik acak dilarang. IP proxy bersama
juga bisa memicu pemeriksaan keamanan saat login muse.ai.

## Urutan aktivasi

1. **Hari ini (tap Awang):** pilih WARP untuk pengaman koneksi langsung
   pakai, atau lewati bila tujuannya region/per akun — WARP tidak
   menjawab dua kebutuhan itu.
2. **Spike Android proxy:** di aplikasi Vamos Android, saat akun dibuka:
   cek dukungan `PROXY_OVERRIDE`, terapkan aturan akun itu (atau
   `clearProxyOverride` untuk akun langsung), tunggu callback, baru
   muat muse.ai. Uji dengan proxy sah milik sendiri; tanpa endpoint,
   spike hanya membuktikan pergantian aturan, bukan koneksi.
3. **WireGuard bila endpoint tersedia:** impor konfigurasi di HP,
   batasi ke aplikasi Vamos, uji ganti tunnel antar akun.
4. **Verifikasi sebelum status connected:** VPN/proxy diterapkan
   runtime + IP keluar teramati berubah sesuai jalur + akun terbuka
   normal. Tanpa tiga bukti itu status tetap
   `configured_not_connected` di semua tampilan dan bahan jualan.

## Yang butuh tap/keputusan Awang

- Install aplikasi VPN resmi (WARP/Proton) dan setujui izin VPN Android.
- Bila mau endpoint sendiri: sediakan server/router, atau setujui
  pendaftaran VM gratis yang meminta verifikasi kartu identitas.
- Bila mau proxy per akun: sediakan host/port proxy sah milik sendiri
  per akun (tanpa password; proxy wajib auth belum didukung).
- Keputusan tujuan: pengaman koneksi (WARP cukup), region tertentu
  (butuh endpoint/proxy di region itu + cek ketentuan Meta), atau
  pemisahan jalur per akun (proxy per akun di Android).

## Sumber

- ProxyController AndroidX WebKit (se-proses, semua WebView):
  https://developer.android.com/reference/androidx/webkit/ProxyController
- ProxyConfig.Builder (format aturan HTTP/HTTPS/SOCKS + port default):
  https://developer.android.com/reference/androidx/webkit/ProxyConfig.Builder
- Cloudflare WARP tidak memilih negara:
  https://www.techspot.com/downloads/7947-cloudflare-warp.html
- Proton VPN Free (1 perangkat, negara acak):
  https://learn.larely.com/security/proton-vpn-free-plan-limits-and-how-to-use-it/
- WireGuard Android butuh server/endpoint + izin pengguna, satu VPN:
  https://www.computerandmobile.com/how-to-make-vpn-app-android-studio/
