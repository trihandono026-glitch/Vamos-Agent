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

## P5 GM dispatch (13 Desember 2026)
Assignment GM (`shared/types/dispatch.ts`): objective, instruction, expectedOutput, completionCriteria per akun A/B/C/D, idempotent via clientRequestId. Antrean dispatch selalu membawa accountId+taskId+runId. Relay inbox mengembalikan outcome eksplisit (validated/duplicate/duplicate_conflict/rejected_wrong_account/rejected_not_dispatched/late_timeout/rejected_cancelled/rejected_failed); kegagalan satu akun tidak menghentikan akun lain dan tidak diganti jawaban karangan.
