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
- Hosting saat itu direncanakan Cloudflare Pages Free repo private; **diubah keputusan Awang 13 Des 2026**: repo public, GitHub Pages live di https://trihandono026-glitch.github.io/Vamos-Agent/frontend/ (statis). Cloudflare tersimpan sebagai cadangan.
- Belum berfungsi: migrasi data runtime Muse (Space) ke frontend, relay otomatis/API, sinkronisasi antar-perangkat, tunnel VPN/proxy terverifikasi.

## Model kerja GM proaktif + fase P4-P8 (13 Desember 2026)
Awang punya 4 akun Muse (slot A/B/C/D). Awang yang menentukan tugas tiap akun dan memberi info ke Muse GM; GM membroadcast tugas ke mereka, lalu Awang tinggal/off dan GM tetap jalan menangani semuanya (keputusan rutin jalan, yang besar/menunggu tap Awang ditahan). Kerjasama Muse x ChatGPT berjalan inisiatif tinggi tanpa disuruh-suruh: diskusi, kritik silang, eksekusi, laporan hasil jadi. Awang tidak copy-paste kode ke GitHub.

Fase: P4 fondasi multi-akun (Account Registry + Persistent Slot Manager), P5 kolaborasi tim (rooms, broadcast, kritik silang), P6 monitoring + otomasi persetujuan, P7 arsitektur jaringan (proxy routing, kelayakan VPN), P8 Android native (APK, background service, VpnService).

## P4.1 Account Registry + Persistent Slot Manager (13 Desember 2026)
- `shared/types/account.ts` — AccountConnectionStatus (offline|configured|connecting|connected|degraded|error), MuseAccount TANPA password/cookie/token sesi; login tiap akun tetap tap pemilik.
- `server/accounts/registry.ts` — 4 slot A/B/C/D, identitas/tugas/antrean/riwayat terpisah per slot (isolasi akun), broadcast per akun/semua, `connected` hanya dengan bukti respons nyata.
- `server/accounts/slot-manager.ts` — slot persisten: identitas/tugas/antrean/riwayat tersimpan dan dipulihkan setelah reload; antrean kerja GM proaktif (waiting_owner tidak dijalankan). Bukan sesi live background — itu fase APK P8.
- `tests/unit/accounts.test.ts` — isolasi akun, persistensi, status jujur, tanpa kredensial.

## Rencana jual produk (keputusan Awang, 13 Desember 2026)
Kalau Vamos Agent terbukti okey, rencananya dijual. Aturan jujur: validasi pasar menyusul sebelum rilis; yang dijanjikan ke pembeli hanya fitur yang terbukti berfungsi (bukan tunnel VPN/sesi live yang belum ada); harga dan kanal penjualan diputuskan setelah validasi, premium sekali bayar tanpa bahasa gratisan. Belum ada penjualan, belum ada klaim pendapatan.

## P5 GM Task Dispatch & Relay Workflow (13 Desember 2026)
- `shared/types/dispatch.ts` — kontrak assignment GM, antrean dispatch, relay inbox, laporan gabungan. Lifecycle memakai TaskStatus kanonis P1 (queued = `pending_relay`, validated = `received` lolos inbox), transisi dijaga state machine P1; tidak ada state machine duplikat.
- `server/dispatch/gm-dispatch.ts` — GM membuat assignment per akun A/B/C/D (tujuan, instruksi, output diharapkan, kriteria selesai; idempotent via clientRequestId), antrean terikat accountId+taskId+runId, dispatch per tugas independen (satu akun gagal, akun lain tetap jalan), cancel + sweep timeout.
- Relay inbox memvalidasi respons: akun salah ditolak tanpa mengubah tugas, duplikat isi sama idempotent, konflik mempertahankan respons pertama, respons sebelum dispatch ditolak, terlambat (timeout)/dibatalkan/gagal dicatat untuk audit dan tidak divalidasi. Respons lolos = bukti `connected` di registry P4.1 + tugas registry done.
- Laporan gabungan GM mempertahankan perbedaan pendapat: posisi tiap akun apa adanya, sanggahan eksplisit dikumpulkan, posisi berbeda ditandai; kegagalan/pending tampil, tidak diratakan.
- `tests/unit/dispatch.test.ts` — 7 acceptance test P5.
- Jujur: relay masih manual lewat GM/browser, bukan API/real-time; modul server belum terhubung UI Space/frontend statis.

## P6.1 Persistent Orchestration + P6.2 GM Control Center (13 Desember 2026)
- `shared/types/persistence.ts` + `server/dispatch/persistence.ts` — snapshot assignment/task/run/status dispatch: ekspor/impor JSON tervalidasi penuh (relasi assignment↔run↔task↔registry↔respons↔event, idempotencyKey unik, kredensial ditolak rekursif). Impor atomik: validasi dulu, gagal = state berjalan utuh.
- `GmTaskDispatch.snapshot()/exportJSON()/restore()/importJSON()` — pemulihan antrean setelah reload dengan identitas utuh: queued bisa didispatch, dispatched bisa dijawab validator P5, cancelled tetap cancelled beserta riwayat event/rejected (pembatalan tidak menghapus riwayat).
- `frontend/core.js` `GmDispatchLayer` — port browser P5 di atas **satu sumber state** yang sama dengan orkestrasi diskusi (runs/tasks/responses/events + assignments/relayValidated/relayRejected). Panel GM membuat tugas (tujuan/instruksi/output/kriteria) lewat layer ini; broadcast UI lama dimigrasi sekali ke assignment lalu koleksinya dikosongkan — tidak ada state UI kedua. Relay inbox validator P5 + laporan gabungan konsisten dari state itu.
- `frontend/storage.js` skema v3: validasi relasi assignment/run/task + penolakan kredensial pada simpan/impor; IndexedDB per browser.
- Jujur GitHub Pages: hosting **statis** dari repo public — tanpa backend, tanpa database bersama, tanpa sinkronisasi antar-perangkat, tanpa real-time/API; data hanya di IndexedDB browser masing-masing (ekspor JSON untuk pindah), relay tetap manual GM via browser, sesi akun Muse lain tidak tertampung, tunnel VPN/proxy belum aktif/terverifikasi. Siapa pun bisa membuka URL dan membaca kode repo public; jangan taruh data pribadi/kredensial di repo.
- Test: `tests/unit/persistence.test.ts` (3) + `tests/integration/gm-control.test.js` (4); total 47 test lulus lokal.

## Product Reset — pengelola akun simple (13 Desember 2026)
Keputusan Awang: wajah produk adalah pengelola akun Muse simple seperti kebutuhan
sehari-hari (daftar akun, ketuk masuk, tidak pindah aplikasi), dengan identitas dan
pengalaman orisinal Vamos — tidak meniru muse-multi. Fondasi P1-P6 (registry, dispatch,
persistensi) turun menjadi lapisan GM tersembunyi. Detail, pemangkasan UI, diferensiasi,
dan gerbang isolasi profil: `docs/PRODUCT-RESET.md`. Implementasi Android minimal di
`android/` (Kotlin+Compose+ProfileStore, gerbang MULTI_PROFILE menolak fallback profil
bersama, kuota jujur belum tersedia); APK belum dibangun di VM tanpa Java/Android SDK.
Rencana dijual bila cocok, hanya setelah Awang menyetujui.
