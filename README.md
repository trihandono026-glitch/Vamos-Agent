# Vamos Agent

MUSE AI WAR ROOM — Multi-Agent Command Center untuk project Awang.

## Tim
- **Awang** — CEO/product owner, keputusan fitur dan persetujuan rilis
- **Muse** — GM/orchestrator, UI, integrasi repo, deployment, QC, penjaga konteks, pencatat eksperimen
- **ChatGPT** — sparring strategi, arsitektur, struktur data, kontrak integrasi
- **Gemini** — sparring riset/kritik
- **Muse per project** — Sekejap Fakta, Produk Digital, Blox Rush, ClipKatha, Nada Momen, AnimasiKita

## Sistem kerja (TACP)
Keputusan strategis wajib cross-check: analisis ChatGPT dan Gemini independen, lalu kritik silang. Perbedaan pendapat dilaporkan, tidak disembunyikan. Setiap keputusan mencatat alasan, asumsi, risiko, metrik keberhasilan, dan cara pengujian. Pekerjaan rutin berjalan mandiri.

## Struktur repo
- `docs/` — ARCHITECTURE, API-CONTRACT, SECURITY, ANDROID-ROADMAP
- `frontend/` — frontend statis mandiri (index.html + styles.css + storage.js + core.js + app.js vanilla; IndexedDB skema v3 + migrasi localStorage aman; port browser P1/P2/P5; Panel GM P6.2 satu sumber state; ekspor/impor JSON tervalidasi relasi+kredensial)
- Hosting: repo **public** atas keputusan Awang, GitHub Pages live di https://trihandono026-glitch.github.io/Vamos-Agent/frontend/ (statis, folder `frontend/`); `docs/HOSTING-CLOUDFLARE-PAGES.md` tersimpan sebagai cadangan bila repo di-private lagi
- `docs/RUNTIME-DECOUPLING-AUDIT.md` — audit ketergantungan runtime Muse + risiko migrasi (P3)
- `docs/GITHUB-PAGES-WORKFLOW.md` — workflow GitHub Pages sebagai alternatif saja, bukan blocker (push folder workflow ditolak integrasi 403; repo private mungkin butuh plan)
- `backend/` — disiapkan untuk API/orchestration/adapter provider (belum dibangun)
- `shared/types/` — kontrak Participant/Channel/Message/DecisionRecord, orkestrasi (RunStatus/RelayTask/ProviderResponse), provider adapter, events
- `server/orchestration/` — DiscussionOrchestrator, policy, state machine, store (P1)
- `server/providers/relay/` — ManualRelayAdapter (relay via browser oleh Muse)
- `server/accounts/` — P4.1 Account Registry + Persistent Slot Manager: 4 slot A/B/C/D terisolasi, connected hanya dengan bukti, tanpa kredensial
- `server/dispatch/` + `shared/types/dispatch.ts` — P5 GM Task Dispatch & Relay Workflow: assignment GM per akun (tujuan/instruksi/output/kriteria), antrean accountId+taskId+runId, relay inbox tervalidasi (akun salah/duplikat/terlambat/dibatalkan ditangani, satu akun gagal tidak menghentikan lain), laporan gabungan mempertahankan perbedaan pendapat
- `server/decisions/` — Decision Engine TACP P2: builder deterministik dari evidence, validator, store + ekspor/impor JSON
- `shared/types/evidence.ts`, `shared/types/decision.ts` — Evidence dan status persetujuan manusia
- `server/dispatch/persistence.ts` + `shared/types/persistence.ts` — P6.1 snapshot orkestrasi persisten: ekspor/impor tervalidasi relasi, pemulihan antrean setelah reload, pembatalan tidak menghapus riwayat, tanpa kredensial
- `tests/` — 47 test: unit P1/P2/P4.1/P5/P6.1 + integrasi frontend P3/P6.2 (diskusi→relay→keputusan, Panel GM→assignment→inbox→laporan, migrasi, corrupt/invalid/duplicate)
- `android/` — disiapkan untuk APK tahap berikutnya
- `.env.example` — contoh nama variabel konfigurasi, tanpa token asli

## Status jujur (13 Desember 2026)
- UI web Vamos Agent berjalan di runtime Muse sebagai Space `muse-ai-war-room` (header: Vamos Agent), bukan dari repo ini.
- Data pesan diskusi, keputusan TACP, status project, dan pengaturan tersimpan di runtime Muse.
- Kode UI Space runtime tidak diekspor ke repo ini; frontend statis mandiri hasil implementasi ulang (bukan ekspor Space), live di GitHub Pages (statis: tanpa backend, tanpa sinkronisasi antar-perangkat, data IndexedDB per browser). P6.2: Panel GM membuat assignment lewat `GmDispatchLayer` (port browser P5 di `frontend/core.js`, bukan impor langsung modul TS) ke state orkestrasi yang sama dengan diskusi — tidak ada state broadcast UI kedua; relay inbox validator P5 dan laporan gabungan dari state itu. 47 test lulus lokal. Migrasi data runtime Muse ke frontend belum terjadi.
- Panel VPN/proxy menyimpan konfigurasi, tetapi tunnel belum aktif/terverifikasi; halaman web tidak menjalankan VPN sungguhan.
- Relay ke ChatGPT dan Gemini dilakukan Muse lewat browser, bukan lewat API. Tidak ada API key provider yang tersambung.
- Format web dulu, APK menyusul bila terbukti kepakai.

## Model kerja + rencana jual
Awang menentukan tugas 4 akun Muse (A/B/C/D), Muse GM broadcast dan menangani semuanya saat Awang off, kerjasama Muse x ChatGPT inisiatif tinggi tanpa disuruh. Fase P4-P8 di `docs/ARCHITECTURE.md`. Kalau terbukti okey produk ini rencananya dijual: validasi pasar menyusul, janji hanya fitur terbukti.

## Prinsip Zero-Cost First
Semua dibangun tanpa modal: tanpa API berbayar, tanpa server/database berbayar. Penyimpanan lokal (in-memory untuk test, IndexedDB untuk browser), relay ChatGPT/Gemini via browser, ekspor/impor JSON untuk backup. Fitur berbayar hanya bila Awang menyetujui eksplisit.
