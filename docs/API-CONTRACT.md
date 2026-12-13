# Kontrak API Vamos Agent

Kontrak data bersama didefinisikan di `shared/types/participant.ts`:
`Participant`, `Channel`, `Message`, dan `DecisionRecord`, dengan status peserta `ParticipantStatus`.

## Aturan kontrak

- Setiap pesan mencatat pengirim, channel, waktu, dan jenis respons (analisis, kritik, pendapat kedua, sintesis, keputusan, catatan).
- Pesan yang menunggu diteruskan berstatus `pending_relay`; tidak boleh ditampilkan seolah sudah dijawab peserta tujuan.
- Keputusan TACP mencatat posisi tiap peserta, perbedaan pendapat, keputusan akhir, alasan, asumsi, risiko, metrik keberhasilan, dan cara pengujian.
- Adapter provider mengembalikan status kegagalan secara eksplisit; kegagalan tidak diganti jawaban karangan.

## Status implementasi

Belum ada API publik/backend di repo ini. UI web saat ini berjalan di runtime Muse (Space `muse-ai-war-room`); data pesan/keputusan/project/pengaturan tersimpan di runtime Muse. Relay ChatGPT/Gemini dilakukan Muse via browser, bukan API.
