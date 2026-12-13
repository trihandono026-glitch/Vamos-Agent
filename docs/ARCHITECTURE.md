# Arsitektur Vamos Agent

Vamos Agent adalah ruang kerja multi-AI (War Room) untuk project Awang: diskusi per channel, panel keputusan TACP, status project, dan pengaturan jaringan.

## Pembagian kerja

- **Awang** — CEO/product owner, keputusan fitur dan persetujuan rilis.
- **Muse** — GM/orchestrator, UI, integrasi repo, deployment, QC, penjaga konteks, pencatat eksperimen.
- **ChatGPT** — sparring strategi, arsitektur, struktur data, kontrak integrasi.
- **Gemini** — sparring riset dan kritik.
- **Muse per project** — Sekejap Fakta, Produk Digital, Blox Rush, ClipKatha, Nada Momen, AnimasiKita.

## Komponen yang direncanakan

- `frontend/` — UI web (diskusi, tim, project, keputusan, kontrol jaringan).
- `backend/` — API, orkestrasi diskusi (giliran, kritik silang, batas respons), adapter provider, memori, keputusan, keamanan.
- `shared/` — kontrak tipe bersama (lihat `shared/types/participant.ts`).
- `tests/` — unit dan integrasi.
- `android/` — pembungkus APK tahap berikutnya.

Prinsip orkestrasi: setiap provider punya adapter sendiri; bila koneksi ke seorang peserta gagal, sistem tidak boleh berpura-pura peserta itu sudah menjawab. Batas giliran, timeout, dan anggaran token wajib ada agar sepuluh peserta tidak berputar tanpa kendali.

## Status jujur saat ini (13 Desember 2026)

- UI web Vamos Agent berjalan di runtime Muse sebagai Space `muse-ai-war-room` (header: Vamos Agent), bukan dari repo ini.
- Data pesan diskusi, keputusan TACP, status project, dan pengaturan (termasuk konfigurasi Network & Privacy) tersimpan di runtime Muse.
- Kode UI belum diekspor ke repo ini; folder `frontend/` dan `backend/` masih fondasi dokumentasi.
- Panel VPN/proxy menyimpan konfigurasi (region, protokol, profil, host/port/username proxy), tetapi tunnel VPN/proxy **belum aktif dan belum terverifikasi**; halaman web tidak menjalankan koneksi VPN sungguhan.
- Relay ke ChatGPT dan Gemini dilakukan Muse lewat browser pada sesi yang sudah login, **bukan lewat API**. Tidak ada API key provider yang tersambung.
- Format web dulu; APK Android menyusul bila web terbukti kepakai (lihat `docs/ANDROID-ROADMAP.md`).

## P1 Discussion Orchestrator (13 Desember 2026)
- `shared/types/orchestration.ts` — RunStatus, TaskStatus, RelayTask (idempotencyKey), ProviderResponse.
- `shared/types/provider.ts` — DispatchResult, ProviderAdapter.
- `shared/types/events.ts` — jejak audit orkestrasi.
- `server/orchestration/` — policy (kritik silang 1 putaran, batas peserta/respons/timeout), state machine (pending_relay tidak boleh langsung received), store interface + in-memory, DiscussionOrchestrator.
- `server/providers/relay/manual-relay.ts` — ManualRelayAdapter; available() berarti antrean relay tersedia, bukan sesi login provider terverifikasi.
- `tests/unit/orchestration.test.ts` — 5 unit test lulus lokal (node --test).
- Status jujur: fondasi spesifikasi, belum terhubung UI; backend berjalan masih runtime Muse; relay ChatGPT/Gemini via browser oleh Muse, bukan API.

## Decision Engine (P2) + Zero-Cost First
Keputusan TACP dibangun deterministik dari evidence (support/objection/assumption/risk/unknown) tanpa memanggil AI. Sanggahan ditampilkan, bukan penolakan otomatis; keputusan tetap `pending_human` sampai Awang menyetujui. Tanpa API/server/database berbayar: store lokal/IndexedDB + ekspor/impor JSON.

## Frontend Persistence & Integration Hardening (P3.1+P3.2, 13 Desember 2026)
- `frontend/storage.js` — storage adapter: IndexedDB utama (DB `vamos-agent`, schema versioning), cadangan localStorage, memory untuk test. Migrasi aman dari localStorage v1: data lama tidak dihapus sebelum verifikasi baca-balik dan salinannya dipertahankan sebagai backup. Impor JSON divalidasi penuh sebelum menimpa; corrupt/invalid/duplicate ditolak tanpa merusak data.
- `frontend/core.js` — **port browser** logika P1/P2 (policy, state machine, ManualRelayAdapter, DiscussionOrchestrator, evidence/decision builder+validator) dari modul TS server, bukan impor langsung. Store orkestrasi menulis ke koleksi state frontend (runs/tasks/responses/events) sehingga ikut tersimpan IndexedDB dan ekspor JSON.
- `frontend/app.js` terhubung: instruksi → run + tugas pending_relay/dispatched; balasan manual tervalidasi → pesan; evidence → keputusan pending_human.
- Test: 14 unit P1/P2 dipertahankan + 9 integration test alur penuh dan kasus negatif (corrupt JSON, invalid import, duplicate record, migrasi) = 23 lulus lokal.
- Target hosting **Cloudflare Pages Free** dengan repo tetap private (`docs/HOSTING-CLOUDFLARE-PAGES.md`); website hasil deploy tidak otomatis private; **belum ter-deploy**. Workflow GitHub Pages hanya alternatif, bukan blocker.
- Belum berfungsi: migrasi data runtime Muse (Space) ke frontend, relay otomatis/API, sinkronisasi antar-perangkat, tunnel VPN/proxy terverifikasi.
