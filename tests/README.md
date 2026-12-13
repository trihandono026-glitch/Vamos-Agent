# Tests Vamos Agent

Unit test P1/P2/P4.1/P5/P6.1 dan integration test frontend Vamos Agent (47 test).

- `tests/unit/orchestration.test.ts` — 5 test orkestrasi P1
- `tests/unit/decision.test.ts` — 9 test Decision Engine P2
- `tests/unit/accounts.test.ts` — 9 test Account Registry + Slot Manager P4.1
- `tests/unit/dispatch.test.ts` — 7 acceptance test P5 GM dispatch + relay inbox + laporan gabungan
- `tests/unit/persistence.test.ts` — 3 acceptance test P6.1: snapshot ekspor/impor, pemulihan antrean setelah reload, impor corrupt/relasi rusak/kredensial ditolak state utuh
- `tests/integration/gm-control.test.js` — 4 acceptance test P6.2: Panel GM satu sumber state, inbox validator P5 + laporan gabungan, reload/ekspor-impor, migrasi broadcast lama
- `tests/integration/frontend-flow.test.js` — 10 test P3.1+P3.2: alur
  diskusi → task → pending relay → respons tervalidasi → pesan → evidence →
  keputusan → simpan → reload/restore → ekspor/impor JSON, plus corrupt
  JSON, invalid import, duplicate record, dan migrasi localStorage aman

Jalankan semua:
`node --test tests/unit/*.test.ts tests/integration/*.test.js`

Catatan jujur: IndexedDB browser tidak diuji di Node (adapter memory +
logika validasi/migrasi yang sama yang diuji); verifikasi IndexedDB nyata
dilakukan di browser saat P3.3 deploy.
