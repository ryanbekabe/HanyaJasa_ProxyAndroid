package com.hanyajasa.proxy;

import android.app.PendingIntent;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.ProxyInfo;
import android.net.VpnService;
import android.os.ParcelFileDescriptor;
import android.util.Log;

import java.io.IOException;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * "VPN" ringan tanpa memindahkan paket: VpnService dipakai hanya untuk memasang proxy HTTP sistem
 * (Builder.setHttpProxy, Android 10+) yang menunjuk ke ProxyLokal di 127.0.0.1. Rute yang dipasang hanya satu
 * alamat dummy, jadi lalu lintas lain (game, WhatsApp, dll.) tetap lewat internet biasa. Browser (Chrome dll.)
 * memakai proxy sistem; ProxyLokal meneruskan hanya situs di daftar domain ke server HanyaJasa.
 * Aplikasi ini sendiri dikecualikan dari VPN supaya sambungannya ke server & situs lain tidak berputar balik.
 */
public class TunnelService extends VpnService {
    static final String AKSI_MULAI = "com.hanyajasa.proxy.MULAI";
    static final String AKSI_HENTI = "com.hanyajasa.proxy.HENTI";
    static final String AKSI_MUAT = "com.hanyajasa.proxy.MUAT_ULANG";
    private static final String TAG = "HJProxy";
    private static final long SELANG_SINKRON_MENIT = 30;

    static volatile boolean berjalan = false;

    private ParcelFileDescriptor tun;
    private ProxyLokal proxy;
    private ScheduledExecutorService jadwal;

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String aksi = intent == null ? null : intent.getAction();
        if (AKSI_HENTI.equals(aksi)) {
            new Pengaturan(this).setNyala(false);
            henti();
            stopSelf();
            return START_NOT_STICKY;
        }
        if (AKSI_MUAT.equals(aksi) && berjalan) {
            if (proxy != null) proxy.muatUlang();
            return START_STICKY;
        }
        // AKSI_MULAI, dimulai ulang sistem (intent null), atau VPN selalu aktif ("android.net.VpnService")
        if (!mulai()) {
            stopSelf();
            return START_NOT_STICKY;
        }
        return START_STICKY;
    }

    private synchronized boolean mulai() {
        if (berjalan) return true;
        Pengaturan p = new Pengaturan(this);
        if (!p.tersambung()) {
            p.setStatusTerakhir("Tempel kode sambung dulu sebelum menyalakan proxy.");
            return false;
        }
        try {
            proxy = new ProxyLokal(this);
            int port = proxy.mulai();
            Builder b = new Builder()
                    .setSession("HanyaJasa Proxy")
                    .addAddress("10.215.77.2", 32)
                    .addRoute("10.215.77.1", 32)        // rute dummy: tidak ada paket aplikasi lain yang dibelokkan
                    .addDnsServer("1.1.1.1")
                    .addDnsServer("8.8.8.8")
                    .setHttpProxy(ProxyInfo.buildDirectProxy("127.0.0.1", port))
                    .setMetered(false);
            try {
                b.addDisallowedApplication(getPackageName());
            } catch (PackageManager.NameNotFoundException ignored) { }
            b.setConfigureIntent(PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE));
            tun = b.establish();
            if (tun == null) {   // izin VPN belum diberikan / dicabut
                proxy.henti();
                p.setStatusTerakhir("Izin VPN belum diberikan. Tekan Nyalakan lalu pilih OK.");
                return false;
            }
        } catch (IOException | RuntimeException e) {
            Log.w(TAG, "gagal memulai", e);
            if (proxy != null) proxy.henti();
            p.setStatusTerakhir("Gagal menyalakan proxy: " + e.getClass().getSimpleName());
            return false;
        }
        berjalan = true;
        p.setNyala(true);
        p.setStatusTerakhir("");
        ProxyLokal.galatTerakhir = "";
        jadwal = Executors.newSingleThreadScheduledExecutor();
        jadwal.scheduleWithFixedDelay(this::sinkron, 0, SELANG_SINKRON_MENIT, TimeUnit.MINUTES);
        return true;
    }

    /** Ambil daftar domain & status terbaru dari panel (domain yang ditambah di panel ikut tanpa membuka aplikasi). */
    private void sinkron() {
        try {
            Panel.sinkron(this);
            if (proxy != null) proxy.muatUlang();
        } catch (Panel.TokenDitolak e) {
            new Pengaturan(this).setStatusTerakhir(e.getMessage());
        } catch (Exception e) {
            Log.i(TAG, "sinkron: " + e.getMessage());
        }
    }

    private synchronized void henti() {
        berjalan = false;
        if (jadwal != null) { jadwal.shutdownNow(); jadwal = null; }
        if (proxy != null) { proxy.henti(); proxy = null; }
        if (tun != null) {
            try { tun.close(); } catch (IOException ignored) { }
            tun = null;
        }
    }

    @Override
    public void onRevoke() {
        // VPN lain dinyalakan, atau pengguna memutus dari pengaturan Android
        new Pengaturan(this).setNyala(false);
        henti();
        super.onRevoke();
    }

    @Override
    public void onDestroy() {
        henti();
        super.onDestroy();
    }
}
