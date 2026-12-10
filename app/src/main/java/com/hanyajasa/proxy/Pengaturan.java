package com.hanyajasa.proxy;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Penyimpanan kode sambung & konfigurasi dari panel (SharedPreferences privat aplikasi; allowBackup=false).
 * Kode sambung "HJP1.<base64url JSON>" sama dengan yang dipakai ekstensi Chrome: dibuat di panel → Komputer &amp; HP.
 */
final class Pengaturan {
    private final SharedPreferences sp;

    Pengaturan(Context c) {
        sp = c.getApplicationContext().getSharedPreferences("proxy", Context.MODE_PRIVATE);
    }

    String kode() { return sp.getString("kode", ""); }
    String token() { return sp.getString("token", ""); }
    String server() { return sp.getString("server", ""); }
    int port() { return sp.getInt("port", 8443); }
    String panel() { return sp.getString("panel", "https://proxy.bekabe.my.id"); }
    String ipServer() { return sp.getString("ip", ""); }
    String nama() { return sp.getString("nama", ""); }
    boolean tersambung() { return !kode().isEmpty() && !token().isEmpty() && !server().isEmpty(); }

    /** Pengguna ingin proxy menyala (dipakai saat aplikasi dibuka ulang / HP dinyalakan ulang). */
    boolean nyala() { return sp.getBoolean("nyala", false); }
    void setNyala(boolean b) { sp.edit().putBoolean("nyala", b).apply(); }

    String statusTerakhir() { return sp.getString("status_terakhir", ""); }
    void setStatusTerakhir(String s) { sp.edit().putString("status_terakhir", s).apply(); }

    /** Konfigurasi terakhir dari /api/konfigurasi (kuota, saldo, paket, pesan); {} bila belum pernah. */
    JSONObject status() {
        try { return new JSONObject(sp.getString("status", "{}")); } catch (Exception e) { return new JSONObject(); }
    }

    long sinkronTerakhir() { return sp.getLong("sinkron", 0); }

    /** Domain yang dilewatkan server HanyaJasa (domain akun + domain global, mis. api.ipify.org untuk Cek IP). */
    List<String> domain() {
        List<String> d = new ArrayList<>();
        for (String k : new String[]{"domain", "domain_global"}) {
            try {
                JSONArray a = new JSONArray(sp.getString(k, "[]"));
                for (int i = 0; i < a.length(); i++) {
                    String s = normal(a.optString(i, ""));
                    if (!s.isEmpty() && !d.contains(s)) d.add(s);
                }
            } catch (Exception ignored) { }
        }
        return d;
    }

    /** Domain akun saja (untuk ditampilkan). */
    List<String> domainAkun() {
        List<String> d = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(sp.getString("domain", "[]"));
            for (int i = 0; i < a.length(); i++) d.add(a.optString(i, ""));
        } catch (Exception ignored) { }
        return d;
    }

    static String normal(String s) {
        s = s == null ? "" : s.trim().toLowerCase(Locale.ROOT);
        while (s.endsWith(".")) s = s.substring(0, s.length() - 1);
        return s.matches("[a-z0-9.-]{1,253}") ? s : "";
    }

    /** host persis sama dengan domain di daftar, atau subdomainnya. */
    static boolean cocok(String host, List<String> daftar) {
        String h = normal(host);
        if (h.isEmpty()) return false;
        for (String d : daftar) if (h.equals(d) || h.endsWith("." + d)) return true;
        return false;
    }

    /** Urai & periksa kode sambung; kembalikan JSON-nya atau lempar Exception berisi pesan untuk pengguna. */
    static JSONObject uraiKode(String masukan) throws Exception {
        String s = masukan == null ? "" : masukan.replaceAll("\\s+", "");
        int i = s.indexOf("HJP1.");
        if (i < 0) throw new Exception("Kode sambung harus diawali \"HJP1.\". Salin dari panel → Komputer & HP.");
        String b = s.substring(i + 5);
        JSONObject j;
        try {
            j = new JSONObject(new String(Base64.decode(b, Base64.URL_SAFE | Base64.NO_WRAP | Base64.NO_PADDING), StandardCharsets.UTF_8));
        } catch (Exception e) {
            throw new Exception("Kode sambung terpotong atau rusak. Salin ulang seluruhnya.");
        }
        String kode = j.optString("kode"), token = j.optString("token"), server = j.optString("server"), panel = j.optString("panel");
        int port = j.optInt("port", 0);
        if (!kode.matches("k[a-z0-9]{9}") || !token.matches("[a-f0-9]{40}")) throw new Exception("Isi kode sambung tidak sah.");
        if (!server.matches("[a-z0-9.-]{4,253}") || port < 1 || port > 65535) throw new Exception("Alamat server di kode sambung tidak sah.");
        if (!panel.matches("https://[a-z0-9.-]{4,253}(:[0-9]{1,5})?")) throw new Exception("Alamat panel di kode sambung tidak sah.");
        return j;
    }

    void simpanSambung(JSONObject j) {
        sp.edit()
                .putString("kode", j.optString("kode"))
                .putString("token", j.optString("token"))
                .putString("server", j.optString("server"))
                .putInt("port", j.optInt("port", 8443))
                .putString("panel", j.optString("panel"))
                .putString("ip", j.optString("ip", ""))
                .putString("nama", j.optString("nama", ""))
                .putString("domain", "[]")
                .putString("domain_global", "[]")
                .putString("status", "{}")
                .putLong("sinkron", 0)
                .apply();
    }

    /** Simpan jawaban /api/konfigurasi. Server & port hanya diterima bila sah. */
    void simpanKonfigurasi(JSONObject j) {
        SharedPreferences.Editor e = sp.edit();
        JSONArray d = j.optJSONArray("domain"), g = j.optJSONArray("domain_global");
        if (d != null) e.putString("domain", d.toString());
        if (g != null) e.putString("domain_global", g.toString());
        String server = j.optString("server", "");
        int port = j.optInt("port", 0);
        if (server.matches("[a-z0-9.-]{4,253}") && port > 0 && port < 65536) e.putString("server", server).putInt("port", port);
        if (!j.optString("ip", "").isEmpty()) e.putString("ip", j.optString("ip"));
        if (!j.optString("nama", "").isEmpty()) e.putString("nama", j.optString("nama"));
        e.putString("status", j.toString()).putLong("sinkron", System.currentTimeMillis()).apply();
    }

    void lupakan() {
        sp.edit().remove("kode").remove("token").remove("server").remove("port").remove("ip").remove("nama")
                .remove("domain").remove("domain_global").remove("status").remove("sinkron").putBoolean("nyala", false).apply();
    }
}
