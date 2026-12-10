# HanyaJasa Proxy untuk Android

Aplikasi Android (APK) untuk membuka **situs pilihan** (PCare/BPJS, SATUSEHAT, DJP, dll.) lewat **IP server HanyaJasa di
Indonesia**, versi HP dari ekstensi Chrome *HanyaJasa Proxy*. Akun, kode sambung, daftar situs, kuota, dan saldo dikelola di panel
**https://proxy.bekabe.my.id** (repo server: [HanyaJasa_Proxy](https://github.com/ryanbekabe/HanyaJasa_Proxy)).

- Hanya situs di daftar domain akun yang lewat server HanyaJasa; aplikasi & situs lain tetap memakai internet biasa
  (tidak memakai kuota, tidak melambat).
- **Gratis 100 MB per bulan.** Lewat dari itu: isi **deposit** (kuota tambahan Rp5.000/GB dibeli otomatis dari saldo saat
  sisa kuota < 50 MB) atau **berlangganan** (Rp25.000/bulan, 30 GB). Pembayaran transfer dengan nominal unik,
  terkonfirmasi otomatis lewat HanyaJasa NotifTrigger.
- Isi HTTPS tetap terenkripsi ujung-ke-ujung antara browser dan situs; server hanya melihat nama situs & jumlah data.
- Android 10 (API 29) ke atas. Bekerja untuk browser yang memakai proxy sistem (Chrome, Edge, Samsung Internet, Firefox).

## Cara pakai

1. Daftar/masuk di https://proxy.bekabe.my.id → **Komputer & HP** → isi nama (mis. "HP Dokter") → **Tambah & buat kode sambung** → salin.
2. Pasang APK dari [Releases](https://github.com/ryanbekabe/HanyaJasa_ProxyAndroid/releases/latest).
3. Buka aplikasi → **Tempel dari papan klip** → **Sambungkan** → **Nyalakan** → pilih **OK** pada izin VPN.
4. **Cek IP** harus menampilkan IP server HanyaJasa (43.157.243.182). Buka PCare di Chrome seperti biasa.

Pembaruan: aplikasi memeriksa rilis terbaru di GitHub sekali sehari (atau tombol **Cek pembaruan**), lalu mengunduh & memasang
APK dari dalam aplikasi (SHA-256, nama paket, versi, dan tanda tangan diperiksa dulu; Android tetap meminta konfirmasi).

## Cara kerja

```
Chrome di HP ──(proxy sistem)──► ProxyLokal 127.0.0.1:<acak> (di dalam aplikasi)
                                   ├─ host cocok daftar domain ─► TLS ke proxy.bekabe.my.id:8443 (CONNECT + Basic kode:token) ─► situs
                                   └─ host lain ───────────────► langsung dari HP ─► situs
```

| Berkas | Isi |
|---|---|
| `TunnelService.java` | `VpnService` **tanpa memindahkan paket**: hanya rute dummy `10.215.77.1/32` + `Builder.setHttpProxy()` (API 29) yang menunjuk ke ProxyLokal. Aplikasi ini sendiri dikecualikan dari VPN. Sinkron dengan panel tiap 30 menit. |
| `ProxyLokal.java` | Proxy HTTP kecil: `CONNECT` & `http://`, memilih lewat server atau langsung per nama domain (subdomain ikut). Pesan penolakan server (kuota habis, domain ditolak) ditampilkan di aplikasi; 407 diubah jadi 403 agar browser tidak memunculkan kotak login. Hanya aplikasi yang punya izin INTERNET yang boleh memakainya. |
| `Panel.java` | `GET /api/konfigurasi` (Bearer kode:token): daftar domain, paket, kuota, saldo. |
| `Pengaturan.java` | Kode sambung `HJP1.` (sama dengan ekstensi) & konfigurasi di SharedPreferences privat (`allowBackup=false`). |
| `MainActivity.java` | Layar utama: status, nyalakan/matikan, data & saldo, daftar situs, Cek IP, isi deposit (membuka panel). |
| `Pembaruan.java`, `PasangPembaruan.java`, `PasangHasil.java` | Cek rilis GitHub + unduh & pasang lewat `PackageInstaller`. |

Sisi server (di repo HanyaJasa_Proxy): `aplikasi/src/kuota.php` (kuota gratis, saldo, isi otomatis), tabel `saldo_mutasi`
& `kuota_tambah`, kolom `pembayaran.jenis` (`langganan`/`deposit`). Mesin proxy Go tidak berubah: panel menulis
`kuota_byte` & `sampai` yang baru ke `akses.json`. Pengaturan `.env` panel: `KUOTA_GRATIS_MB` (100), `HARGA_GB` (5000),
`AMBANG_ISI_MB` (50), `APK_URL`.

## Build (GitHub Actions, tanpa Android SDK di laptop/VPS)

`.github/workflows/build.yml`:
- push ke `main` / pull request → APK debug (+ rilis bila secret ada) sebagai artifact (tab **Actions** → run → **Artifacts**);
- tag `vX.Y.Z` → versi APK = X.Y.Z (versionCode X·10000+Y·100+Z), `HanyaJasa-Proxy.apk` bertanda tangan dilampirkan ke **Releases**.
  Tag tanpa secret keystore sengaja **gagal**.

Rilis baru: `git tag v1.0.1 && git push origin v1.0.1`.

Build lokal (bila punya Android SDK + JDK 17): `gradle assembleDebug` → `app/build/outputs/apk/debug/app-debug.apk`.

## Kunci tanda tangan (keystore)

Memakai **keystore yang sama dengan HanyaJasa NotifTrigger** (satu kunci untuk aplikasi Android HanyaJasa; paket berbeda,
jadi tidak saling bentrok). APK rilis harus selalu ditandatangani kunci ini; bila berganti, pembaruan tidak bisa dipasang
menimpa versi lama.

| Hal | Nilai |
|---|---|
| Berkas di VPS | `/root/hanyajasa-notiftrigger-keystore/notif.p12` (root, `700`/`600`); cadangan berpassword: `hanyajasa-notiftrigger-keystore_pass10122026.zip` |
| Alias | `notif` (sandi kunci = sandi keystore) |
| SHA-256 sertifikat | `A0:45:21:AD:61:7F:0B:50:4F:2A:1C:6F:FD:CF:EC:15:6A:F7:78:D2:51:76:7E:CD:2E:45:04:66:15:CA:D9:A9` |

**Isi 2 secret repo** (sekali): repo ini → **Settings → Secrets and variables → Actions → New repository secret**

| Nama secret | Isi |
|---|---|
| `HJ_KEYSTORE_BASE64` | isi `sudo cat /root/hanyajasa-notiftrigger-keystore/notif.p12.base64` (sama dengan `NOTIF_KEYSTORE_BASE64` di NotifTrigger) |
| `HJ_KEYSTORE_SANDI` | isi `sudo cat /root/hanyajasa-notiftrigger-keystore/sandi.txt` (sama dengan `NOTIF_KEYSTORE_SANDI`) |

Workflow memeriksa SHA-256 sertifikat APK rilis; harus sama dengan tabel di atas. Jangan pernah meng-commit keystore
(`.gitignore` menolak `*.jks`, `*.p12`).

---
Powered by **HanyaJasa.Com** · WA 0822-5420-5110 / 0821-8398-1313
