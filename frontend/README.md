# Frontend Vamos Agent

Folder ini disiapkan untuk kode UI web Vamos Agent (diskusi per channel, tim, project, keputusan TACP, panel Kontrol/Network & Privacy).

## Status jujur saat ini (13 Desember 2026)

- UI web Vamos Agent berjalan di runtime Muse sebagai Space `muse-ai-war-room` (header: Vamos Agent), bukan dari repo ini.
- Data pesan diskusi, keputusan TACP, status project, dan pengaturan (termasuk konfigurasi Network & Privacy) tersimpan di runtime Muse.
- Kode UI belum diekspor ke repo ini; folder `frontend/` dan `backend/` masih fondasi dokumentasi.
- Panel VPN/proxy menyimpan konfigurasi (region, protokol, profil, host/port/username proxy), tetapi tunnel VPN/proxy **belum aktif dan belum terverifikasi**; halaman web tidak menjalankan koneksi VPN sungguhan.
- Relay ke ChatGPT dan Gemini dilakukan Muse lewat browser pada sesi yang sudah login, **bukan lewat API**. Tidak ada API key provider yang tersambung.
- Format web dulu; APK Android menyusul bila web terbukti kepakai (lihat `docs/ANDROID-ROADMAP.md`).

Kode UI belum diekspor ke folder ini.
