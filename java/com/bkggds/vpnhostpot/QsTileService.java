package com.bkggds.vpnhostpot;

import android.app.PendingIntent;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.drawable.Icon;
import android.os.Build;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;
import android.widget.Toast;

import rikka.shizuku.Shizuku;

/** Quick Settings tile: start/stop VPN hotspot sharing without opening the app. */
public class QsTileService extends TileService {
    private static final String PREFS = "vpnhotspot";

    @Override
    public void onStartListening() {
        super.onStartListening();
        updateTile();
        try {
            SharedPreferences p = getSharedPreferences(PREFS, MODE_PRIVATE);
            if (!GatewayController.isActive()
                    && p.getBoolean("gateway_was_active", false)) {
                GatewayController.sync(this, new Runnable() {
                    @Override public void run() {
                        updateTile();
                    }
                });
            }
        } catch (Throwable ignored) {}
    }

    @Override
    public void onClick() {
        super.onClick();
        boolean active = GatewayController.isActive()
                || "STARTING".equals(GatewayController.getState());
        if (active) {
            Intent svc = new Intent(this, GatewayFgService.class)
                    .setAction(GatewayFgService.ACTION_STOP);
            try {
                startForegroundService(svc);
            } catch (Throwable t) {
                try { startService(svc); } catch (Throwable ignored) {}
            }
            Tile tile = getQsTile();
            if (tile != null) {
                tile.setState(Tile.STATE_INACTIVE);
                tile.setSubtitle(Lang.t(this, "Đang dừng..."));
                tile.updateTile();
            }
            return;
        }

        if (!shizukuAlive() || !shizukuGranted()) {
            toast(Lang.t(this, shizukuAlive()
                    ? "Cần quyền Shizuku để bật chia sẻ"
                    : "Shizuku chưa chạy"));
            openApp();
            return;
        }

        Intent svc = new Intent(this, GatewayFgService.class)
                .setAction(GatewayFgService.ACTION_START);
        try {
            startForegroundService(svc);
            Tile tile = getQsTile();
            if (tile != null) {
                tile.setState(Tile.STATE_ACTIVE);
                tile.setSubtitle(Lang.t(this, "Đang bật..."));
                tile.updateTile();
            }
        } catch (Throwable t) {
            toast(Lang.t(this, "Không khởi động được dịch vụ: ") + t.getMessage());
            openApp();
        }
    }

    private void updateTile() {
        Tile tile = getQsTile();
        if (tile == null) return;
        boolean active = GatewayController.isActive()
                || "STARTING".equals(GatewayController.getState());
        tile.setIcon(Icon.createWithResource(this, R.drawable.ic_tile));
        tile.setLabel(Lang.t(this, "VPN Hotspot"));
        tile.setSubtitle(Lang.t(this, active ? "Đang chia sẻ" : "Chưa bật"));
        tile.setState(active ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
        tile.updateTile();
    }

    private void openApp() {
        Intent open = new Intent(this, MainActivity.class)
                .setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                PendingIntent pi = PendingIntent.getActivity(this, 0, open,
                        PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
                startActivityAndCollapse(pi);
            } else {
                startActivityAndCollapse(open);
            }
        } catch (Throwable ignored) {}
    }

    private boolean shizukuAlive() {
        try { return Shizuku.pingBinder(); } catch (Throwable t) { return false; }
    }

    private boolean shizukuGranted() {
        try {
            return shizukuAlive()
                    && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable t) {
            return false;
        }
    }

    private void toast(String msg) {
        try {
            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
        } catch (Throwable ignored) {}
    }
}
