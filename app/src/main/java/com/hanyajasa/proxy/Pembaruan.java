package com.hanyajasa.proxy;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * Cek pembaruan: membandingkan versi APK ini dengan rilis terbaru di GitHub Releases
 * (https://github.com/ryanbekabe/HanyaJasa_ProxyAndroid/releases). Otomatis paling sering sekali sehari saat aplikasi
 * dibuka, atau manual lewat tombol. Bila ada versi baru, APK diunduh & dipasang dari dalam aplikasi (PasangPembaruan);
 * pemasangan tetap dikonfirmasi pengguna (APK rilis ditandatangani kunci yang sama sehingga terpasang menimpa versi lama).
 */
public final class Pembaruan {
    public static final String REPO = "ryanbekabe/HanyaJasa_ProxyAndroid";
    private static final String API = "https://api.github.com/repos/" + REPO + "/releases/latest";
    private static final long SELANG_OTOMATIS_MS = 24L * 3600 * 1000;

    private Pembaruan() { }

    /** Bandingkan versi "1.2.3" (awalan "v" dan akhiran seperti "-dev" diabaikan). &gt;0 bila a lebih baru dari b. */
    static int bandingkan(String a, String b) {
        int[] x = urai(a), y = urai(b);
        for (int i = 0; i < 3; i++) if (x[i] != y[i]) return Integer.compare(x[i], y[i]);
        return 0;
    }

    private static int[] urai(String v) {
        int[] h = new int[3];
        String s = v == null ? "" : v.trim();
        if (s.startsWith("v") || s.startsWith("V")) s = s.substring(1);
        int akhir = s.indexOf('-');
        if (akhir >= 0) s = s.substring(0, akhir);
        String[] bag = s.split("\\.");
        for (int i = 0; i < 3 && i < bag.length; i++) {
            try { h[i] = Integer.parseInt(bag[i].replaceAll("[^0-9]", "")); } catch (NumberFormatException e) { h[i] = 0; }
        }
        return h;
    }

    /** Cek otomatis (diam bila sudah terbaru / gagal), paling sering sekali per SELANG_OTOMATIS_MS. */
    public static void cekOtomatis(Activity a) {
        SharedPreferences sp = a.getSharedPreferences("pembaruan", Context.MODE_PRIVATE);
        long kini = System.currentTimeMillis();
        if (kini - sp.getLong("terakhir_cek", 0) < SELANG_OTOMATIS_MS) return;
        sp.edit().putLong("terakhir_cek", kini).apply();
        cek(a, false);
    }

    public static void cek(Activity a, boolean manual) {
        if (manual) Toast.makeText(a, "Memeriksa pembaruan…", Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            String galat = null;
            String tag = "", catatan = "", unduh = "", sha = "", halaman = "https://github.com/" + REPO + "/releases/latest";
            try {
                JSONObject j = new JSONObject(ambil(API));
                tag = j.optString("tag_name", "");
                catatan = j.optString("body", "");
                halaman = j.optString("html_url", halaman);
                JSONArray aset = j.optJSONArray("assets");
                if (aset != null) {
                    for (int i = 0; i < aset.length(); i++) {
                        JSONObject o = aset.getJSONObject(i);
                        String nama = o.optString("name", "");
                        String url = o.optString("browser_download_url", "");
                        if (!nama.endsWith(".apk")) continue;
                        // utamakan APK rilis bertanda tangan; APK debug hanya cadangan
                        if (unduh.isEmpty() || !nama.contains("debug")) {
                            unduh = url;
                            String d = o.optString("digest", ""); // "sha256:…" (disediakan GitHub)
                            sha = d.startsWith("sha256:") ? d.substring(7) : "";
                        }
                    }
                }
            } catch (Exception e) {
                galat = "Gagal memeriksa pembaruan (" + e.getClass().getSimpleName() + "). Periksa internet.";
            }
            final String g = galat, t = tag, c = catatan, u = unduh, hal = halaman, h = sha;
            a.runOnUiThread(() -> {
                if (a.isFinishing()) return;
                if (g != null) { if (manual) Toast.makeText(a, g, Toast.LENGTH_LONG).show(); return; }
                if (t.isEmpty() || bandingkan(t, BuildConfig.VERSION_NAME) <= 0) {
                    if (manual) Toast.makeText(a, "Sudah versi terbaru (" + BuildConfig.VERSION_NAME + ").", Toast.LENGTH_LONG).show();
                    return;
                }
                String isi = "Versi terpasang: " + BuildConfig.VERSION_NAME + "\nVersi terbaru: " + t.replaceFirst("^v", "")
                        + (c.isEmpty() ? "" : "\n\n" + (c.length() > 1500 ? c.substring(0, 1500) + "…" : c))
                        + "\n\nAPK diunduh & dipasang langsung dari aplikasi ini. Kode sambung tetap tersimpan.";
                AlertDialog.Builder b = new AlertDialog.Builder(a)
                        .setTitle("Pembaruan tersedia")
                        .setMessage(isi)
                        .setNeutralButton("Lihat rilis", (d, w) -> buka(a, hal))
                        .setNegativeButton("Nanti", null);
                if (u.isEmpty()) b.setPositiveButton("Buka halaman rilis", (d, w) -> buka(a, hal));
                else b.setPositiveButton("Unduh & pasang", (d, w) -> PasangPembaruan.mulai(a, u, h, t.replaceFirst("^v", "")));
                b.show();
            });
        }, "cek-pembaruan").start();
    }

    private static void buka(Activity a, String url) {
        try {
            a.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (Exception e) {
            Toast.makeText(a, "Tidak ada browser untuk membuka " + url, Toast.LENGTH_LONG).show();
        }
    }

    private static String ambil(String alamat) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(alamat).openConnection();
        try {
            c.setConnectTimeout(15000);
            c.setReadTimeout(20000);
            c.setRequestProperty("Accept", "application/vnd.github+json");
            c.setRequestProperty("User-Agent", "HanyaJasaProxyAndroid/" + BuildConfig.VERSION_NAME);
            int kode = c.getResponseCode();
            if (kode != 200) throw new Exception("HTTP " + kode);
            try (InputStream in = c.getInputStream(); ByteArrayOutputStream b = new ByteArrayOutputStream()) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0 && b.size() < 1_000_000) b.write(buf, 0, n);
                return b.toString("UTF-8");
            }
        } finally {
            c.disconnect();
        }
    }
}
