# Workflow GitHub Pages (siap pasang)

Status 13 Des 2026: workflow ini **alternatif saja, bukan blocker** — target hosting P3 adalah Cloudflare Pages Free dengan repo tetap private (lihat `docs/HOSTING-CLOUDFLARE-PAGES.md`). File `.github/workflows/pages.yml` belum bisa dipush Muse — integrasi GitHub menolak folder workflow (403 Resource not accessible by integration, dicoba snapshot push dan create_or_update_file). File aslinya ada di salinan lokal `frontend` project; isi lengkapnya di bawah. Cara pasang: beri izin Workflows pada GitHub App, atau buat file `.github/workflows/pages.yml` manual di web GitHub dan tempel isi ini.

```yaml
name: Deploy Vamos Agent frontend ke GitHub Pages

# Zero-Cost First: unit test dulu, lalu deploy folder frontend/ (statis).
# Catatan jujur: repo ini private. GitHub Pages untuk repo private umumnya
# membutuhkan plan berbayar; repo public dapat memakai Pages gratis.
# Visibilitas repo TIDAK diubah oleh workflow ini — keputusan Awang.
# Selama repo private tanpa plan pendukung, langkah deploy dapat gagal.

on:
  push:
    branches: [main]
    paths:
      - "frontend/**"
      - "tests/**"
      - "server/**"
      - "shared/**"
      - ".github/workflows/pages.yml"
  workflow_dispatch:

permissions:
  contents: read
  pages: write
  id-token: write

concurrency:
  group: pages
  cancel-in-progress: false

jobs:
  test:
    runs-on: ubuntu-latest
    steps:
      - uses: actions/checkout@v4
      - uses: actions/setup-node@v4
        with:
          node-version: "24"
      - name: Unit test P1/P2
        run: node --test tests/unit/orchestration.test.ts tests/unit/decision.test.ts
      - name: Cek sintaks frontend
        run: node --check frontend/app.js

  deploy:
    needs: test
    runs-on: ubuntu-latest
    environment:
      name: github-pages
      url: ${{ steps.deployment.outputs.page_url }}
    steps:
      - uses: actions/checkout@v4
      - uses: actions/configure-pages@v5
      - uses: actions/upload-pages-artifact@v3
        with:
          path: frontend
      - id: deployment
        uses: actions/deploy-pages@v4
```
