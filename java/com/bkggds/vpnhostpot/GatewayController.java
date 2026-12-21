package com.bkggds.vpnhostpot;

import android.content.ComponentName;
import android.content.Context;
import android.content.ServiceConnection;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.util.Log;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;

import rikka.shizuku.Shizuku;

/** App-process manager that binds the Shizuku UserService and tracks UI state. */
public final class GatewayController {
    private static final String TAG = "VpgController";
    private static final int SERVICE_VERSION = 1;

    public interface Listener {
        void onUpdate(String state, String detail, boolean active);
    }

    private static final Object LOCK = new Object();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static int queued = 0;

    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor(new ThreadFactory() {
        @Override public Thread newThread(Runnable r) {
            Thread t = new Thread(r, "gateway-controller");
            t.setDaemon(true);
            return t;
        }
    });

    private static volatile String state = "IDLE";
    private static volatile String detail = "Chưa chạy";
    private static volatile boolean active = false;
    private static volatile String lastTileKey = null;
    private static volatile Listener listener;

    private static volatile IGateway service;
    private static volatile ServiceConnection connection;
    private static volatile Shizuku.UserServiceArgs serviceArgs;
    private static volatile boolean binding = false;
    private static volatile CountDownLatch pendingBind;
    private static volatile Throwable bindError;
    private static volatile long statUp, statDown;
    private static volatile boolean proxyOn = false;
    private static volatile int proxyPort = 7897;
    private static volatile String proxyAddr = "";
    private static volatile String proxyAutoAddr = "";
    private static volatile String proxyError = "";
    private static volatile Context appCtx;

    private GatewayController() {}

    public static void setListener(Listener l) {
        listener = l;
    }

    public static String getState() { return state; }
    public static String getDetail() { return detail; }
    public static boolean isActive() { return active; }
    public static long getUp() { return statUp; }
    public static long getDown() { return statDown; }
    public static boolean isProxyOn() { return proxyOn; }
    public static int getProxyPort() { return proxyPort; }
    public static String getProxyAddr() { return proxyAddr; }
    public static String getProxyAutoAddr() { return proxyAutoAddr; }
    public static String getProxyError() { return proxyError; }

    private static boolean submit(final Runnable task, boolean onlyWhenIdle) {
        synchronized (LOCK) {
            if (onlyWhenIdle && queued > 0) return false;
            queued++;
        }
        WORKER.execute(new Runnable() {
            @Override public void run() {
                try {
                    task.run();
                } finally {
                    synchronized (LOCK) { queued--; }
                }
            }
        });
        return true;
    }

    public static void start(Context ctx, final Runnable done) {
        final Context app = ctx.getApplicationContext();
        appCtx = app;
        publish("STARTING", "Đang kết nối Shizuku...", false);
        submit(new Runnable() {
            @Override public void run() {
                try {
                    IGateway svc = ensureBound(app);
                    publish("STARTING", "Đang tạo TUN và chuyển hotspot...", false);
                    File binary = extractBinary(app);
                    ParcelFileDescriptor pfd = ParcelFileDescriptor.open(binary, ParcelFileDescriptor.MODE_READ_ONLY);
                    String result;
                    try {
                        result = svc.start(pfd);
                    } finally {
                        try { pfd.close(); } catch (Throwable ignored) {}
                    }
                    applyResult(result, "ERROR");
                } catch (Throwable t) {
                    Log.e(TAG, "start failed", t);
                    publish("ERROR", "Lỗi: " + human(t), false);
                } finally {
                    if (done != null) MAIN.post(done);
                }
            }
        }, false);
    }

    public static void stop(Context ctx, final Runnable done) {
        final Context app = ctx.getApplicationContext();
        appCtx = app;
        submit(new Runnable() {
            @Override public void run() {
                try {
                    IGateway svc = service;
                    if (svc == null) svc = ensureBound(app);
                    String result = svc.stop();
                    applyResult(result, "IDLE");
                    if (!proxyOn) releaseBinding(true);
                } catch (Throwable t) {
                    Log.e(TAG, "stop failed", t);
                    publish("ERROR", "Lỗi khi dừng: " + human(t), false);
                    try { releaseBinding(true); } catch (Throwable ignored) {}
                } finally {
                    if (done != null) MAIN.post(done);
                }
            }
        }, false);
    }

    public static void applyProxy(Context ctx, final boolean enabled, final int port, final String bindIp, final Runnable done) {
        final Context app = ctx.getApplicationContext();
        appCtx = app;
        submit(new Runnable() {
            @Override public void run() {
                try {
                    IGateway svc = ensureBound(app);
                    String result;
                    if (enabled) {
                        File binary = extractBinary(app);
                        ParcelFileDescriptor pfd = ParcelFileDescriptor.open(binary, ParcelFileDescriptor.MODE_READ_ONLY);
                        try {
                            result = svc.setProxy(pfd, true, port, bindIp);
                        } finally {
                            try { pfd.close(); } catch (Throwable ignored) {}
                        }
                    } else {
                        result = svc.setProxy(null, false, port, bindIp);
                    }
                    applyResult(result, state);
                    if (!proxyOn && !active) releaseBinding(true);
                } catch (Throwable t) {
                    Log.e(TAG, "setProxy failed", t);
                    proxyError = "Lỗi: " + human(t);
                    publish(state, detail, active);
                } finally {
                    if (done != null) MAIN.post(done);
                }
            }
        }, false);
    }

    /** Reconnect to a UserService that may still be running from a previous launch. */
    public static void sync(Context ctx, final Runnable done) {
        final Context app = ctx.getApplicationContext();
        appCtx = app;
        boolean submitted = submit(new Runnable() {
            @Override public void run() {
                try {
                    IGateway svc = ensureBound(app);
                    String result = svc.status();
                    applyResult(result, state);
                } catch (Throwable t) {
                    Log.w(TAG, "sync: " + t);
                } finally {
                    if (done != null) MAIN.post(done);
                }
            }
        }, true);
        if (!submitted && done != null) MAIN.post(done);
    }

    /** Called from a timer while sharing or the manual proxy is on to refresh counters. */
    public static void refresh() {
        if (!active && !proxyOn) return;
        submit(new Runnable() {
            @Override public void run() {
                try {
                    IGateway svc = service;
                    if (svc != null) {
                        String result = svc.status();
                        applyResult(result, state);
                    }
                } catch (Throwable t) {
                    Log.w(TAG, "refresh: " + t);
                }
            }
        }, true);
    }

    private static void applyResult(String json, String fallbackState) {
        if (json == null) {
            publish(fallbackState, "Không có phản hồi từ Shizuku", false);
            return;
        }
        try {
            JSONObject o = new JSONObject(json);
            String s = o.optString("state", fallbackState);
            String d = o.optString("detail", "");
            boolean a = o.optBoolean("active", "ACTIVE".equals(s));
            statUp = o.optLong("up", 0);
            statDown = o.optLong("down", 0);
            proxyOn = o.optBoolean("proxyOn", proxyOn);
            proxyPort = o.optInt("proxyPort", proxyPort);
            proxyAddr = o.optString("proxyAddr", "");
            proxyAutoAddr = o.optString("proxyAutoAddr", "");
            proxyError = o.optString("proxyError", "");
            publish(s, d, a);
        } catch (Throwable t) {
            publish(fallbackState, "Phản hồi không hợp lệ: " + json, false);
        }
    }

    private static void publish(String s, String d, boolean a) {
        state = s;
        detail = d;
        active = a;
        final Context c = appCtx;
        if (c != null) {
            try {
                c.getSharedPreferences("vpnhotspot", Context.MODE_PRIVATE).edit()
                        .putBoolean("gateway_was_active", a).apply();
            } catch (Throwable ignored) {}
        }
        final String tileKey = s + ":" + a;
        if (c != null && !tileKey.equals(lastTileKey)) {
            lastTileKey = tileKey;
            try {
                android.service.quicksettings.TileService.requestListeningState(c,
                        new ComponentName(c, QsTileService.class));
            } catch (Throwable ignored) {}
        }
        final Listener l = listener;
        if (l != null) {
            MAIN.post(new Runnable() {
                @Override public void run() {
                    Listener current = listener;
                    if (current != null) current.onUpdate(state, detail, active);
                }
            });
        }
    }

    private static File extractBinary(Context app) throws IOException {
        File out = new File(app.getCacheDir(), "datapath");
        InputStream in = app.getAssets().open("datapath");
        FileOutputStream fos = new FileOutputStream(out);
        try {
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) != -1) fos.write(buf, 0, n);
            fos.flush();
        } finally {
            try { in.close(); } catch (Throwable ignored) {}
            try { fos.close(); } catch (Throwable ignored) {}
        }
        return out;
    }

    private static void resetBindingState() {
        service = null;
        binding = false;
        connection = null;
        serviceArgs = null;
        pendingBind = null;
        bindError = null;
    }

    private static IGateway ensureBound(Context app) throws Exception {
        IGateway existing = service;
        if (existing != null && existing.asBinder() != null && existing.asBinder().pingBinder()) return existing;
        resetBindingState();
        final CountDownLatch latch = new CountDownLatch(1);
        pendingBind = latch;
        MAIN.post(new Runnable() {
            @Override public void run() {
                try {
                    bindOnMain(app, latch);
                } catch (Throwable t) {
                    bindError = t;
                    latch.countDown();
                }
            }
        });
        if (!latch.await(35, TimeUnit.SECONDS)) {
            throw new IOException("Hết thời gian chờ Shizuku UserService");
        }
        Throwable err = bindError;
        bindError = null;
        if (err != null) throw new IOException("Không bind được Shizuku UserService: " + human(err), err);
        IGateway svc = service;
        if (svc == null) throw new IOException("Shizuku trả về binder rỗng");
        return svc;
    }

    private static void bindOnMain(Context app, final CountDownLatch latch) {
        int version = 1;
        try {
            version = (int) app.getPackageManager().getPackageInfo(app.getPackageName(), 0).versionCode;
        } catch (Throwable t) {
            Log.w(TAG, "versionCode: " + t);
        }
        serviceArgs = new Shizuku.UserServiceArgs(
                new ComponentName(app.getPackageName(), GatewayService.class.getName()))
                .daemon(true)
                .tag("vpnhotspot-gateway")
                .processNameSuffix("gateway")
                .debuggable(false)
                .version(version);
        connection = new ServiceConnection() {
            @Override public void onServiceConnected(ComponentName name, IBinder binder) {
                IGateway s = binder == null ? null : IGateway.Stub.asInterface(binder);
                service = s;
                binding = s != null;
                if (s == null) bindError = new IOException("Binder UserService không hợp lệ");
                CountDownLatch l = pendingBind;
                if (l != null) l.countDown();
            }
            @Override public void onServiceDisconnected(ComponentName name) {
                service = null;
                binding = false;
            }
        };
        binding = true;
        Shizuku.bindUserService(serviceArgs, connection);
    }

    private static void releaseBinding(boolean terminate) {
        final CountDownLatch latch = new CountDownLatch(1);
        final Shizuku.UserServiceArgs args = serviceArgs;
        final ServiceConnection conn = connection;
        service = null;
        binding = false;
        serviceArgs = null;
        connection = null;
        pendingBind = null;
        MAIN.post(new Runnable() {
            @Override public void run() {
                try {
                    if (args != null && conn != null) {
                        Shizuku.unbindUserService(args, conn, terminate);
                    }
                } catch (Throwable t) {
                    Log.w(TAG, "unbind: " + t);
                } finally {
                    latch.countDown();
                }
            }
        });
        try { latch.await(5, TimeUnit.SECONDS); } catch (InterruptedException ignored) {}
    }

    private static String human(Throwable t) {
        if (t == null) return "unknown";
        Throwable c = t;
        while (c.getCause() != null && c.getCause() != c) c = c.getCause();
        String m = c.getMessage();
        return c.getClass().getSimpleName() + (m == null ? "" : ": " + m);
    }
}
