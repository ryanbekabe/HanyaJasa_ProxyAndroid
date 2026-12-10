package com.hanyajasa.proxy;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.PendingIntent;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.util.Arrays;

/**
 * Unduh APK pembaruan di dalam aplikasi lalu pasang lewat PackageInstaller (tanpa browser).
 * Sebelum dipasang, berkas diperiksa: SHA-256 sama dengan yang diumumkan GitHub (bila ada), nama paket sama,
 * versi lebih baru, dan sertifikat tanda tangan SAMA dengan aplikasi yang terpasang. Android tetap meminta
 * konfirmasi pengguna (wajib untuk aplikasi di luar Play Store).
 */
public final class PasangPembaruan {
    static final String AKSI_HASIL = "com.hanyajasa.proxy.HASIL_PASANG";
    private static final long MAKS_BYTE = 30L * 1024 * 1024;

    private PasangPembaruan() { }

    /** @param sha256 heksadesimal (boleh kosong bila GitHub tidak menyediakan) */
    public static void mulai(Activity a, String url, String sha256, String versi) {
        // Android 8+: aplikasi perlu izin "Pasang aplikasi tidak dikenal" sekali
        if (Build.VERSION.SDK_INT >= 26 && !a.getPackageManager().canRequestPackageInstalls()) {
            new AlertDialog.Builder(a)
                    .setTitle("Izinkan memasang pembaruan")
                    .setMessage("Agar bisa memasang pembaruan sendiri, nyalakan \"Izinkan dari sumber ini\" untuk HanyaJasa Proxy, "
                            + "lalu kembali dan tekan \"Unduh & pasang\" lagi.")
                    .setPositiveButton("Buka pengaturan", (d, w) -> {
                        try {
                            a.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + a.getPackageName())));
                        } catch (Exception e) {
                            a.startActivity(new Intent(Settings.ACTION_SECURITY_SETTINGS));
                        }
                    })
                    .setNegativeButton("Batal", null)
                    .show();
            return;
        }

        LinearLayout kotak = new LinearLayout(a);
        kotak.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (20 * a.getResources().getDisplayMetrics().density);
        kotak.setPadding(pad, pad, pad, pad / 2);
        TextView teks = new TextView(a);
        teks.setText("Mengunduh versi " + versi + "…");
        ProgressBar bar = new ProgressBar(a, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(100);
        kotak.addView(teks);
        kotak.addView(bar);
        AlertDialog dialog = new AlertDialog.Builder(a).setTitle("Pembaruan").setView(kotak).setCancelable(false).show();

        new Thread(() -> {
            String galat;
            File berkas = new File(a.getCacheDir(), "pembaruan.apk");
            try {
                unduh(url, berkas, (persen, teksUkuran) -> a.runOnUiThread(() -> {
                    bar.setProgress(persen);
                    teks.setText("Mengunduh versi " + versi + "… " + teksUkuran);
                }));
                a.runOnUiThread(() -> teks.setText("Memeriksa berkas…"));
                galat = periksa(a, berkas, sha256);
                if (galat == null) {
                    a.runOnUiThread(() -> teks.setText("Menyerahkan ke penginstal Android…"));
                    pasang(a, berkas);
                }
            } catch (Exception e) {
                galat = "Gagal mengunduh: " + e.getClass().getSimpleName() + (e.getMessage() != null ? " (" + e.getMessage() + ")" : "");
            }
            final String g = galat;
            a.runOnUiThread(() -> {
                if (!a.isFinishing()) dialog.dismiss();
                if (g != null) {
                    berkas.delete();
                    new AlertDialog.Builder(a).setTitle("Pembaruan gagal").setMessage(g)
                            .setPositiveButton("Tutup", null).show();
                }
            });
        }, "unduh-pembaruan").start();
    }

    interface Kemajuan { void kabar(int persen, String teksUkuran); }

    private static void unduh(String alamat, File tujuan, Kemajuan k) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(alamat).openConnection();
        try {
            c.setConnectTimeout(15000);
            c.setReadTimeout(30000);
            c.setInstanceFollowRedirects(true); // GitHub mengalihkan ke penyimpanan berkasnya (https → https)
            c.setRequestProperty("User-Agent", "HanyaJasaProxyAndroid/" + BuildConfig.VERSION_NAME);
            int kode = c.getResponseCode();
            if (kode != 200) throw new Exception("HTTP " + kode);
            if (!c.getURL().getProtocol().equals("https")) throw new Exception("bukan HTTPS");
            long total = c.getContentLengthLong();
            if (total > MAKS_BYTE) throw new Exception("berkas terlalu besar");
            try (InputStream in = c.getInputStream(); OutputStream out = new FileOutputStream(tujuan)) {
                byte[] buf = new byte[16384];
                long jumlah = 0;
                int n, persenLalu = -1;
                while ((n = in.read(buf)) > 0) {
                    jumlah += n;
                    if (jumlah > MAKS_BYTE) throw new Exception("berkas terlalu besar");
                    out.write(buf, 0, n);
                    int persen = total > 0 ? (int) (jumlah * 100 / total) : 0;
                    if (persen != persenLalu) {
                        persenLalu = persen;
                        k.kabar(persen, (jumlah / 1024) + " KB" + (total > 0 ? " / " + (total / 1024) + " KB" : ""));
                    }
                }
            }
        } finally {
            c.disconnect();
        }
    }

    /** @return null bila aman dipasang, atau alasan penolakan. */
    private static String periksa(Activity a, File f, String sha256Harapan) throws Exception {
        if (sha256Harapan != null && !sha256Harapan.isEmpty()) {
            String sha = hex(digest(f));
            if (!sha.equalsIgnoreCase(sha256Harapan)) return "Berkas rusak atau berbeda dari rilis resmi (SHA-256 tidak cocok). Coba lagi.";
        }
        PackageManager pm = a.getPackageManager();
        int flag = Build.VERSION.SDK_INT >= 28 ? PackageManager.GET_SIGNING_CERTIFICATES : PackageManager.GET_SIGNATURES;
        PackageInfo baru = pm.getPackageArchiveInfo(f.getAbsolutePath(), flag);
        if (baru == null) return "Berkas yang diunduh bukan APK yang sah.";
        if (!a.getPackageName().equals(baru.packageName)) return "APK ini bukan HanyaJasa Proxy (" + baru.packageName + ").";
        PackageInfo lama = pm.getPackageInfo(a.getPackageName(), flag);
        long kodeBaru = Build.VERSION.SDK_INT >= 28 ? baru.getLongVersionCode() : baru.versionCode;
        long kodeLama = Build.VERSION.SDK_INT >= 28 ? lama.getLongVersionCode() : lama.versionCode;
        if (kodeBaru <= kodeLama) return "Versi yang diunduh (" + baru.versionName + ") tidak lebih baru dari versi terpasang (" + lama.versionName + ").";
        if (Build.VERSION.SDK_INT < 28) {
            // getPackageArchiveInfo tidak mengisi tanda tangan di Android < 9; biarkan Android yang menolak bila berbeda
            return null;
        }
        if (!Arrays.equals(sidikJari(baru), sidikJari(lama))) {
            return "Tanda tangan APK berbeda dari aplikasi terpasang, sehingga tidak bisa dipasang menimpa. "
                    + "Bila Anda memakai versi debug lama, uninstall dulu lalu pasang versi terbaru dari GitHub Releases.";
        }
        return null;
    }

    private static byte[] sidikJari(PackageInfo p) throws Exception {
        Signature[] s;
        if (Build.VERSION.SDK_INT >= 28) {
            if (p.signingInfo == null) return new byte[0];
            s = p.signingInfo.hasMultipleSigners() ? p.signingInfo.getApkContentsSigners() : p.signingInfo.getSigningCertificateHistory();
            if (s == null || s.length == 0) return new byte[0];
            s = new Signature[]{s[s.length - 1]}; // sertifikat yang berlaku sekarang
        } else {
            s = p.signatures;
            if (s == null || s.length == 0) return new byte[0];
        }
        return MessageDigest.getInstance("SHA-256").digest(s[0].toByteArray());
    }

    private static byte[] digest(File f) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        try (InputStream in = new FileInputStream(f)) {
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
        }
        return md.digest();
    }

    private static String hex(byte[] b) {
        StringBuilder sb = new StringBuilder();
        for (byte x : b) sb.append(String.format("%02x", x));
        return sb.toString();
    }

    /** Serahkan APK ke PackageInstaller; hasilnya (termasuk dialog konfirmasi) diterima PasangHasil. */
    private static void pasang(Activity a, File f) throws Exception {
        PackageInstaller pi = a.getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams sp = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        sp.setAppPackageName(a.getPackageName());
        sp.setSize(f.length());
        int id = pi.createSession(sp);
        try (PackageInstaller.Session sesi = pi.openSession(id)) {
            try (InputStream in = new FileInputStream(f); OutputStream out = sesi.openWrite("pembaruan.apk", 0, f.length())) {
                byte[] buf = new byte[65536];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                sesi.fsync(out);
            }
            Intent hasil = new Intent(a, PasangHasil.class).setAction(AKSI_HASIL);
            int bendera = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0);
            PendingIntent p = PendingIntent.getBroadcast(a, id, hasil, bendera);
            sesi.commit(p.getIntentSender());
        }
        a.runOnUiThread(() -> Toast.makeText(a, "Tekan \"Pasang\" / \"Perbarui\" pada konfirmasi Android.", Toast.LENGTH_LONG).show());
    }
}
