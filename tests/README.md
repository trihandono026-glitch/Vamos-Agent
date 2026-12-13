# Tests Vamos Agent

Unit test P1/P2/P4.1/P5 dan integration test frontend Vamos Agent.

- `tests/unit/orchestration.test.ts` — 5 test orkestrasi P1
- `tests/unit/decision.test.ts` — 9 test Decision Engine P2
- `tests/unit/accounts.test.ts` — 9 test Account Registry + Slot Manager P4.1
- `tests/unit/dispatch.test.ts` — 7 acceptance test P5 GM dispatch + relay inbox + laporan gabungan
- `tests/integration/frontend-flow.test.js` — 9 test P3.1+P3.2: alur
  diskusi → task → pending relay → respons tervalidasi → pesan → evidence →
  keputusan → simpan → reload/restore → ekspor/impor JSON, plus corrupt
  JSON, invalid import, duplicate record, dan migrasi localStorage aman

Jalankan semua:
`node --test tests/unit/orchestration.test.ts tests/unit/decision.test.ts tests/unit/accounts.test.ts tests/unit/dispatch.test.ts tests/integration/frontend-flow.test.js`

Catatan jujur: IndexedDB browser tidak diuji di Node (adapter memory +
logika validasi/migrasi yang sama yang diuji); verifikasi IndexedDB nyata
dilakukan di browser saat P3.3 deploy.
