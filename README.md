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
- `frontend/` — frontend statis mandiri P3 (index.html + styles.css + app.js vanilla, data lokal, ekspor/impor JSON)
- `docs/RUNTIME-DECOUPLING-AUDIT.md` — audit ketergantungan runtime Muse + risiko migrasi (P3)
- `docs/GITHUB-PAGES-WORKFLOW.md` — workflow Pages siap pasang (push folder workflow ditolak integrasi 403; repo private mungkin butuh plan; visibilitas keputusan Awang)
- `backend/` — disiapkan untuk API/orchestration/adapter provider (belum dibangun)
- `shared/types/` — kontrak Participant/Channel/Message/DecisionRecord, orkestrasi (RunStatus/RelayTask/ProviderResponse), provider adapter, events
- `server/orchestration/` — DiscussionOrchestrator, policy, state machine, store (P1)
- `server/providers/relay/` — ManualRelayAdapter (relay via browser oleh Muse)
- `server/decisions/` — Decision Engine TACP P2: builder deterministik dari evidence, validator, store + ekspor/impor JSON
- `shared/types/evidence.ts`, `shared/types/decision.ts` — Evidence dan status persetujuan manusia
- `tests/` — disiapkan untuk unit/integration test
- `android/` — disiapkan untuk APK tahap berikutnya
- `.env.example` — contoh nama variabel konfigurasi, tanpa token asli

## Status jujur (13 Desember 2026)
- UI web Vamos Agent berjalan di runtime Muse sebagai Space `muse-ai-war-room` (header: Vamos Agent), bukan dari repo ini.
- Data pesan diskusi, keputusan TACP, status project, dan pengaturan tersimpan di runtime Muse.
- Kode UI Space runtime tidak diekspor ke repo ini; mulai P3 repo punya frontend statis mandiri hasil implementasi ulang (bukan ekspor Space) + audit decoupling. Modul P1/P2 (14 unit test lulus lokal) belum terhubung ke UI mana pun dan backend yang berjalan masih runtime Muse.
- Panel VPN/proxy menyimpan konfigurasi, tetapi tunnel belum aktif/terverifikasi; halaman web tidak menjalankan VPN sungguhan.
- Relay ke ChatGPT dan Gemini dilakukan Muse lewat browser, bukan lewat API. Tidak ada API key provider yang tersambung.
- Format web dulu, APK menyusul bila terbukti kepakai.

## Prinsip Zero-Cost First
Semua dibangun tanpa modal: tanpa API berbayar, tanpa server/database berbayar. Penyimpanan lokal (in-memory untuk test, IndexedDB untuk browser), relay ChatGPT/Gemini via browser, ekspor/impor JSON untuk backup. Fitur berbayar hanya bila Awang menyetujui eksplisit.
