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
- `frontend/` — frontend statis mandiri P3.1+P3.2 (index.html + styles.css + storage.js + core.js + app.js vanilla; IndexedDB + migrasi localStorage aman; port browser logika P1/P2; ekspor/impor JSON tervalidasi)
- `docs/HOSTING-CLOUDFLARE-PAGES.md` — target hosting Cloudflare Pages Free, repo tetap private; website hasil deploy tidak otomatis private; belum ter-deploy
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
- `tests/` — unit test P1/P2/P4.1/P5 + 10 integration test frontend (alur diskusi→relay→keputusan, migrasi, corrupt/invalid/duplicate, model 4 akun A/B/C/D + broadcast GM)
- `android/` — disiapkan untuk APK tahap berikutnya
- `.env.example` — contoh nama variabel konfigurasi, tanpa token asli

## Status jujur (13 Desember 2026)
- UI web Vamos Agent berjalan di runtime Muse sebagai Space `muse-ai-war-room` (header: Vamos Agent), bukan dari repo ini.
- Data pesan diskusi, keputusan TACP, status project, dan pengaturan tersimpan di runtime Muse.
- Kode UI Space runtime tidak diekspor ke repo ini; frontend statis mandiri hasil implementasi ulang (bukan ekspor Space). P3.1+P3.2: frontend terhubung ke port browser logika P1/P2 (`frontend/core.js`, bukan impor langsung modul TS server) dengan penyimpanan IndexedDB (`frontend/storage.js`); 24 test lulus lokal (14 unit + 10 integrasi); tab Akun & GM: 4 kartu akun A/B/C/D, tugas ditentukan Awang, broadcast GM antre relay manual, Awang off GM handle. Backend yang berjalan untuk UI Space masih runtime Muse; migrasi data runtime ke frontend belum terjadi. Target hosting Cloudflare Pages Free, belum ter-deploy.
- Panel VPN/proxy menyimpan konfigurasi, tetapi tunnel belum aktif/terverifikasi; halaman web tidak menjalankan VPN sungguhan.
- Relay ke ChatGPT dan Gemini dilakukan Muse lewat browser, bukan lewat API. Tidak ada API key provider yang tersambung.
- Format web dulu, APK menyusul bila terbukti kepakai.

## Model kerja + rencana jual
Awang menentukan tugas 4 akun Muse (A/B/C/D), Muse GM broadcast dan menangani semuanya saat Awang off, kerjasama Muse x ChatGPT inisiatif tinggi tanpa disuruh. Fase P4-P8 di `docs/ARCHITECTURE.md`. Kalau terbukti okey produk ini rencananya dijual: validasi pasar menyusul, janji hanya fitur terbukti.

## Prinsip Zero-Cost First
Semua dibangun tanpa modal: tanpa API berbayar, tanpa server/database berbayar. Penyimpanan lokal (in-memory untuk test, IndexedDB untuk browser), relay ChatGPT/Gemini via browser, ekspor/impor JSON untuk backup. Fitur berbayar hanya bila Awang menyetujui eksplisit.
