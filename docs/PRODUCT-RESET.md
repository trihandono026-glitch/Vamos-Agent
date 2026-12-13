# Vamos Agent — Product Reset (13 Desember 2026)

Keputusan Awang: Vamos Agent diarahkan ulang menjadi **pengelola akun Muse yang simple** —
satu aplikasi untuk membuka dan berpindah antar akun Muse tanpa pindah-pindah aplikasi.
Bukan markas rumit di permukaan. Rencananya dijual **bila cocok dan setelah Awang menyetujui**;
sampai persetujuan itu, tidak ada penjualan, promosi, atau klaim pendapatan.

## Yang dilihat pengguna (simple)

1. Daftar akun Muse miliknya sendiri, satu baris besar per akun — ketuk, langsung masuk.
2. Tambah / ganti nama / hapus akun dari layar yang sama.
3. Status jujur per akun: belum dibuka, terakhir dibuka kapan, profil terisolasi atau tidak.
4. Strip monitor kecil: RAM aplikasi, jumlah profil, sesi WebView aktif.
5. Kuota ditampilkan **hanya bila ada sumber yang terbukti**. Selama belum ada sumber resmi
   yang terhubung, tampilannya berbunyi "Kuota belum tersedia" — bukan angka karangan,
   bukan hasil scraping yang belum diaudit.

Selesai. Tidak ada war room, scoreboard, panel jaringan, atau formulir tugas di permukaan.

## Yang tersembunyi di belakang (kelebihan Vamos)

Fondasi yang sudah dibangun dan teruji (47 test) tidak dibuang; ia turun menjadi lapisan
di belakang kesederhanaan:

- **Label tugas per akun** (opsional, kecil): Awang menentukan tugas akun A/B/C/D,
  Muse GM yang membroadcast dan menangani semuanya saat Awang off.
- **Account Registry + Slot Manager (P4.1)**: identitas/tugas/antrean/riwayat terisolasi
  per slot; status `connected` hanya dengan bukti, bukan klaim.
- **GM Dispatch + Relay Inbox (P5)** dan **persistensi snapshot (P6.1/P6.2)**:
  assignment, validasi respons, laporan gabungan yang mempertahankan perbedaan pendapat.

Lapisan ini tidak mengotori layar utama. Ia muncul hanya saat dibutuhkan (label tugas,
status), dan menjadi pembeda produk — bukan beban pengguna.

## Pemangkasan UI (dari War Room ke pengelola akun)

| Sebelumnya (web War Room) | Sekarang (produk simple) |
| --- | --- |
| 7 channel diskusi, peserta ChatGPT/Gemini | Dihapus dari permukaan; diskusi tetap urusan GM di belakang |
| Scoreboard project, status 6 project | Dihapus; bukan urusan pengelola akun |
| Panel Network & Privacy VPN/proxy | Dihapus dari permukaan; tunnel belum terbukti, tidak dijanjikan |
| Room Controls, TACP panel, keputusan | Turun ke lapisan GM tersembunyi |
| Broadcast form + antrean tugas besar | Menyusut jadi label tugas opsional per akun |
| 10 kartu peserta | Daftar akun Muse milik pengguna saja |

Web yang sudah live tetap ada sebagai fondasi/arsip kerja GM; **wajah produk adalah aplikasi
Android simple** di `android/`.

## Diferensiasi vs muse-multi (tidak meniru)

muse-multi (peraja, MIT) adalah referensi pola teknis, bukan cetakan. Vamos berbeda:

- **Pengalaman**: muse-multi = dompet kartu geser (swipe deck + grid mini + bottom nav 5 tab).
  Vamos = **daftar lintasan vertikal** satu layar: baris akun besar, ketuk untuk masuk,
  tanpa geser kartu, tanpa tab. Identitas visual orisinal Vamos: latar tinta gelap,
  aksen sinyal amber, label monospace, lencana huruf kotak membulat — bukan kartu hijau,
  bukan maskot, bukan tema terang muse-multi.
- **Fungsi**: muse-multi berhenti di wadah login + kuota + monitor. Vamos menambahkan
  lapisan GM tersembunyi (tugas per akun, broadcast, antrean, laporan) yang tidak dimiliki
  wadah login biasa.
- **Keamanan bawaan**: `allowBackup=false`, hanya izin INTERNET, tanpa izin install paket /
  auto-update APK pihak ketiga, tanpa notifikasi. Sesi tiap akun terisolasi per profil
  WebView; aplikasi tidak menyimpan password/cookie/token di penyimpanannya sendiri.
- **Kejujuran status**: kuota dan status koneksi tidak dikarang. Belum ada sumber =
  dinyatakan belum tersedia.

Kode muse-multi tidak disalin. Pola isolasi profil memakai API publik AndroidX WebKit
(`ProfileStore` / `MULTI_PROFILE`), yang memang disediakan Google untuk keperluan ini.

## Gerbang isolasi profil (wajib, tidak bisa ditawar)

1. Setiap akun = satu profil WebView AndroidX terpisah (`ProfileStore.getOrCreateProfile`
   dengan nama profil stabil per akun). Cookie, localStorage, dan data situs terisolasi
   antar akun oleh WebView itu sendiri.
2. Profil dipasang ke WebView **sebelum** halaman pertama dimuat
   (`WebViewCompat.setProfile`), tidak pernah sesudah login.
3. **Bila perangkat/WebView tidak mendukung `MULTI_PROFILE`, aplikasi menolak membuka akun**
   dan menampilkan pesan untuk memperbarui Android System WebView. Aplikasi tidak pernah
   jatuh ke profil default bersama — itu akan mencampur sesi antar akun.
4. Hapus akun = hapus profilnya (`ProfileStore.deleteProfile`) beserta metadata lokalnya,
   setelah konfirmasi. Tidak ada sisa sesi akun yang sudah dihapus.
5. Metadata lokal hanya: id, nama tampilan, label tugas opsional, waktu dibuat/terakhir
   dibuka. Tidak ada password, cookie, atau token di penyimpanan aplikasi.
6. Login tetap tap pemilik di halaman muse.ai di dalam profilnya masing-masing.
   Aplikasi tidak mengisi kredensial dan tidak membaca isi sesi.

## Batas jujur saat ini

- Source Android minimal selesai di `android/`; **APK belum dibangun di VM ini**
  (tidak ada Java/Android SDK di VM) — build mengikuti `android/README.md`, lalu uji
  gerbang isolasi di HP nyata sebelum dianggap berfungsi.
- Kuota token: belum ada sumber resmi terhubung → ditampilkan belum tersedia.
- Relay/broadcast GM masih manual lewat Muse; tidak ada klaim pengiriman otomatis
  ke akun lain dari dalam aplikasi.
- VPN/proxy: tidak ada di produk simple; tidak dijanjikan.
- Kepatuhan ketentuan Muse untuk banyak akun milik sendiri perlu dicek sebelum rilis
  komersial; produk diposisikan untuk mengelola akun milik pengguna sendiri, bukan
  rotasi kuota/farming.

## Gerbang sebelum dijual

1. APK terbangun dan gerbang isolasi profil lulus uji di HP nyata (login 2 akun,
   berpindah, sesi tidak tercampur; hapus akun menghapus sesinya).
2. Awang memakai sendiri dan menyetujui menjual.
3. Validasi pasar + harga premium sekali bayar diputuskan setelah bukti pakai,
   janji hanya fitur terbukti, tanpa bahasa gratisan.
