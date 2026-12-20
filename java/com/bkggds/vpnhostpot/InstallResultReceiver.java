package com.bkggds.vpnhostpot;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.widget.Toast;

/** Receives the result of an in-app update installation session. */
public class InstallResultReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null) return;
        int status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
        String msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            Intent confirm = intent.getParcelableExtra(Intent.EXTRA_INTENT);
            if (confirm != null) {
                confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                try {
                    context.startActivity(confirm);
                } catch (Throwable t) {
                    toast(context, Lang.t(context, "Không mở được trình cài đặt"));
                }
            }
        } else if (status == PackageInstaller.STATUS_SUCCESS) {
            toast(context, Lang.t(context, "Đã cài đặt bản cập nhật"));
        } else {
            String detail = msg == null || msg.isEmpty() ? ("status " + status) : msg;
            toast(context, Lang.t(context, "Cài đặt thất bại: ") + detail);
        }
    }

    private void toast(Context c, String text) {
        try {
            Toast.makeText(c.getApplicationContext(), text, Toast.LENGTH_LONG).show();
        } catch (Throwable ignored) {}
    }
}
