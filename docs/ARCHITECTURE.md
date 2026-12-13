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
