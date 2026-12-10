package com.hanyajasa.proxy;

import android.content.Context;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/** Mengambil konfigurasi perangkat dari panel: GET {panel}/api/konfigurasi, Authorization: Bearer kode:token. */
final class Panel {
    /** Kode sambung ditolak panel (perangkat dihapus / kode diganti). */
    static final class TokenDitolak extends Exception {
        TokenDitolak(String m) { super(m); }
    }

    private Panel() { }

    /** Ambil & simpan konfigurasi. Melempar Exception berisi pesan yang bisa ditampilkan. Jangan dipanggil di UI thread. */
    static JSONObject sinkron(Context c) throws Exception {
        Pengaturan p = new Pengaturan(c);
        if (!p.tersambung()) throw new Exception("Belum tersambung. Tempel kode sambung dulu.");
        HttpURLConnection h = (HttpURLConnection) new URL(p.panel() + "/api/konfigurasi").openConnection();
        try {
            h.setConnectTimeout(15000);
            h.setReadTimeout(20000);
            h.setInstanceFollowRedirects(false);
            h.setRequestProperty("Authorization", "Bearer " + p.kode() + ":" + p.token());
            h.setRequestProperty("Accept", "application/json");
            h.setRequestProperty("User-Agent", "HanyaJasaProxyAndroid/" + BuildConfig.VERSION_NAME);
            int kode = h.getResponseCode();
            InputStream in = kode >= 400 ? h.getErrorStream() : h.getInputStream();
            String isi = baca(in);
            JSONObject j;
            try { j = new JSONObject(isi); } catch (Exception e) { throw new Exception("Jawaban panel tidak dikenali (HTTP " + kode + ")."); }
            if (kode == 401) throw new TokenDitolak(j.optString("pesan", "Kode sambung tidak berlaku lagi. Buat kode baru di panel."));
            if (kode != 200 || !j.optBoolean("ok")) throw new Exception(j.optString("pesan", "Panel menolak (HTTP " + kode + ")."));
            p.simpanKonfigurasi(j);
            return j;
        } catch (java.io.IOException e) {
            throw new Exception("Panel tidak bisa dihubungi. Periksa internet.");
        } finally {
            h.disconnect();
        }
    }

    static String baca(InputStream in) throws java.io.IOException {
        if (in == null) return "";
        try (InputStream i = in; ByteArrayOutputStream b = new ByteArrayOutputStream()) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = i.read(buf)) > 0 && b.size() < 1_000_000) b.write(buf, 0, n);
            return b.toString("UTF-8");
        }
    }
}
