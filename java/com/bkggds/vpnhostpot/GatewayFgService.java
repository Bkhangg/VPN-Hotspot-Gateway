package com.bkggds.vpnhostpot;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

public class GatewayFgService extends Service {
    public static final String ACTION_START = "com.bkggds.vpnhostpot.START";
    public static final String ACTION_STOP = "com.bkggds.vpnhostpot.STOP";
    private static final String CHANNEL_ID = "gateway";
    private static final int NOTIFICATION_ID = 0x5650;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean stopping = false;

    private final Runnable refresher = new Runnable() {
        @Override public void run() {
            if (!GatewayController.isActive()) return;
            GatewayController.refresh();
            handler.postDelayed(this, 2000);
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel ch = new NotificationChannel(CHANNEL_ID, Lang.t(this, "VPN Hotspot"),
                    NotificationManager.IMPORTANCE_LOW);
            ch.setDescription(Lang.t(this, "Trạng thái chia sẻ VPN qua hotspot"));
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null) nm.createNotificationChannel(ch);
        }
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();
        if (ACTION_STOP.equals(action)) {
            stopping = false;
            startForegroundCompat(buildNotification(Lang.t(this, "Đang dừng..."), true));
            requestStop();
            return START_NOT_STICKY;
        }
        // default / ACTION_START
        stopping = false;
        startForegroundCompat(buildNotification(Lang.t(this, "Đang kết nối Shizuku..."), true));
        GatewayController.setListener(new GatewayController.Listener() {
            @Override public void onUpdate(final String state, final String detail, final boolean active) {
                handler.post(new Runnable() {
                    @Override public void run() {
                        if (stopping) return;
                        if ("ERROR".equals(state)) {
                            updateNotification(Lang.t(GatewayFgService.this, "Lỗi: ")
                                    + Lang.dynamic(GatewayFgService.this, detail), false);
                            handler.postDelayed(new Runnable() {
                                @Override public void run() {
                                    if (!GatewayController.isActive() && !stopping) {
                                        stopForegroundCompat();
                                        stopSelf();
                                    }
                                }
                            }, 3000);
                        } else if (active) {
                            updateNotification(Lang.t(GatewayFgService.this, "Đang chia sẻ VPN qua hotspot") + trafficSuffix(), true);
                        } else if ("STARTING".equals(state)) {
                            updateNotification(Lang.dynamic(GatewayFgService.this, detail), true);
                        } else {
                            updateNotification(Lang.t(GatewayFgService.this, "Đang dừng..."), true);
                        }
                    }
                });
            }
        });

        if (GatewayController.isActive()) {
            updateNotification(Lang.t(this, "Đang chia sẻ VPN qua hotspot"), true);
            handler.removeCallbacks(refresher);
            handler.postDelayed(refresher, 2000);
            return START_NOT_STICKY;
        }
        if ("STARTING".equals(GatewayController.getState())) {
            updateNotification(Lang.dynamic(this, GatewayController.getDetail()), true);
            return START_NOT_STICKY;
        }
        handler.removeCallbacks(refresher);
        GatewayController.start(this, new Runnable() {
            @Override public void run() {
                if (GatewayController.isActive()) {
                    updateNotification(Lang.t(GatewayFgService.this, "Đang chia sẻ VPN qua hotspot"), true);
                    handler.removeCallbacks(refresher);
                    handler.postDelayed(refresher, 2000);
                }
            }
        });
        return START_NOT_STICKY;
    }

    private void requestStop() {
        if (stopping) return;
        stopping = true;
        handler.removeCallbacks(refresher);
        GatewayController.setListener(null);
        updateNotification(Lang.t(this, "Đang dừng chia sẻ..."), true);
        GatewayController.stop(this, new Runnable() {
            @Override public void run() {
                stopForegroundCompat();
                stopSelf();
            }
        });
    }

    private String trafficSuffix() {
        // Counters are optional; keep the notification compact.
        return "";
    }

    private Notification buildNotification(String text, boolean ongoing) {
        Intent open = new Intent(this, MainActivity.class);
        open.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent pi = PendingIntent.getActivity(this, 0, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Intent stop = new Intent(this, GatewayFgService.class).setAction(ACTION_STOP);
        PendingIntent stopPi = PendingIntent.getService(this, 1, stop,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Notification.Builder b = new Notification.Builder(this, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle(Lang.t(this, "VPN Hotspot"))
                .setContentText(text)
                .setContentIntent(pi)
                .setOngoing(ongoing)
                .setOnlyAlertOnce(true)
                .addAction(new Notification.Action.Builder(
                        android.R.drawable.ic_menu_close_clear_cancel, Lang.t(this, "Dừng"), stopPi).build());
        return b.build();
    }

    private void updateNotification(String text, boolean ongoing) {
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm != null) nm.notify(NOTIFICATION_ID, buildNotification(text, ongoing));
    }

    private void startForegroundCompat(Notification n) {
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIFICATION_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        } else {
            startForeground(NOTIFICATION_ID, n);
        }
    }

    private void stopForegroundCompat() {
        if (Build.VERSION.SDK_INT >= 24) {
            stopForeground(STOP_FOREGROUND_REMOVE);
        } else {
            stopForeground(true);
        }
    }

    @Override
    public void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        GatewayController.setListener(null);
        super.onDestroy();
    }
}
