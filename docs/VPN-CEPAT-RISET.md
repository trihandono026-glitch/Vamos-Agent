# Vamos VPN cepat — riset 2026-12-13

Target awang: konek cepat kayak Turbo VPN, zero cost, klik langsung,
tickbox per akun, negara + server tercepat, IP keluar terbaca.

## Opsi yang dicek
| Jalur | Cepat? | Zero cost lawful? | Tickbox per akun? | Putusan |
|---|---|---|---|---|
| Tor obfs4 (sekarang, dioptimasi) | Bootstrap detik-menit, throughput terbatas relay | Ya, BSD, tanpa akun | Ya, SOCKS per WebView | **Dipakai** |
| Cloudflare WARP via wgcf | Sangat cepat, exit SG | Tidak resmi: Cloudflare menyatakan tidak mengizinkan client WireGuard pihak ketiga; bisa diputus kapan saja | Perlu WireGuard netstack SOCKS | Ditolak untuk produk jual |
| Riseup/Calyx OpenVPN | Konek 2-5 dtk, gateway Paris/Amsterdam/Montreal/Miami saja (dicek live api.black.riseup.net, 16 gateway) | Gratis tanpa akun, tapi infra donasi nonprofit | Tidak: TUN VpnService merutekan seluruh aplikasi, bypass per akun lintas proses tidak terbukti | Ditolak |
| Psiphon | Cepat, negara banyak | GPL-3 + butuh sponsor config/server list dari Psiphon | Ya, SOCKS lokal | Ditunda sampai ada sponsor config |
| VPN Gate / proxy publik | Cepat, SG/JP ada | Volunteer, log IP+tujuan, operator tak jelas | Ya | Ditolak keamanan |
| Amnezia Free | Cap 500Kbps-8Mbps, negara acak | Gratis tanpa daftar | Tidak | Ditolak lambat |
| Server sendiri WireGuard (Oracle Always Free SG) | Turbo-speed, exit SG | Gratis selamanya 10TB/bln, TAPI signup wajib kartu kredit/debit verifikasi | Ya bila netstack SOCKS | **Jalur Turbo sebenarnya — butuh tap kartu awang sekali** |

## Yang diimplementasikan 0.4.3
- Urutan rute dibalik: obfs4 dulu (40 dtk) -> langsung (25 dtk) -> snowflake (70 dtk).
  Sebelumnya jalur langsung yang diblokir ISP Indonesia membuang ~50 dtk.
- Server Tercepat = preferensi exit Singapura/Jepang/Australia (StrictNodes 0).
- Prewarm: buka tab VPN (akun tercentang) tunnel langsung bootstrap.
- Sirkuit hangat: MaxCircuitDirtiness 1800, NewCircuitPeriod 60, KeepalivePeriod 60.
- Probe IP keluar paralel 3 host, timeout 8 dtk (sebelumnya sekuensial 15 dtk/host).
- Poll bootstrap 700ms.

## Angka
- Latensi endpoint dari VM tidak valid: proxy VM mengintersep TCP (semua 0-1ms,
  DNS muse.ai gagal). Angka kecepatan nyata hanya bisa dari HP awang:
  waktu pencet power -> IP keluar tampil, di 0.4.3 vs 0.4.2.
- Batas jujur: throughput Tor tidak akan menyamai Turbo VPN (server komersial
  satu lompatan). Turbo-speed zero-cost hanya server sendiri di atas.
