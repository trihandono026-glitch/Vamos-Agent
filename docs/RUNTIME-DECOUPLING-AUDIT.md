# Audit Pelepasan dari Runtime Muse (P3)

Tanggal audit: 13 Desember 2026. Prinsip: Zero-Cost First — tanpa API berbayar,
tanpa server/database berbayar, tanpa modal.

## Keadaan saat ini (jujur)

- UI web Vamos Agent yang dipakai Awang berjalan di runtime Muse sebagai
  Space `muse-ai-war-room` (header: Vamos Agent), **bukan** dari repo ini.
- Data pesan diskusi, keputusan TACP, status project, dan pengaturan
  (termasuk konfigurasi Network & Privacy) tersimpan di runtime Muse.
- Source code UI runtime tersebut **tidak diekspor** ke repo ini dan tidak
  bisa dibangun ulang dari repo. Repo berisi dokumentasi, kontrak tipe
  (`shared/types/`), modul orkestrasi P1 (`server/orchestration/`,
  `server/providers/relay/`), Decision Engine P2 (`server/decisions/`), dan
  mulai P3 ini frontend statis mandiri (`frontend/`).
- Frontend statis P3 adalah **implementasi ulang mandiri** (HTML/CSS/JS
  vanilla, tanpa build), bukan ekspor UI runtime. Tampilannya meniru arah
  desain yang sama (gelap emas/teal, mobile-first), datanya lokal di browser.

## Ketergantungan pada runtime Muse

| Fungsi | Bergantung runtime? | Keterangan |
|---|---|---|
| Menampilkan UI War Room versi Space | Ya | Hanya ada di runtime Muse |
| Menyimpan pesan/keputusan/project/pengaturan versi Space | Ya | Data di penyimpanan runtime |
| Relay pesan ke ChatGPT/Gemini | Ya | Muse meneruskan lewat browser pada sesi login yang ada; bukan API, bukan real-time |
| Menjalankan modul P1/P2 | Tidak | TypeScript murni, unit test jalan lokal/CI |
| Frontend statis `frontend/` | Tidak | File statis, data localStorage browser |
| Ekspor/impor JSON | Tidak | File lokal pengguna |

## Fitur placeholder / belum nyata

- **Tunnel VPN/proxy belum aktif dan belum terverifikasi.** Panel Network &
  Privacy hanya menyimpan konfigurasi (region, protokol, profil, host/port/
  username proxy; password tidak disimpan). Halaman web tidak menjalankan
  VPN sungguhan dan tidak memindahkan region Muse.
- **Relay manual.** Pesan yang ditulis di UI berstatus menunggu diteruskan
  Muse lewat browser; tidak ada peserta AI yang menjawab otomatis dari
  halaman ini. Status peserta "relay manual" bukan koneksi API.
- **Papan skor** menampilkan angka nyata terakhir yang dicatat manual
  (13 Des 2026), bukan data live dari platform.
- Modul P1 (orkestrasi) dan P2 (decision engine) **belum terhubung** ke UI
  mana pun; keduanya fondasi teruji unit test, siap dipasang saat backend
  mandiri ada.

## Pemetaan UI ke modul P1/P2

| Bagian UI | Modul repo | Status |
|---|---|---|
| Tab Diskusi, channel, compose | `shared/types/participant.ts`, `server/orchestration/` (P1) | UI statis menyimpan lokal; orkestrator belum terpasang |
| Status peserta | `ParticipantStatus`, `ManualRelayAdapter` | Label jujur relay manual |
| Tab Keputusan (TACP) | `server/decisions/` (P2), `shared/types/evidence.ts` | UI menampilkan catatan; builder/validator belum terpasang di browser |
| Tab Project, papan skor | — | Data manual tercatat, diperbarui tangan |
| Tab Kontrol / Network & Privacy | `docs/SECURITY.md` | Konfigurasi lokal, tunnel belum terverifikasi |
| Ekspor/impor JSON | `server/decisions/decision-store.ts` (format sejalan) | Jalan di frontend statis |

## Risiko migrasi

1. **Data runtime tidak ikut pindah otomatis.** Pesan/keputusan di Space
   runtime Muse harus diekspor manual (JSON) lalu diimpor ke frontend
   statis; belum ada jembatan otomatis.
2. **Penyimpanan browser rapuh.** localStorage/IndexedDB bisa hilang bila
   data browser dibersihkan atau ganti perangkat — ekspor JSON berkala wajib.
3. **Relay tetap manual.** Tanpa API berbayar, jawaban ChatGPT/Gemini tetap
   lewat browser oleh Muse; frontend statis tidak mengubah itu.
4. **GitHub Pages pada repo private.** Repo ini private; GitHub Pages untuk
   repo private umumnya butuh plan berbayar, sedangkan repo public bisa
   memakai Pages gratis. **Visibilitas repo tidak diubah oleh Muse** —
   keputusan public/private dan konsekuensi privasinya milik Awang.
   Workflow Pages disiapkan di `docs/GITHUB-PAGES-WORKFLOW.md`, tetapi belum
   terpasang: integrasi GitHub menolak push folder `.github/workflows/`
   (403, izin Workflows belum diberikan) dan deploy bisa gagal selama repo
   private tanpa plan yang mendukung.
5. **Dua UI bisa divergen.** Space runtime dan frontend statis adalah dua
   implementasi; perubahan fitur harus dicatat di keduanya atau salah satu
   dinyatakan sumber utama.
6. **Tidak ada sinkronisasi antar-perangkat** pada jalur gratis ini; data
   lokal per browser.

## Jalur keluar (gratis)

1. Frontend statis `frontend/` jalan dari file lokal atau hosting statis
   gratis (GitHub Pages bila visibilitas/plan memungkinkan).
2. Data berpindah lewat ekspor/impor JSON.
3. P1/P2 dipasang ke frontend (bundling vanilla) atau backend gratis bila
   kelak ada, tanpa mengubah kontrak tipe.
4. APK menyusul hanya bila web terbukti kepakai (lihat
   `docs/ANDROID-ROADMAP.md`); VPN sungguhan butuh Android VpnService.

## Update P3.1+P3.2 (13 Desember 2026)

- Frontend kini menyimpan data di **IndexedDB** (`frontend/storage.js`,
  schema versioning) dengan migrasi aman dari localStorage v1: data lama
  tidak dihapus sebelum verifikasi baca-balik, salinan lama dipertahankan
  sebagai backup. Impor JSON divalidasi penuh sebelum menimpa.
- Logika P1/P2 terhubung ke frontend lewat **port browser**
  (`frontend/core.js`), bukan impor langsung modul TS server: run diskusi,
  tugas pending_relay/dispatched, respons tervalidasi menjadi pesan,
  evidence menjadi keputusan pending_human.
- Target hosting berubah ke **Cloudflare Pages Free** dengan repo tetap
  private; website hasil deploy tidak otomatis private; belum ter-deploy.
  Workflow GitHub Pages hanya alternatif, bukan blocker.
  Lihat `docs/HOSTING-CLOUDFLARE-PAGES.md`.
- **Migrasi data runtime Muse belum terjadi**: pesan/keputusan di Space
  `muse-ai-war-room` belum berpindah ke frontend ini; jembatan otomatis
  belum ada, jalur manualnya ekspor/impor JSON.
