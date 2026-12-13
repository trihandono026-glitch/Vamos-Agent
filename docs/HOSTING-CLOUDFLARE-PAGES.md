# Hosting target: Cloudflare Pages Free (P3)

Keputusan arah P3: target hosting gratis adalah **Cloudflare Pages Free**,
bukan GitHub Pages. Alasan: repo GitHub ini **tetap private** (keputusan
Awang, tidak diubah Muse), dan GitHub Pages untuk repo private umumnya
membutuhkan plan berbayar. Cloudflare Pages dapat men-deploy dari repo
private pada tier gratis, jadi Zero-Cost First terjaga tanpa membuka repo.

## Status jujur (13 Desember 2026)

- **Belum ter-deploy.** Dokumen ini rencana target; belum ada akun/project
  Cloudflare yang dibuat atau dihubungkan oleh Muse, dan belum ada URL
  publik Vamos Agent dari repo ini.
- Workflow GitHub Pages (`docs/GITHUB-PAGES-WORKFLOW.md`) tetap disimpan
  sebagai **alternatif**, bukan blocker: jalurnya terhalang izin Workflows
  integrasi (403) dan batasan repo private, tetapi P3 tidak menunggu itu.
- Frontend yang akan di-deploy adalah folder `frontend/` statis
  (index.html + styles.css + storage.js + core.js + app.js), tanpa build
  step dan tanpa server berbayar.

## Privasi yang wajib dipahami

- Repo private **tidak** berarti website hasil deploy ikut private.
  URL Cloudflare Pages (`*.pages.dev`) pada dasarnya dapat dibuka siapa
  saja yang tahu alamatnya, kecuali ditambah proteksi akses terpisah.
- Karena itu frontend tidak boleh memuat token/API key/kredensial apa pun
  (memang tidak ada), dan data diskusi/keputusan tetap lokal di IndexedDB
  browser masing-masing — tidak ikut ter-upload ke hosting.
- Angka papan skor di frontend adalah catatan manual yang memang sudah
  dibagikan di UI; tinjau ulang isinya sebelum deploy publik.

## Langkah deploy (saat Awang menyetujui, P3.3)

1. Awang membuat/menghubungkan akun Cloudflare (tap pemilik akun) dan
   memberi akses repo private `trihandono026-glitch/Vamos-Agent`.
2. Buat project Pages: framework preset None, build command kosong,
   output directory `frontend`.
3. Jalankan test sebelum deploy: `node --test tests/unit/*.ts
   tests/integration/*.js` harus lulus.
4. Deploy, catat URL + commit yang dipakai, verifikasi di HP: UI tampil,
   data IndexedDB bertahan setelah reload, ekspor/impor JSON jalan.
5. Bila URL tidak boleh publik, putuskan proteksi akses sebelum membagikan
   alamatnya; jangan menganggap URL acak sebagai keamanan.

## Batasan tetap

- Tidak ada sinkronisasi antar-perangkat (data lokal per browser).
- Relay ChatGPT/Gemini tetap manual oleh Muse lewat browser, bukan API.
- Tunnel VPN/proxy belum aktif/terverifikasi; panel hanya konfigurasi.
- Migrasi data dari runtime Muse (Space) belum terjadi; data Space tidak
  ikut otomatis ke frontend ini (lihat `docs/RUNTIME-DECOUPLING-AUDIT.md`).
