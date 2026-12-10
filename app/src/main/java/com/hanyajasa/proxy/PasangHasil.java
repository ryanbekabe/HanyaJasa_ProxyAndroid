package com.hanyajasa.proxy;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.widget.Toast;

import java.io.File;

/** Menerima status dari PackageInstaller: menampilkan konfirmasi pemasangan, atau pesan gagal. */
public class PasangHasil extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent i) {
        if (!PasangPembaruan.AKSI_HASIL.equals(i.getAction())) return;
        int status = i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
        Pengaturan p = new Pengaturan(c);
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            Intent konfirmasi = i.getParcelableExtra(Intent.EXTRA_INTENT);
            if (konfirmasi != null) {
                konfirmasi.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                c.startActivity(konfirmasi);
            }
            return;
        }
        new File(c.getCacheDir(), "pembaruan.apk").delete();
        if (status == PackageInstaller.STATUS_SUCCESS) return;
        String alasan = i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
        String pesan = status == PackageInstaller.STATUS_FAILURE_ABORTED ? "Pemasangan pembaruan dibatalkan."
                : status == PackageInstaller.STATUS_FAILURE_CONFLICT ? "Pembaruan bertabrakan dengan versi terpasang (tanda tangan berbeda?). Uninstall lalu pasang dari GitHub Releases."
                : status == PackageInstaller.STATUS_FAILURE_STORAGE ? "Ruang penyimpanan HP tidak cukup untuk memasang pembaruan."
                : "Pembaruan gagal dipasang" + (alasan != null ? ": " + alasan : ".");
        p.setStatusTerakhir(pesan);
        Toast.makeText(c, pesan, Toast.LENGTH_LONG).show();
    }
}
