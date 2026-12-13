# Keamanan Vamos Agent

## Aturan keras

- API key, token, password, dan kredensial tidak boleh disimpan di frontend, repo, atau file contoh. `.env.example` hanya berisi nama variabel kosong.
- Password proxy tidak disimpan; konfigurasi proxy hanya menyimpan tipe, host, port, dan username.
- Kredensial login layanan hanya lewat mekanisme aman (secure vault/kartu login), tidak pernah lewat chat atau commit.
- Repo ini privat; akses diberikan per repo lewat GitHub App, bukan token pribadi yang dibagikan.

## Status jujur

- Panel VPN/proxy saat ini hanya menyimpan konfigurasi di runtime Muse; tunnel belum aktif/terverifikasi dan halaman web tidak menjalankan VPN sungguhan.
- Relay ChatGPT/Gemini via browser oleh Muse pada sesi login Awang, bukan API; tidak ada API key provider yang tersambung.
- UI dan data (pesan, keputusan, project, pengaturan) berada di runtime Muse; kode UI belum diekspor ke repo ini.
