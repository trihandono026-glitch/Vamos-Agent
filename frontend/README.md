# Frontend Vamos Agent (statis mandiri, P3)

Frontend statis tanpa build dan tanpa layanan berbayar:
`index.html` + `styles.css` + `storage.js` + `core.js` + `app.js` (vanilla).
Buka `index.html` langsung di browser, atau sajikan folder ini dengan
hosting statis gratis. Live di GitHub Pages (repo public, keputusan Awang):
https://trihandono026-glitch.github.io/Vamos-Agent/frontend/

## Isi

- UI gelap emas/teal mobile-first, tab Diskusi/Tim/Project/Keputusan/Kontrol
- Papan skor angka nyata terakhir dicatat manual (13 Des 2026), bukan live
- 10 peserta, 7 channel; instruksi membuat run diskusi + tugas relay
  (pending_relay → dispatched) lewat orkestrator P1, balasan ditempel
  manual lalu tervalidasi dan tersimpan sebagai pesan; kritik silang
  putaran 2 terbentuk otomatis sesuai policy
- Penyimpanan IndexedDB utama dengan schema versioning (`storage.js`);
  migrasi aman dari localStorage v1 (data lama tidak dihapus sebelum
  verifikasi baca-balik, salinan lama dipertahankan sebagai backup);
  impor JSON divalidasi penuh sebelum menimpa, impor gagal/corrupt tidak
  merusak data
- Tab Keputusan: evidence (support/objection/assumption/risk/unknown) dan
  bangun keputusan TACP deterministik (P2), sanggahan ditampilkan,
  status pending_human sampai Awang menyetujui
- Panel Network & Privacy: konfigurasi region/VPN/proxy tersimpan lokal,
  status **CONFIGURED · NOT CONNECTED** — tunnel belum aktif/terverifikasi,
  password proxy tidak disimpan
- Ekspor/impor JSON untuk backup dan pindah perangkat

## Status jujur (13 Desember 2026)

- Ini implementasi ulang mandiri, **bukan** ekspor UI Space runtime Muse
  (`muse-ai-war-room`); data Space tidak ikut otomatis — pindah lewat JSON.
- Tidak ada peserta AI yang menjawab otomatis dari halaman ini; relay tetap
  manual, bukan API, bukan real-time.
- `core.js` adalah **port browser** logika P1/P2 dari modul TS server,
  bukan impor langsung; aturan disamakan dan dijaga integration test
  (`tests/integration/frontend-flow.test.js`).
- GitHub Pages itu statis: tanpa backend/database bersama/sinkronisasi
  antar-perangkat/real-time; data IndexedDB hanya di browser ini.
  Cloudflare Pages (`docs/HOSTING-CLOUDFLARE-PAGES.md`) cadangan bila
  repo di-private lagi. Lihat `docs/RUNTIME-DECOUPLING-AUDIT.md`.

## Model 4 akun A/B/C/D + GM (13 Des 2026)

Tab **Akun & GM** (P6.2 GM Control Center): kartu Muse Account A/B/C/D
dengan tugas yang diedit Awang (akun tidak tahu tugasnya dari awal —
Awang yang menentukan), form tugas GM (tujuan/instruksi/output/kriteria)
yang membuat assignment lewat `GmDispatchLayer` (port browser P5) ke
state orkestrasi yang sama dengan diskusi — bukan state broadcast UI
kedua (broadcast lama dimigrasi ke assignment). Antrean assignment/task/
run, tombol teruskan relay, batalkan tugas (riwayat tetap), relay inbox
validator P5, dan laporan gabungan GM dari state itu. Sesi akun Muse
lain tidak tertampung di web statis ini; relay manual, bukan terkirim
otomatis/real-time. Semua ikut IndexedDB skema v3 + ekspor/impor JSON
tervalidasi relasi dan tanpa kredensial.
