# Frontend Vamos Agent (statis mandiri, P3)

Frontend statis tanpa build dan tanpa layanan berbayar:
`index.html` + `styles.css` + `app.js` (vanilla). Buka `index.html` langsung
di browser, atau sajikan folder ini dengan hosting statis gratis.

## Isi

- UI gelap emas/teal mobile-first, tab Diskusi/Tim/Project/Keputusan/Kontrol
- Papan skor angka nyata terakhir dicatat manual (13 Des 2026), bukan live
- 10 peserta, 7 channel, compose pesan tersimpan lokal (localStorage)
  berstatus **menunggu diteruskan** (relay manual oleh Muse lewat browser)
- Panel Network & Privacy: konfigurasi region/VPN/proxy tersimpan lokal,
  status **CONFIGURED · NOT CONNECTED** — tunnel belum aktif/terverifikasi,
  password proxy tidak disimpan
- Ekspor/impor JSON untuk backup dan pindah perangkat

## Status jujur (13 Desember 2026)

- Ini implementasi ulang mandiri, **bukan** ekspor UI Space runtime Muse
  (`muse-ai-war-room`); data Space tidak ikut otomatis — pindah lewat JSON.
- Tidak ada peserta AI yang menjawab otomatis dari halaman ini; relay tetap
  manual, bukan API, bukan real-time.
- Modul orkestrasi P1 dan Decision Engine P2 belum terpasang ke frontend ini.
- Workflow GitHub Pages disiapkan di `docs/GITHUB-PAGES-WORKFLOW.md` (push folder workflow ditolak integrasi 403, izin Workflows belum ada), dan repo
  private umumnya butuh plan berbayar untuk Pages; visibilitas repo adalah
  keputusan Awang dan tidak diubah Muse. Lihat
  `docs/RUNTIME-DECOUPLING-AUDIT.md`.
