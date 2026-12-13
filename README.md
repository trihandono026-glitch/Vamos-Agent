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
- `frontend/` — disiapkan untuk kode UI web (belum diekspor)
- `backend/` — disiapkan untuk API/orchestration/adapter provider (belum dibangun)
- `shared/types/` — kontrak Participant/Channel/Message/DecisionRecord, orkestrasi (RunStatus/RelayTask/ProviderResponse), provider adapter, events
- `server/orchestration/` — DiscussionOrchestrator, policy, state machine, store (P1)
- `server/providers/relay/` — ManualRelayAdapter (relay via browser oleh Muse)
- `tests/` — disiapkan untuk unit/integration test
- `android/` — disiapkan untuk APK tahap berikutnya
- `.env.example` — contoh nama variabel konfigurasi, tanpa token asli

## Status jujur (13 Desember 2026)
- UI web Vamos Agent berjalan di runtime Muse sebagai Space `muse-ai-war-room` (header: Vamos Agent), bukan dari repo ini.
- Data pesan diskusi, keputusan TACP, status project, dan pengaturan tersimpan di runtime Muse.
- Kode UI belum diekspor ke repo ini; repo saat ini fondasi dokumentasi + kontrak tipe + modul orkestrasi P1 (spesifikasi ChatGPT, 5 unit test lulus lokal). Modul P1 belum terhubung ke UI dan backend yang berjalan masih runtime Muse.
- Panel VPN/proxy menyimpan konfigurasi, tetapi tunnel belum aktif/terverifikasi; halaman web tidak menjalankan VPN sungguhan.
- Relay ke ChatGPT dan Gemini dilakukan Muse lewat browser, bukan lewat API. Tidak ada API key provider yang tersambung.
- Format web dulu, APK menyusul bila terbukti kepakai.
