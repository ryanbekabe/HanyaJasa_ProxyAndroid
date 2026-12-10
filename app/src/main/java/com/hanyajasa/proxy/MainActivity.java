package com.hanyajasa.proxy;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.net.VpnService;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONObject;

import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.URL;
import java.text.NumberFormat;
import java.util.List;
import java.util.Locale;

/** Layar utama: tempel kode sambung, nyalakan/matikan, kuota & saldo, Cek IP, isi deposit, cek pembaruan. */
public class MainActivity extends Activity {
    private static final int MINTA_VPN = 1;
    private static final int BIRU = 0xFF1D5FD1, HIJAU = 0xFF0F7B45, MERAH = 0xFFB42318, ABU = 0xFF667085;

    private Pengaturan p;
    private final Handler h = new Handler(Looper.getMainLooper());
    private LinearLayout akar, grupSambung, grupUtama;
    private TextView teksStatus, teksAkun, teksData, teksSaldo, teksPesan, teksDomain, teksIp, teksVersi;
    private ProgressBar meter;
    private Button tombolNyala;
    private EditText isianKode;
    private final Runnable segarkan = new Runnable() {
        @Override public void run() { tampilkan(); h.postDelayed(this, 3000); }
    };

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        p = new Pengaturan(this);
        bangunTampilan();
        Pembaruan.cekOtomatis(this);
    }

    @Override
    protected void onResume() {
        super.onResume();
        tampilkan();
        h.postDelayed(segarkan, 3000);
        if (p.tersambung() && System.currentTimeMillis() - p.sinkronTerakhir() > 5 * 60_000) sinkron(false);
    }

    @Override
    protected void onPause() {
        super.onPause();
        h.removeCallbacks(segarkan);
    }

    // ------------------------------------------------------------------ tampilan

    private int dp(int n) { return (int) (n * getResources().getDisplayMetrics().density); }

    private TextView teks(LinearLayout ke, String s, float sp, boolean tebal, int warna) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(warna);
        if (tebal) t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setPadding(0, dp(4), 0, dp(4));
        t.setTextIsSelectable(false);
        ke.addView(t);
        return t;
    }

    private Button tombol(LinearLayout ke, String s, View.OnClickListener l) {
        Button t = new Button(this);
        t.setText(s);
        t.setAllCaps(false);
        t.setOnClickListener(l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(6);
        ke.addView(t, lp);
        return t;
    }

    private LinearLayout grup(LinearLayout ke) {
        LinearLayout g = new LinearLayout(this);
        g.setOrientation(LinearLayout.VERTICAL);
        ke.addView(g);
        return g;
    }

    private void bangunTampilan() {
        ScrollView gulung = new ScrollView(this);
        akar = new LinearLayout(this);
        akar.setOrientation(LinearLayout.VERTICAL);
        akar.setPadding(dp(18), dp(16), dp(18), dp(24));
        gulung.addView(akar);
        setContentView(gulung);

        teks(akar, "HanyaJasa Proxy", 22, true, BIRU);
        teks(akar, "Buka situs pilihan (PCare/BPJS, dll.) lewat IP server HanyaJasa di Indonesia. Situs lain tetap memakai internet biasa.", 14, false, ABU);

        teksStatus = teks(akar, "", 18, true, Color.WHITE);
        teksStatus.setGravity(Gravity.CENTER);
        teksStatus.setPadding(dp(12), dp(14), dp(12), dp(14));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(12);
        teksStatus.setLayoutParams(lp);

        teksPesan = teks(akar, "", 14, false, MERAH);

        // --- belum tersambung
        grupSambung = grup(akar);
        teks(grupSambung, "Tempel kode sambung", 17, true, BIRU);
        teks(grupSambung, "Buat di panel " + p.panel().replace("https://", "") + " → Komputer & HP → \"Tambah & buat kode sambung\", lalu salin dan tempel di sini.", 14, false, ABU);
        isianKode = new EditText(this);
        isianKode.setHint("HJP1.…");
        isianKode.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        isianKode.setMinLines(3);
        isianKode.setTypeface(Typeface.MONOSPACE);
        isianKode.setTextSize(12);
        grupSambung.addView(isianKode);
        tombol(grupSambung, "Tempel dari papan klip", v -> {
            ClipboardManager cm = getSystemService(ClipboardManager.class);
            ClipData c = cm == null ? null : cm.getPrimaryClip();
            if (c != null && c.getItemCount() > 0 && c.getItemAt(0).coerceToText(this) != null) isianKode.setText(c.getItemAt(0).coerceToText(this));
            else pesan("Papan klip kosong. Salin kode sambung dari panel dulu.", true);
        });
        tombol(grupSambung, "Sambungkan", v -> sambungkan());
        tombol(grupSambung, "Daftar / masuk panel", v -> buka(p.panel() + "/saya"));

        // --- sudah tersambung
        grupUtama = grup(akar);
        tombolNyala = tombol(grupUtama, "Nyalakan", v -> {
            if (TunnelService.berjalan) matikan(); else nyalakan();
        });
        teks(grupUtama, "Akun", 17, true, BIRU);
        teksAkun = teks(grupUtama, "", 14, false, Color.BLACK);
        teksData = teks(grupUtama, "", 14, false, Color.BLACK);
        meter = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        meter.setMax(100);
        grupUtama.addView(meter, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        teksSaldo = teks(grupUtama, "", 14, false, Color.BLACK);
        tombol(grupUtama, "Isi deposit / beli kuota / langganan", v -> buka(p.panel() + "/saya#saldo"));
        teks(grupUtama, "Situs yang lewat server HanyaJasa", 17, true, BIRU);
        teksDomain = teks(grupUtama, "", 14, false, Color.BLACK);
        tombol(grupUtama, "Ubah daftar situs (di panel)", v -> buka(p.panel() + "/saya#domain"));
        teks(grupUtama, "Periksa", 17, true, BIRU);
        teksIp = teks(grupUtama, "Tekan Cek IP setelah proxy menyala: hasilnya harus IP server HanyaJasa.", 14, false, ABU);
        tombol(grupUtama, "Cek IP", v -> cekIp());
        tombol(grupUtama, "Sinkronkan dengan panel", v -> sinkron(true));
        tombol(grupUtama, "Lupakan kode sambung", v -> new AlertDialog.Builder(this)
                .setTitle("Lupakan kode sambung?")
                .setMessage("Proxy dimatikan dan kode sambung dihapus dari HP ini. Perangkat di panel tidak terhapus.")
                .setPositiveButton("Lupakan", (d, w) -> { matikan(); p.lupakan(); tampilkan(); })
                .setNegativeButton("Batal", null).show());

        teks(akar, "Lainnya", 17, true, BIRU);
        teks(akar, "Bekerja untuk browser yang memakai proxy sistem (Chrome, Edge, Samsung Internet, Firefox). "
                + "Android menampilkan ikon kunci VPN selama proxy menyala; hanya situs di daftar yang lewat server HanyaJasa.", 13, false, ABU);
        tombol(akar, "Cek pembaruan", v -> Pembaruan.cek(this, true));
        tombol(akar, "Bantuan WhatsApp", v -> buka("https://wa.me/6282254205110?text=" + Uri.encode("Halo admin, saya perlu bantuan aplikasi HanyaJasa Proxy Android.")));
        teksVersi = teks(akar, "Versi " + BuildConfig.VERSION_NAME + " · Powered by HanyaJasa.Com", 12, false, ABU);
        teksVersi.setGravity(Gravity.CENTER);
    }

    private void kotakStatus(String s, int warna) {
        teksStatus.setText(s);
        GradientDrawable g = new GradientDrawable();
        g.setColor(warna);
        g.setCornerRadius(dp(10));
        teksStatus.setBackground(g);
    }

    private void pesan(String s, boolean galat) {
        teksPesan.setText(s == null ? "" : s);
        teksPesan.setTextColor(galat ? MERAH : HIJAU);
        teksPesan.setVisibility(s == null || s.isEmpty() ? View.GONE : View.VISIBLE);
    }

    private static String ukuran(long b) {
        if (b >= 1L << 30) return String.format(Locale.ROOT, "%.2f GB", b / (double) (1L << 30)).replace('.', ',');
        if (b >= 1L << 20) return String.format(Locale.ROOT, "%.1f MB", b / (double) (1L << 20)).replace('.', ',');
        return (b >> 10) + " KB";
    }

    private static String rupiah(long n) {
        return "Rp" + NumberFormat.getIntegerInstance(new Locale("in", "ID")).format(n);
    }

    private void tampilkan() {
        boolean sambung = p.tersambung();
        grupSambung.setVisibility(sambung ? View.GONE : View.VISIBLE);
        grupUtama.setVisibility(sambung ? View.VISIBLE : View.GONE);
        if (!sambung) {
            kotakStatus("BELUM TERSAMBUNG", ABU);
            String st = p.statusTerakhir();
            if (!st.isEmpty()) pesan(st, true);
            return;
        }
        JSONObject s = p.status();
        boolean nyala = TunnelService.berjalan;
        String ip = p.ipServer();
        kotakStatus(nyala ? "AKTIF — situs pilihan lewat IP " + (ip.isEmpty() ? "server HanyaJasa" : ip) : "MATI — semua situs memakai internet biasa", nyala ? HIJAU : ABU);
        tombolNyala.setText(nyala ? "Matikan" : "Nyalakan");

        String paket = s.optString("paket", "");
        teksAkun.setText("Perangkat: " + (p.nama().isEmpty() ? p.kode() : p.nama()) + " (" + p.kode() + ")\nPaket: "
                + (paket.equals("langganan") ? "Langganan s.d. " + s.optString("langganan_sampai", "").replaceFirst("T.*", "")
                : paket.equals("gratis") ? "Gratis " + ukuran(s.optLong("kuota_gratis_byte", 100L << 20)) + " per bulan" : "-"));
        long kuota = s.optLong("kuota_byte", 0), pakai = s.optLong("terpakai_byte", 0);
        teksData.setText("Data bulan ini: " + ukuran(pakai) + (kuota > 0 ? " dari " + ukuran(kuota) + " (sisa " + ukuran(Math.max(0, kuota - pakai)) + ")" : " (tanpa batas)"));
        meter.setProgress(kuota > 0 ? (int) Math.min(100, pakai * 100 / kuota) : 0);
        meter.setVisibility(kuota > 0 ? View.VISIBLE : View.GONE);
        teksSaldo.setText("Saldo deposit: " + rupiah(s.optLong("saldo", 0)) + " · kuota tambahan " + rupiah(s.optLong("harga_gb", 5000)) + "/GB"
                + (s.optBoolean("isi_otomatis", true) ? ", dibeli otomatis saat kuota hampir habis" : ""));
        List<String> d = p.domainAkun();
        teksDomain.setText(d.isEmpty() ? "(belum ada — tekan Sinkronkan)" : "• " + String.join("\n• ", d) + "\n(subdomain otomatis ikut)");

        String galat = ProxyLokal.galatTerakhir, st = p.statusTerakhir(), msg = s.optString("pesan", "");
        if (nyala && !galat.isEmpty() && System.currentTimeMillis() - ProxyLokal.galatWaktu < 10 * 60_000) pesan(galat, true);
        else if (!st.isEmpty()) pesan(st, true);
        else if (!msg.isEmpty()) pesan(msg, kuota > 0 && pakai >= kuota);
        else pesan("", false);
    }

    // ------------------------------------------------------------------ aksi

    private void sambungkan() {
        try {
            JSONObject j = Pengaturan.uraiKode(isianKode.getText().toString());
            p.simpanSambung(j);
            p.setStatusTerakhir("");
            isianKode.setText("");
            pesan("Memeriksa kode sambung ke panel…", false);
            tampilkan();
            sinkron(true);
        } catch (Exception e) {
            pesan(e.getMessage(), true);
        }
    }

    private void sinkron(boolean manual) {
        if (manual) pesan("Menyinkronkan…", false);
        new Thread(() -> {
            String g = null;
            boolean tokenDitolak = false;
            try { Panel.sinkron(this); } catch (Panel.TokenDitolak e) { g = e.getMessage(); tokenDitolak = true; } catch (Exception e) { g = e.getMessage(); }
            final String galat = g;
            final boolean td = tokenDitolak;
            runOnUiThread(() -> {
                if (isFinishing()) return;
                if (td) p.setStatusTerakhir(galat); else if (galat == null) p.setStatusTerakhir("");
                if (TunnelService.berjalan) startService(new Intent(this, TunnelService.class).setAction(TunnelService.AKSI_MUAT));
                tampilkan();
                if (galat != null) pesan(galat, true);
                else if (manual) pesan("Tersambung ke panel. Daftar situs & kuota diperbarui." + (TunnelService.berjalan ? "" : " Tekan Nyalakan."), false);
            });
        }, "sinkron").start();
    }

    private void nyalakan() {
        Intent izin = VpnService.prepare(this);
        if (izin != null) {
            new AlertDialog.Builder(this)
                    .setTitle("Izin VPN")
                    .setMessage("Android akan meminta izin \"permintaan sambungan\" (VPN). HanyaJasa Proxy memakainya hanya untuk memasang proxy browser: "
                            + "hanya situs di daftar yang lewat server HanyaJasa, sisanya tetap internet biasa. Tekan OK pada dialog berikutnya.")
                    .setPositiveButton("Lanjut", (d, w) -> {
                        try { startActivityForResult(izin, MINTA_VPN); } catch (Exception e) { pesan("Dialog izin VPN tidak bisa dibuka di HP ini.", true); }
                    })
                    .setNegativeButton("Batal", null).show();
            return;
        }
        mulaiLayanan();
    }

    @Override
    protected void onActivityResult(int kode, int hasil, Intent data) {
        super.onActivityResult(kode, hasil, data);
        if (kode == MINTA_VPN) {
            if (hasil == RESULT_OK) mulaiLayanan();
            else pesan("Izin VPN ditolak. Proxy tidak bisa dinyalakan tanpa izin ini.", true);
        }
    }

    private void mulaiLayanan() {
        startService(new Intent(this, TunnelService.class).setAction(TunnelService.AKSI_MULAI));
        pesan("Menyalakan…", false);
        h.postDelayed(() -> {
            tampilkan();
            if (TunnelService.berjalan) pesan("Proxy menyala. Buka situs di browser, atau tekan Cek IP.", false);
        }, 1200);
    }

    private void matikan() {
        startService(new Intent(this, TunnelService.class).setAction(TunnelService.AKSI_HENTI));
        h.postDelayed(this::tampilkan, 600);
    }

    private void cekIp() {
        int port = ProxyLokal.portAktif;
        if (!TunnelService.berjalan || port == 0) { teksIp.setText("Nyalakan proxy dulu, lalu tekan Cek IP."); teksIp.setTextColor(MERAH); return; }
        teksIp.setText("Memeriksa…");
        teksIp.setTextColor(ABU);
        new Thread(() -> {
            String hasil;
            int warna;
            try {
                // lewat proxy lokal, sama seperti browser (api.ipify.org termasuk domain global → lewat server HanyaJasa)
                HttpURLConnection c = (HttpURLConnection) new URL("https://api.ipify.org/?format=json")
                        .openConnection(new Proxy(Proxy.Type.HTTP, new InetSocketAddress("127.0.0.1", port)));
                c.setConnectTimeout(15000);
                c.setReadTimeout(20000);
                int kode = c.getResponseCode();
                if (kode != 200) throw new Exception(ProxyLokal.galatTerakhir.isEmpty() ? "HTTP " + kode : ProxyLokal.galatTerakhir);
                String ip = new JSONObject(Panel.baca(c.getInputStream())).optString("ip");
                c.disconnect();
                boolean cocok = !p.ipServer().isEmpty() && ip.equals(p.ipServer());
                hasil = cocok ? "IP terlihat: " + ip + " — server HanyaJasa ✓" : "IP terlihat: " + ip + (p.ipServer().isEmpty() ? "" : " — BUKAN server HanyaJasa (" + p.ipServer() + ")");
                warna = cocok ? HIJAU : MERAH;
            } catch (Exception e) {
                hasil = "Gagal mengecek IP: " + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
                warna = MERAH;
            }
            final String t = hasil;
            final int w = warna;
            runOnUiThread(() -> { teksIp.setText(t); teksIp.setTextColor(w); });
        }, "cek-ip").start();
    }

    private void buka(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (Exception e) {
            pesan("Tidak ada browser untuk membuka " + url, true);
        }
    }
}
