package com.hanyajasa.proxy;

import android.content.Context;
import android.content.pm.PackageManager;
import android.net.ConnectivityManager;
import android.system.OsConstants;
import android.util.Base64;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicLong;

import javax.net.ssl.SNIHostName;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/**
 * Proxy HTTP kecil di 127.0.0.1 (port acak) yang dipasang sebagai proxy sistem oleh TunnelService.
 *   - Situs di daftar domain akun → diteruskan ke server HanyaJasa (TLS ke proxy.bekabe.my.id:8443, login Basic
 *     kode:token), sehingga situs melihat IP server HanyaJasa.
 *   - Situs lain → disambungkan langsung dari HP (internet biasa, tidak memakai kuota HanyaJasa).
 * Isi HTTPS tetap terenkripsi ujung-ke-ujung antara browser dan situs: proxy ini hanya melihat nama situs.
 */
final class ProxyLokal {
    static volatile int portAktif = 0;
    /** Pesan penolakan terakhir dari server HanyaJasa (kuota habis, domain ditolak, …) untuk ditampilkan. */
    static volatile String galatTerakhir = "";
    static volatile long galatWaktu = 0;
    static final AtomicLong viaServer = new AtomicLong(), langsung = new AtomicLong();

    private static final int MAKS_KEPALA = 64 * 1024;
    private static final int BATAS_SAMBUNGAN = 256;

    private final Context ctx;
    private final ExecutorService pool = Executors.newCachedThreadPool();
    private final Semaphore batas = new Semaphore(BATAS_SAMBUNGAN);
    private volatile ServerSocket ss;
    private volatile List<String> domain = Collections.emptyList();
    private volatile String server = "", auth = "";
    private volatile int port = 8443;

    ProxyLokal(Context c) {
        ctx = c.getApplicationContext();
        muatUlang();
    }

    /** Baca ulang daftar domain & login dari Pengaturan (setelah sinkron dengan panel). */
    void muatUlang() {
        Pengaturan p = new Pengaturan(ctx);
        domain = Collections.unmodifiableList(p.domain());
        server = p.server();
        port = p.port();
        auth = Base64.encodeToString((p.kode() + ":" + p.token()).getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP);
    }

    int mulai() throws IOException {
        ServerSocket s = new ServerSocket(0, 128, InetAddress.getByName("127.0.0.1"));
        ss = s;
        portAktif = s.getLocalPort();
        pool.execute(() -> {
            while (!s.isClosed()) {
                Socket k;
                try { k = s.accept(); } catch (IOException e) { break; }
                if (!batas.tryAcquire()) { tutup(k); continue; }
                try {
                    pool.execute(() -> {
                        try { layani(k); } catch (Exception ignored) { } finally { tutup(k); batas.release(); }
                    });
                } catch (Exception e) { tutup(k); batas.release(); }
            }
        });
        return portAktif;
    }

    void henti() {
        portAktif = 0;
        try { if (ss != null) ss.close(); } catch (IOException ignored) { }
        pool.shutdownNow();
    }

    // ------------------------------------------------------------------ satu sambungan dari browser

    private void layani(Socket klien) throws Exception {
        klien.setSoTimeout(60_000);
        klien.setTcpNoDelay(true);
        BufferedInputStream in = new BufferedInputStream(klien.getInputStream(), 16384);
        OutputStream out = klien.getOutputStream();
        String kepala = bacaKepala(in);
        if (kepala == null) return;
        if (!aplikasiBoleh(klien)) { jawab(out, 403, "Aplikasi tanpa izin internet tidak boleh memakai proxy ini."); return; }
        String[] baris = kepala.split("\r\n");
        String[] req = baris[0].split(" ");
        if (req.length != 3 || !req[2].startsWith("HTTP/")) { jawab(out, 400, "Permintaan tidak sah."); return; }
        String metode = req[0].toUpperCase(Locale.ROOT), target = req[1];

        if (metode.equals("CONNECT")) {
            String[] hp = hostPort(target, 443);
            if (hp == null) { jawab(out, 400, "Alamat tujuan tidak sah."); return; }
            if (Pengaturan.cocok(hp[0], domain)) connectLewatServer(klien, in, out, hp[0] + ":" + hp[1]);
            else connectLangsung(klien, in, out, hp[0], Integer.parseInt(hp[1]));
            return;
        }
        // http:// biasa (permintaan proxy berbentuk alamat lengkap)
        URI u;
        try { u = new URI(target); } catch (Exception e) { jawab(out, 400, "Alamat tidak sah."); return; }
        if (!"http".equalsIgnoreCase(u.getScheme()) || u.getHost() == null) { jawab(out, 400, "HanyaJasa Proxy: hanya permintaan proxy yang dilayani."); return; }
        String host = u.getHost();
        int p = u.getPort() == -1 ? 80 : u.getPort();
        StringBuilder sb = new StringBuilder();
        boolean lewat = Pengaturan.cocok(host, domain);
        if (lewat) {
            sb.append(baris[0]).append("\r\n");                     // tetap alamat lengkap untuk proxy server
        } else {
            String jalur = u.getRawPath() == null || u.getRawPath().isEmpty() ? "/" : u.getRawPath();
            if (u.getRawQuery() != null) jalur += "?" + u.getRawQuery();
            sb.append(metode).append(' ').append(jalur).append(' ').append(req[2]).append("\r\n");
        }
        for (int i = 1; i < baris.length; i++) {
            String b = baris[i];
            String nama = b.contains(":") ? b.substring(0, b.indexOf(':')).trim().toLowerCase(Locale.ROOT) : "";
            if (nama.equals("proxy-authorization") || nama.equals("proxy-connection") || nama.equals("connection") || nama.equals("keep-alive")) continue;
            sb.append(b).append("\r\n");
        }
        if (lewat) sb.append("Proxy-Authorization: Basic ").append(auth).append("\r\n");
        sb.append("Connection: close\r\n\r\n");     // satu permintaan per sambungan: tujuan bisa berbeda di permintaan berikutnya
        byte[] kirim = sb.toString().getBytes(StandardCharsets.ISO_8859_1);
        Socket tujuan;
        try {
            tujuan = lewat ? sambungServer() : sambungLangsung(host, p);
        } catch (IOException e) {
            jawab(out, 502, "Tidak bisa tersambung ke " + (lewat ? "server HanyaJasa" : host) + ".");
            return;
        }
        try {
            tujuan.getOutputStream().write(kirim);
            tujuan.getOutputStream().flush();
            (lewat ? viaServer : langsung).incrementAndGet();
            pipa(klien, in, tujuan, tujuan.getInputStream());
        } finally {
            tutup(tujuan);
        }
    }

    private void connectLangsung(Socket klien, InputStream in, OutputStream out, String host, int p) throws IOException {
        Socket t;
        try {
            t = sambungLangsung(host, p);
        } catch (IOException e) {
            jawab(out, 502, "Tidak bisa tersambung ke " + host + ".");
            return;
        }
        try {
            out.write("HTTP/1.1 200 Connection Established\r\n\r\n".getBytes(StandardCharsets.ISO_8859_1));
            out.flush();
            langsung.incrementAndGet();
            pipa(klien, in, t, t.getInputStream());
        } finally {
            tutup(t);
        }
    }

    private void connectLewatServer(Socket klien, InputStream in, OutputStream out, String target) throws IOException {
        Socket s;
        try {
            s = sambungServer();
        } catch (IOException e) {
            catatGalat("Server HanyaJasa tidak bisa dihubungi (" + e.getClass().getSimpleName() + "). Periksa internet.");
            jawab(out, 502, "Server HanyaJasa tidak bisa dihubungi.");
            return;
        }
        try {
            OutputStream so = s.getOutputStream();
            BufferedInputStream si = new BufferedInputStream(s.getInputStream(), 16384);
            so.write(("CONNECT " + target + " HTTP/1.1\r\nHost: " + target + "\r\nProxy-Authorization: Basic " + auth
                    + "\r\nUser-Agent: HanyaJasaProxyAndroid/" + BuildConfig.VERSION_NAME + "\r\n\r\n").getBytes(StandardCharsets.ISO_8859_1));
            so.flush();
            String kepala = bacaKepala(si);
            if (kepala == null) { jawab(out, 502, "Server HanyaJasa memutus sambungan."); return; }
            String status = kepala.split("\r\n", 2)[0];
            if (status.matches("HTTP/1\\.[01] 200.*")) {
                out.write("HTTP/1.1 200 Connection Established\r\n\r\n".getBytes(StandardCharsets.ISO_8859_1));
                out.flush();
                viaServer.incrementAndGet();
                pipa(klien, in, s, si);
                return;
            }
            // ditolak: ambil pesannya (badan teks pendek, server menutup sambungan setelahnya)
            s.setSoTimeout(5000);
            String isi = "";
            try { isi = bacaSampai(si, 2048).trim(); } catch (IOException ignored) { }
            int kode = 502;
            try { kode = Integer.parseInt(status.split(" ")[1]); } catch (Exception ignored) { }
            if (kode == 407) isi = "Kode sambung ditolak server (perangkat dihapus atau kode diganti). Tempel kode sambung baru.";
            catatGalat(isi.isEmpty() ? "Server HanyaJasa menolak (" + status + ")" : isi);
            // 407 tidak diteruskan apa adanya agar browser tidak memunculkan kotak login proxy
            jawab(out, kode == 407 ? 403 : kode, isi.isEmpty() ? "Ditolak server HanyaJasa." : isi);
        } finally {
            tutup(s);
        }
    }

    // ------------------------------------------------------------------ sambungan keluar

    private Socket sambungServer() throws IOException {
        String h = server;
        int p = port;
        Socket polos = new Socket();
        try {
            polos.connect(new InetSocketAddress(h, p), 15_000);
            SSLSocket s = (SSLSocket) ((SSLSocketFactory) SSLSocketFactory.getDefault()).createSocket(polos, h, p, true);
            SSLParameters par = s.getSSLParameters();
            par.setServerNames(Collections.singletonList(new SNIHostName(h)));
            par.setEndpointIdentificationAlgorithm("HTTPS");   // sertifikat harus sah untuk nama server
            s.setSSLParameters(par);
            s.setSoTimeout(30_000);
            s.startHandshake();
            s.setSoTimeout(0);
            s.setTcpNoDelay(true);
            return s;
        } catch (IOException | RuntimeException e) {
            tutup(polos);
            throw e instanceof IOException ? (IOException) e : new IOException(e);
        }
    }

    private static Socket sambungLangsung(String host, int p) throws IOException {
        Socket s = new Socket();
        try {
            s.connect(new InetSocketAddress(host, p), 15_000);
            s.setTcpNoDelay(true);
            return s;
        } catch (IOException e) {
            tutup(s);
            throw e;
        }
    }

    /** Salin dua arah sampai salah satu sisi selesai; sisi lain diberi waktu sebentar lalu ditutup. */
    private void pipa(Socket a, InputStream aIn, Socket b, InputStream bIn) {
        try { a.setSoTimeout(0); b.setSoTimeout(0); } catch (IOException ignored) { }
        Thread t = new Thread(() -> {
            salin(aIn, b);
            try { b.shutdownOutput(); } catch (Exception e) { tutup(b); }
        }, "pipa");
        t.setDaemon(true);
        t.start();
        salin(bIn, a);
        try { a.shutdownOutput(); } catch (Exception e) { tutup(a); }
        try { t.join(30_000); } catch (InterruptedException ignored) { }
        tutup(a);
        tutup(b);
    }

    private static void salin(InputStream in, Socket ke) {
        byte[] buf = new byte[32 * 1024];
        try {
            OutputStream out = ke.getOutputStream();
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
                out.flush();
            }
        } catch (IOException ignored) { }
    }

    // ------------------------------------------------------------------ utilitas

    /** Baca kepala HTTP sampai baris kosong (ISO-8859-1). null bila sambungan ditutup / terlalu panjang. */
    static String bacaKepala(InputStream in) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream(1024);
        int c, cocok = 0;
        while ((c = in.read()) != -1) {
            b.write(c);
            if (b.size() > MAKS_KEPALA) return null;
            cocok = (c == '\r' && (cocok == 0 || cocok == 2)) || (c == '\n' && (cocok == 1 || cocok == 3)) ? cocok + 1 : (c == '\r' ? 1 : 0);
            if (cocok == 4) {
                String s = b.toString("ISO-8859-1");
                return s.substring(0, s.length() - 4);
            }
        }
        return null;
    }

    private static String bacaSampai(InputStream in, int maks) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        byte[] buf = new byte[512];
        int n;
        while (b.size() < maks && (n = in.read(buf)) > 0) b.write(buf, 0, Math.min(n, maks - b.size()));
        return b.toString("UTF-8");
    }

    /** "host:port" atau "[ipv6]:port" → {host, port}; null bila tidak sah. */
    static String[] hostPort(String s, int bawaan) {
        String host, p;
        if (s.startsWith("[")) {
            int t = s.indexOf(']');
            if (t < 0) return null;
            host = s.substring(1, t);
            p = s.length() > t + 2 && s.charAt(t + 1) == ':' ? s.substring(t + 2) : String.valueOf(bawaan);
        } else {
            int t = s.lastIndexOf(':');
            host = t < 0 ? s : s.substring(0, t);
            p = t < 0 ? String.valueOf(bawaan) : s.substring(t + 1);
        }
        try {
            int n = Integer.parseInt(p);
            if (n < 1 || n > 65535 || host.isEmpty()) return null;
            return new String[]{host, String.valueOf(n)};
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static void jawab(OutputStream out, int kode, String pesan) {
        try {
            byte[] isi = (pesan + "\n").getBytes(StandardCharsets.UTF_8);
            String alasan = kode == 403 ? "Forbidden" : kode == 400 ? "Bad Request" : kode == 429 ? "Too Many Requests" : "Bad Gateway";
            out.write(("HTTP/1.1 " + kode + " " + alasan + "\r\nContent-Type: text/plain; charset=utf-8\r\nContent-Length: " + isi.length
                    + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.ISO_8859_1));
            out.write(isi);
            out.flush();
        } catch (IOException ignored) { }
    }

    private static void catatGalat(String s) {
        galatTerakhir = s.length() > 300 ? s.substring(0, 300) + "…" : s;
        galatWaktu = System.currentTimeMillis();
    }

    /** Hanya aplikasi yang punya izin INTERNET boleh memakai proxy (cegah aplikasi tanpa izin internet "menumpang"). */
    private boolean aplikasiBoleh(Socket k) {
        try {
            ConnectivityManager cm = ctx.getSystemService(ConnectivityManager.class);
            int uid = cm.getConnectionOwnerUid(OsConstants.IPPROTO_TCP,
                    new InetSocketAddress(k.getInetAddress(), k.getPort()), new InetSocketAddress(k.getLocalAddress(), k.getLocalPort()));
            if (uid < 0 || uid == android.os.Process.myUid() || uid < android.os.Process.FIRST_APPLICATION_UID) return true;
            PackageManager pm = ctx.getPackageManager();
            String[] paket = pm.getPackagesForUid(uid);
            if (paket == null) return true;
            for (String pk : paket) if (pm.checkPermission(android.Manifest.permission.INTERNET, pk) == PackageManager.PERMISSION_GRANTED) return true;
            return false;
        } catch (Exception e) {
            return true;   // pemeriksaan tidak tersedia di HP ini: jangan menghalangi
        }
    }

    static void tutup(Socket s) {
        try { if (s != null) s.close(); } catch (IOException ignored) { }
    }
}
