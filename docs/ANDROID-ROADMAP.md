# Roadmap Android Vamos Agent

Format web dulu; APK menyusul bila web terbukti kepakai sehari-hari.

## Tahap

1. **Web (sekarang)** — UI berjalan di runtime Muse (Space `muse-ai-war-room`, header Vamos Agent); data tersimpan di runtime Muse; relay ChatGPT/Gemini via browser oleh Muse, bukan API.
2. **Fondasi repo (sekarang)** — dokumentasi, kontrak tipe `shared/types/participant.ts`, struktur folder. Kode UI belum diekspor ke repo.
3. **Ekspor UI + backend** — pindahkan UI ke `frontend/`, bangun API/orchestration di `backend/` sesuai kontrak, adapter provider per peserta.
4. **APK Android** — bungkus web yang sudah stabil; di tahap inilah VPN/proxy per-aplikasi baru mungkin dijalankan sungguhan (panel web saat ini hanya konfigurasi, tunnel belum aktif/terverifikasi).
5. **Rilis** — persetujuan Awang sebagai product owner sebelum distribusi.

## Risiko yang diawasi

- Ketersediaan API publik Muse untuk seluruh fungsi akun belum tentu ada.
- Orkestrasi multi-AI harus dibatasi giliran/timeout/anggaran token.
- Keamanan token dan kredensial (lihat `docs/SECURITY.md`).
