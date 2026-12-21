package com.bkggds.vpnhostpot;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.net.LocalServerSocket;
import android.net.LocalSocket;
import android.os.Binder;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.system.Os;
import android.util.Log;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.FileDescriptor;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.net.InetAddress;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Runs as a Shizuku UserService in a shell (uid 2000) or root process.
 * It creates a test TUN through TestNetworkManager, tells tethering to prefer
 * test networks, restarts the hotspot, and hands the TUN fd to our native Go
 * userspace datapath. Connected devices then transparently use the phone's VPN
 * with no proxy settings on the client side.
 */
public class GatewayService extends IGateway.Stub {
    private static final String TAG = "VpgGateway";
    private static final String BIN_PATH = "/data/local/tmp/vpnhotspot_datapath";
    private static final int TUN_MTU = 1500;

    static {
        try {
            org.lsposed.hiddenapibypass.HiddenApiBypass.addHiddenApiExemptions("");
        } catch (Throwable t) {
            Log.w(TAG, "hiddenapi bypass: " + t);
        }
    }

    private Context context;
    private final Binder token = new Binder();
    private final Object ioLock = new Object();

    private boolean active = false;
    private boolean starting = false;
    private String state = "IDLE";
    private String detail = "Chưa chạy";
    private String iface = "";
    private boolean restartedHotspot = false;

    private Object testNetworkManager;
    private ParcelFileDescriptor tunPfd;
    private ConnectivityManager connectivityManager;
    private ConnectivityManager.NetworkCallback keepAliveCallback;
    private Network testNetwork;

    private java.lang.Process dpProcess;
    private LocalServerSocket dpServer;
    private LocalSocket dpClient;
    private InputStream dpIn;
    private OutputStream dpOut;
    private long statUp, statDown, statTcp, statUdp;

    // Manual proxy (separate --proxy-only datapath process, independent of the
    // hotspot gateway).
    private java.lang.Process proxyProcess;
    private LocalServerSocket proxyServerSock;
    private LocalSocket proxyClient;
    private InputStream proxyIn;
    private OutputStream proxyOut;
    private boolean proxyOn = false;
    private long proxyUp, proxyDown;
    private int proxyPort = 7897;
    private String proxyBindIp = "";
    private String proxyAddr = "";
    private String proxyError = "";

    public GatewayService() {
        init(buildShellContext());
    }

    public GatewayService(Context supplied) {
        // Shizuku may pass a Context; a shell-based system context is still required.
        init(buildShellContext());
    }

    private void init(Context ctx) {
        this.context = ctx;
    }

    private static Context buildShellContext() {
        Context sys = systemContext();
        try {
            Context rebased = sys.createPackageContext("com.android.shell", 0);
            forceOpPackageName(rebased);
            return rebased;
        } catch (Throwable t) {
            Log.w(TAG, "shell context fallback: " + t);
            return sys;
        }
    }

    private static Context systemContext() {
        try {
            Class<?> at = Class.forName("android.app.ActivityThread");
            Object thread = at.getMethod("systemMain").invoke(null);
            return (Context) at.getMethod("getSystemContext").invoke(thread);
        } catch (Throwable t) {
            throw new IllegalStateException("Cannot get system Context", t);
        }
    }

    private static void forceOpPackageName(Context context) throws Exception {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            Field f = context.getClass().getDeclaredField("mAttributionSource");
            f.setAccessible(true);
            Object current = f.get(context);
            if (current == null) throw new IllegalStateException("mAttributionSource is null");
            Method withPackage = current.getClass().getMethod("withPackageName", String.class);
            f.set(context, withPackage.invoke(current, "com.android.shell"));
        } else {
            Field f = context.getClass().getDeclaredField("mOpPackageName");
            f.setAccessible(true);
            f.set(context, "com.android.shell");
        }
    }

    @Override
    public synchronized String start(ParcelFileDescriptor binary) {
        if (active) return statusLocked();
        starting = true;
        state = "STARTING";
        detail = "Đang thiết lập TUN và chuyển hotspot...";
        try {
            if (binary == null) throw new IllegalStateException("Thiếu file datapath");
            installBinary(binary);
            cleanupLocked(false);

            setupTestTun();
            startDatapath();
            preferTestNetworks(true);
            restartHotspot();
            restartedHotspot = true;
            if (proxyOn) safeRestartProxyLocked();

            active = true;
            starting = false;
            state = "ACTIVE";
            detail = "Đang chia sẻ VPN qua hotspot — thiết bị kết nối không cần cấu hình proxy";
            Log.i(TAG, "gateway active, interface=" + iface);
            return statusLocked();
        } catch (Throwable t) {
            starting = false;
            Throwable cause = unwrap(t);
            Log.e(TAG, "start failed", cause);
            try { cleanupLocked(restartedHotspot); } catch (Throwable ignored) {}
            active = false;
            restartedHotspot = false;
            state = "ERROR";
            detail = human(cause);
            if (proxyOn) safeRestartProxyLocked();
            final String result = statusLocked();
            if (!active && !proxyOn) scheduleProcessExit();
            return result;
        }
    }

    @Override
    public synchronized String stop() {
        boolean wasHot = restartedHotspot;
        active = false;
        try {
            cleanupLocked(wasHot);
        } catch (Throwable t) {
            Log.w(TAG, "stop cleanup", t);
        }
        restartedHotspot = false;
        state = "IDLE";
        detail = "Đã dừng chia sẻ";
        if (proxyOn) {
            // Hotspot was restarted by cleanup; rebind the proxy to its new IP.
            safeRestartProxyLocked();
        } else {
            scheduleProcessExit();
        }
        return statusLocked();
    }

    @Override
    public synchronized String setProxy(ParcelFileDescriptor binary, boolean enabled, int port, String bindIp) {
        if (port > 0) proxyPort = port;
        proxyBindIp = bindIp == null ? "" : bindIp.trim();
        if (enabled) {
            if (proxyPort < 1 || proxyPort > 65535) {
                proxyError = "Cổng không hợp lệ (1-65535)";
                if (!active) scheduleProcessExit();
                return statusLocked();
            }
            proxyError = "";
            try {
                if (binary == null) throw new IOException("Thiếu file datapath");
                installBinary(binary);
                restartProxyLocked();
                proxyError = "";
            } catch (Throwable t) {
                Throwable c = unwrap(t);
                Log.e(TAG, "proxy start failed", c);
                String em = c == null ? null : c.getMessage();
                proxyError = (em == null || em.trim().isEmpty()) ? "Không bật được proxy" : em.trim();
                stopProxyLocked();
                proxyOn = false;
            }
            if (!proxyOn && !active) scheduleProcessExit();
        } else {
            stopProxyLocked();
            proxyOn = false;
            proxyError = "";
            if (!active) scheduleProcessExit();
        }
        return statusLocked();
    }

    /**
     * Shizuku-Next 14.0.46 does not always kill a daemon UserService after
     * unbindUserService(args, conn, true), so old gateway processes pile up.
     * After a stop() reply, let this shell process exit on its own.
     */
    private void scheduleProcessExit() {
        scheduleProcessExit(1200);
    }

    private void scheduleProcessExit(final long delayMs) {
        if (proxyOn || active || starting) return;
        Thread t = new Thread(new Runnable() {
            @Override public void run() {
                try { Thread.sleep(delayMs); } catch (Throwable ignored) {}
                if (proxyOn || active || starting) return;
                try { Log.i(TAG, "stopping idle UserService process"); } catch (Throwable ignored) {}
                System.exit(0);
            }
        }, "gateway-exit");
        t.setDaemon(false);
        t.start();
    }

    @Override
    public synchronized String status() {
        if (active) {
            checkDatapathAliveLocked();
            readStatsLocked();
        }
        checkProxyAliveLocked();
        if (proxyOn) readProxyStatsLocked();
        String result = statusLocked();
        if (!active && !proxyOn && !starting) scheduleProcessExit(3000);
        return result;
    }

    private void checkProxyAliveLocked() {
        if (!proxyOn || proxyProcess == null) return;
        try {
            int code = (Integer) java.lang.Process.class.getMethod("exitValue").invoke(proxyProcess);
            proxyOn = false;
            proxyError = "Tiến trình proxy đã dừng (mã " + code + ")";
            Log.e(TAG, "proxy exited, code=" + code);
        } catch (Throwable ignored) {
            Throwable c = unwrap(ignored);
            if (!(c instanceof IllegalThreadStateException)) {
                Log.w(TAG, "proxy exitValue check: " + c);
            }
        }
    }

    private void checkDatapathAliveLocked() {
        if (dpProcess == null) return;
        try {
            int code = (Integer) java.lang.Process.class.getMethod("exitValue").invoke(dpProcess);
            detail = "Tiến trình datapath đã dừng (mã " + code + ")";
            Log.e(TAG, "datapath exited, code=" + code);
            dpProcess = null;
        } catch (Throwable ignored) {
            // IllegalThreadStateException means still running.
            Throwable c = unwrap(ignored);
            if (!(c instanceof IllegalThreadStateException)) {
                Log.w(TAG, "exitValue check: " + c);
            }
        }
    }

    private String statusLocked() {
        try {
            JSONObject o = new JSONObject();
            o.put("state", state);
            o.put("active", active);
            o.put("detail", detail);
            o.put("interface", iface == null ? "" : iface);
            o.put("up", statUp + proxyUp);
            o.put("down", statDown + proxyDown);
            o.put("tcp", statTcp);
            o.put("udp", statUdp);
            o.put("proxyOn", proxyOn);
            o.put("proxyPort", proxyPort);
            o.put("proxyAddr", proxyAddr == null ? "" : proxyAddr);
            o.put("proxyAutoAddr", autoProxyAddress());
            o.put("proxyError", proxyError == null ? "" : proxyError);
            return o.toString();
        } catch (Throwable t) {
            return "{\"state\":\"" + state + "\",\"active\":" + active + "}";
        }
    }

    // ---------- binary install / datapath ----------

    private void installBinary(ParcelFileDescriptor pfd) throws Exception {
        // Write to a fresh file and rename over the old one: overwriting in place
        // fails with ETXTBSY while a previous proxy/datapath process still runs.
        final String tmpPath = BIN_PATH + ".new";
        File tmp = new File(tmpPath);
        try { if (tmp.exists()) tmp.delete(); } catch (Throwable ignored) {}
        InputStream in = new ParcelFileDescriptor.AutoCloseInputStream(pfd);
        FileOutputStream fos = new FileOutputStream(tmp);
        try {
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) != -1) fos.write(buf, 0, n);
            fos.flush();
            try { fos.getFD().sync(); } catch (Throwable ignored) {}
        } finally {
            try { fos.close(); } catch (Throwable ignored) {}
            try { in.close(); } catch (Throwable ignored) {}
        }
        if (tmp.length() < 100000) {
            try { tmp.delete(); } catch (Throwable ignored) {}
            throw new IOException("datapath quá nhỏ: " + tmp.length());
        }
        Os.chmod(tmpPath, 0700);
        Os.rename(tmpPath, BIN_PATH);
        Os.chmod(BIN_PATH, 0700);
    }

    private void startDatapath() throws Exception {
        stopDatapath();
        String sockName = "vpnhotspot_dp_" + android.os.Process.myPid() + "_" + (System.nanoTime() % 1000000L);
        dpServer = new LocalServerSocket(sockName);
        ProcessBuilder pb = new ProcessBuilder(BIN_PATH, "@" + sockName, String.valueOf(TUN_MTU));
        pb.redirectErrorStream(true);
        dpProcess = pb.start();
        final InputStream procOut = dpProcess.getInputStream();
        Thread drain = new Thread(() -> {
            try {
                byte[] b = new byte[2048];
                int n;
                while ((n = procOut.read(b)) != -1) {
                    Log.i(TAG, "dp: " + new String(b, 0, n).trim());
                }
            } catch (Throwable ignored) {}
        }, "dp-log");
        drain.setDaemon(true);
        drain.start();

        ExecutorService acceptExec = Executors.newSingleThreadExecutor(new ThreadFactory() {
            @Override public Thread newThread(Runnable r) {
                Thread t = new Thread(r, "dp-accept");
                t.setDaemon(true);
                return t;
            }
        });
        Future<LocalSocket> future = acceptExec.submit(() -> dpServer.accept());
        LocalSocket client;
        try {
            client = future.get(10, TimeUnit.SECONDS);
        } catch (Throwable t) {
            future.cancel(true);
            acceptExec.shutdownNow();
            stopDatapath();
            throw new IOException("datapath không kết nối tới helper: " + human(unwrap(t)));
        }
        acceptExec.shutdownNow();
        dpClient = client;
        dpClient.setSoTimeout(8000);
        dpIn = dpClient.getInputStream();
        dpOut = dpClient.getOutputStream();

        // Send the TUN fd over the abstract Unix socket (SCM_RIGHTS).
        dpClient.setFileDescriptorsForSend(new FileDescriptor[]{tunPfd.getFileDescriptor()});
        dpOut.write('X');
        dpOut.flush();

        String ready = readLine(dpIn);
        if (ready == null || !ready.startsWith("READY")) {
            stopDatapath();
            throw new IOException("datapath không phản hồi READY: " + ready);
        }
        Log.i(TAG, "datapath ready on " + sockName + ", proc=" + dpProcess);
    }

    private void stopDatapath() {
        synchronized (ioLock) {
            try { if (dpOut != null) dpOut.write("STOP\n".getBytes("UTF-8")); } catch (Throwable ignored) {}
            try { if (dpOut != null) dpOut.flush(); } catch (Throwable ignored) {}
            try { if (dpClient != null) dpClient.close(); } catch (Throwable ignored) {}
            try { if (dpServer != null) dpServer.close(); } catch (Throwable ignored) {}
            dpClient = null; dpServer = null; dpIn = null; dpOut = null;
            if (dpProcess != null) {
                try {
                    Log.i(TAG, "stopping datapath pid process " + dpProcess);
                } catch (Throwable ignored) {}
                destroyProcess(dpProcess);
                try {
                    if (!waitProcess(dpProcess, 1500)) destroyProcessForcibly(dpProcess);
                } catch (Throwable ignored) {
                    try { destroyProcessForcibly(dpProcess); } catch (Throwable ignored2) {}
                }
                dpProcess = null;
            }
        }
    }

    private void readStatsLocked() {
        if (dpClient == null || dpOut == null || dpIn == null) return;
        synchronized (ioLock) {
            try {
                dpClient.setSoTimeout(500);
                dpOut.write("STATS\n".getBytes("UTF-8"));
                dpOut.flush();
                String line = readLine(dpIn);
                if (line != null && line.startsWith("STATS ")) {
                    String[] p = line.split(" ");
                    if (p.length >= 5) {
                        statUp = Long.parseLong(p[1]);
                        statDown = Long.parseLong(p[2]);
                        statTcp = Long.parseLong(p[3]);
                        statUdp = Long.parseLong(p[4]);
                    }
                }
            } catch (java.net.SocketTimeoutException ignored) {
                // timeout while idle is normal
            } catch (Throwable t) {
                Log.w(TAG, "readStats: " + t);
            }
        }
    }

    private void readProxyStatsLocked() {
        if (proxyClient == null || proxyOut == null || proxyIn == null) return;
        synchronized (ioLock) {
            try {
                proxyClient.setSoTimeout(500);
                proxyOut.write("STATS\n".getBytes("UTF-8"));
                proxyOut.flush();
                String line = readLine(proxyIn);
                if (line != null && line.startsWith("STATS ")) {
                    String[] p = line.split(" ");
                    if (p.length >= 3) {
                        proxyUp = Long.parseLong(p[1]);
                        proxyDown = Long.parseLong(p[2]);
                    }
                }
            } catch (java.net.SocketTimeoutException ignored) {
                // timeout while idle is normal
            } catch (Throwable t) {
                Log.w(TAG, "readProxyStats: " + t);
            }
        }
    }

    private static String readLine(InputStream in) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        while (true) {
            int c = in.read();
            if (c == -1) return baos.size() == 0 ? null : baos.toString("UTF-8");
            if (c == '\n') return baos.toString("UTF-8");
            if (c != '\r') baos.write(c);
            if (baos.size() > 4096) throw new IOException("line too long");
        }
    }

    // ---------- manual proxy (independent --proxy-only process) ----------

    private void safeRestartProxyLocked() {
        try {
            restartProxyLocked();
        } catch (Throwable t) {
            Throwable c = unwrap(t);
            Log.e(TAG, "proxy rebind failed", c);
            stopProxyLocked();
            proxyOn = false;
            proxyError = human(c);
        }
    }

    private String autoProxyAddress() {
        String hotspot = hotspotAddress();
        if (hotspot != null) return hotspot;
        String lan = lanAddress();
        return lan != null ? lan : "0.0.0.0";
    }

    private void restartProxyLocked() throws IOException {
        stopProxyLocked();
        String hotspot = hotspotAddress();
        String autoAddr = autoProxyAddress();
        String manualIp = proxyBindIp == null ? "" : proxyBindIp.trim();
        String bind;
        boolean strict;
        if (!manualIp.isEmpty()) {
            bind = manualIp;
            strict = !"0.0.0.0".equals(bind);
        } else {
            bind = hotspot != null ? hotspot : "0.0.0.0";
            strict = false;
        }
        String sockName = "vpnhotspot_proxy_" + android.os.Process.myPid() + "_" + (System.nanoTime() % 1000000L);
        proxyServerSock = new LocalServerSocket(sockName);
        ProcessBuilder pb = new ProcessBuilder(BIN_PATH, "--proxy-only", "@" + sockName);
        pb.redirectErrorStream(true);
        proxyProcess = pb.start();
        final InputStream procOut = proxyProcess.getInputStream();
        Thread drain = new Thread(() -> {
            try {
                byte[] b = new byte[2048];
                int n;
                while ((n = procOut.read(b)) != -1) {
                    Log.i(TAG, "proxy: " + new String(b, 0, n).trim());
                }
            } catch (Throwable ignored) {}
        }, "proxy-log");
        drain.setDaemon(true);
        drain.start();

        ExecutorService acceptExec = Executors.newSingleThreadExecutor(new ThreadFactory() {
            @Override public Thread newThread(Runnable r) {
                Thread t = new Thread(r, "proxy-accept");
                t.setDaemon(true);
                return t;
            }
        });
        Future<LocalSocket> future = acceptExec.submit(() -> proxyServerSock.accept());
        LocalSocket client;
        try {
            client = future.get(10, TimeUnit.SECONDS);
        } catch (Throwable t) {
            future.cancel(true);
            acceptExec.shutdownNow();
            stopProxyLocked();
            throw new IOException("proxy không kết nối tới helper: " + human(unwrap(t)));
        }
        acceptExec.shutdownNow();
        proxyClient = client;
        proxyClient.setSoTimeout(6000);
        proxyIn = proxyClient.getInputStream();
        proxyOut = proxyClient.getOutputStream();

        String hello = readLine(proxyIn);
        if (hello == null || !hello.startsWith("READY")) {
            stopProxyLocked();
            throw new IOException("proxy không phản hồi READY: " + hello);
        }
        String reply = proxyCommand("PROXY ON " + bind + " " + proxyPort + (strict ? " strict" : ""));
        if (reply == null || !reply.startsWith("OK")) {
            stopProxyLocked();
            String msg = reply == null ? "không phản hồi" : reply.replaceFirst("^ERR\\s*", "");
            if (msg.contains("cannot assign requested address")) {
                msg = "IP " + bind + " không khả dụng trên điện thoại";
            }
            throw new IOException(msg);
        }
        String actualBind = bind;
        String[] parts = reply.trim().split("\\s+");
        if (parts.length >= 3) {
            actualBind = parts[1];
            try { proxyPort = Integer.parseInt(parts[2]); } catch (Throwable ignored) {}
        }
        String display;
        if (strict) {
            display = actualBind;
        } else if ("0.0.0.0".equals(actualBind)) {
            display = autoAddr;
        } else {
            display = actualBind;
        }
        proxyOn = true;
        proxyAddr = display;
        Log.i(TAG, "proxy ready on " + display + ":" + proxyPort + " (bind " + actualBind + ", manual=" + manualIp + ")");
    }

    private String proxyCommand(String cmd) throws IOException {
        synchronized (ioLock) {
            if (proxyOut == null || proxyIn == null) throw new IOException("proxy chưa chạy");
            proxyOut.write((cmd + "\n").getBytes("UTF-8"));
            proxyOut.flush();
            return readLine(proxyIn);
        }
    }

    private void stopProxyLocked() {
        synchronized (ioLock) {
            try { if (proxyOut != null) proxyOut.write("STOP\n".getBytes("UTF-8")); } catch (Throwable ignored) {}
            try { if (proxyOut != null) proxyOut.flush(); } catch (Throwable ignored) {}
            try { if (proxyClient != null) proxyClient.close(); } catch (Throwable ignored) {}
            try { if (proxyServerSock != null) proxyServerSock.close(); } catch (Throwable ignored) {}
            proxyClient = null; proxyServerSock = null; proxyIn = null; proxyOut = null;
            if (proxyProcess != null) {
                destroyProcess(proxyProcess);
                try {
                    if (!waitProcess(proxyProcess, 1200)) destroyProcessForcibly(proxyProcess);
                } catch (Throwable ignored) {
                    try { destroyProcessForcibly(proxyProcess); } catch (Throwable ignored2) {}
                }
                proxyProcess = null;
            }
        }
        proxyOn = false;
        proxyUp = 0;
        proxyDown = 0;
    }

    private String hotspotAddress() {
        String ip = ipv4Of(true);
        return ip != null ? ip : null;
    }

    private String lanAddress() {
        return ipv4Of(false);
    }

    private String ipv4Of(boolean hotspot) {
        try {
            java.util.Enumeration<java.net.NetworkInterface> ifs = java.net.NetworkInterface.getNetworkInterfaces();
            if (ifs == null) return null;
            while (ifs.hasMoreElements()) {
                java.net.NetworkInterface ni = ifs.nextElement();
                String name = ni.getName();
                boolean isHotspot = name.startsWith("ap") || name.startsWith("swlan")
                        || name.startsWith("softap") || name.startsWith("rndis");
                if (hotspot != isHotspot) continue;
                if (!hotspot && !name.startsWith("wlan")) continue;
                try {
                    if (!ni.isUp()) continue;
                    java.util.Enumeration<java.net.InetAddress> addrs = ni.getInetAddresses();
                    while (addrs.hasMoreElements()) {
                        java.net.InetAddress a = addrs.nextElement();
                        if (a instanceof java.net.Inet4Address && !a.isLoopbackAddress()) {
                            return a.getHostAddress();
                        }
                    }
                } catch (Throwable ignored) {}
            }
        } catch (Throwable t) {
            Log.w(TAG, "interfaces: " + t);
        }
        return null;
    }

    // ---------- TestNetworkManager / TUN ----------

    private void setupTestTun() throws Throwable {
        testNetworkManager = context.getSystemService("test_network");
        if (testNetworkManager == null) throw new IllegalStateException("test_network service không khả dụng");

        List<LinkAddress> addresses = new ArrayList<>();
        Constructor<LinkAddress> ctor = LinkAddress.class.getDeclaredConstructor(InetAddress.class, int.class);
        ctor.setAccessible(true);
        addresses.add(ctor.newInstance(InetAddress.getByName("192.0.2.2"), 24));
        addresses.add(ctor.newInstance(InetAddress.getByName("2001:db8::2"), 64));

        Class<?> managerClass = testNetworkManager.getClass();
        Object tun = null;
        Throwable last = null;
        try {
            Method m = managerClass.getMethod("createTunInterface", Collection.class);
            tun = m.invoke(testNetworkManager, addresses);
        } catch (Throwable t) { last = t; }
        if (tun == null) {
            try {
                Class<?> arrayType = Class.forName("[Landroid.net.LinkAddress;");
                Method m = managerClass.getMethod("createTunInterface", arrayType);
                Object array = java.lang.reflect.Array.newInstance(LinkAddress.class, addresses.size());
                for (int i = 0; i < addresses.size(); i++) java.lang.reflect.Array.set(array, i, addresses.get(i));
                tun = m.invoke(testNetworkManager, array);
            } catch (Throwable t) { if (last == null) last = t; }
        }
        if (tun == null) throw new IllegalStateException("createTunInterface thất bại: " + human(unwrap(last)));

        String name = (String) tun.getClass().getMethod("getInterfaceName").invoke(tun);
        if (name == null || name.isEmpty()) throw new IllegalStateException("TUN không có tên interface");
        iface = name;
        tunPfd = (ParcelFileDescriptor) tun.getClass().getMethod("getFileDescriptor").invoke(tun);
        if (tunPfd == null) throw new IllegalStateException("TUN không có file descriptor");

        LinkProperties lp = new LinkProperties();
        try {
            LinkProperties.class.getMethod("setInterfaceName", String.class).invoke(lp, name);
        } catch (Throwable ignored) {}
        try {
            Method addDns = LinkProperties.class.getMethod("addDnsServer", InetAddress.class);
            addDns.invoke(lp, InetAddress.getByName("8.8.8.8"));
            addDns.invoke(lp, InetAddress.getByName("2001:4860:4860::8888"));
        } catch (Throwable t) {
            Log.w(TAG, "addDnsServer: " + t);
        }

        boolean set = false;
        try {
            Method setup = managerClass.getMethod("setupTestNetwork", LinkProperties.class, boolean.class, IBinder.class);
            setup.invoke(testNetworkManager, lp, true, token);
            set = true;
        } catch (Throwable t) {
            Log.w(TAG, "setupTestNetwork(LinkProperties) failed: " + t);
        }
        if (!set) {
            Method setup = managerClass.getMethod("setupTestNetwork", String.class, IBinder.class);
            setup.invoke(testNetworkManager, name, token);
        }

        connectivityManager = (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
        if (connectivityManager == null) throw new IllegalStateException("ConnectivityManager không khả dụng");

        int transportTest = 7;
        try {
            transportTest = NetworkCapabilities.class.getField("TRANSPORT_TEST").getInt(null);
        } catch (Throwable ignored) {}

        NetworkRequest request = new NetworkRequest.Builder()
                .clearCapabilities()
                .addTransportType(transportTest)
                .build();
        keepAliveCallback = new ConnectivityManager.NetworkCallback() {};
        connectivityManager.requestNetwork(request, keepAliveCallback, new Handler(Looper.getMainLooper()));

        long deadline = System.currentTimeMillis() + 10000;
        Network found = null;
        while (System.currentTimeMillis() < deadline) {
            Network[] all = connectivityManager.getAllNetworks();
            if (all != null) {
                for (Network n : all) {
                    LinkProperties p = connectivityManager.getLinkProperties(n);
                    if (p != null && name.equals(p.getInterfaceName())) {
                        found = n;
                        break;
                    }
                }
            }
            if (found != null) break;
            Thread.sleep(200);
        }
        if (found == null) throw new IllegalStateException("Mạng test " + name + " không xuất hiện");
        testNetwork = found;
        Log.i(TAG, "test tun ready: " + name + " net=" + found);
    }

    private void teardownTestTun() {
        if (connectivityManager != null && keepAliveCallback != null) {
            try { connectivityManager.unregisterNetworkCallback(keepAliveCallback); } catch (Throwable ignored) {}
        }
        keepAliveCallback = null;
        if (testNetworkManager != null && testNetwork != null) {
            try {
                Class<?> mc = testNetworkManager.getClass();
                Method td = mc.getMethod("teardownTestNetwork", Network.class);
                td.invoke(testNetworkManager, testNetwork);
            } catch (Throwable t) {
                Log.w(TAG, "teardownTestNetwork: " + t);
            }
        }
        testNetwork = null;
        if (tunPfd != null) {
            try { tunPfd.close(); } catch (Throwable ignored) {}
        }
        tunPfd = null;
        iface = "";
    }

    // ---------- tethering ----------

    private Object tetheringManager() {
        return context.getSystemService("tethering");
    }

    private void preferTestNetworks(boolean prefer) throws Exception {
        Object tm = tetheringManager();
        if (tm == null) throw new IllegalStateException("tethering service không khả dụng");
        Class<?> tmClass = Class.forName("android.net.TetheringManager");
        Method m = tmClass.getMethod("setPreferTestNetworks", boolean.class);
        m.invoke(tm, prefer);
    }

    private void restartHotspot() throws Exception {
        stopHotspot();
        Thread.sleep(2500);
        String result = startHotspot();
        if (!"ok".equals(result)) throw new IOException("Không bật được hotspot: " + result);
        Thread.sleep(1500);
    }

    private void stopHotspot() {
        try {
            Object tm = tetheringManager();
            if (tm == null) return;
            Class<?> tmClass = Class.forName("android.net.TetheringManager");
            Method m = tmClass.getMethod("stopTethering", int.class);
            m.invoke(tm, 0);
        } catch (Throwable t) {
            Log.w(TAG, "stopTethering: " + t);
        }
    }

    private String startHotspot() {
        String viaTm = startViaTetheringManager();
        if ("ok".equals(viaTm)) return "ok";
        String viaWifi = startViaWifiManager();
        if ("ok".equals(viaWifi)) return "ok";
        return "tethering=" + viaTm + "; wifi=" + viaWifi;
    }

    private String startViaTetheringManager() {
        try {
            final Object tm = tetheringManager();
            if (tm == null) return "no tethering service";
            Class<?> tmClass = Class.forName("android.net.TetheringManager");

            Class<?> builderClass = Class.forName("android.net.TetheringManager$TetheringRequest$Builder");
            Object builder = builderClass.getConstructor(int.class).newInstance(0);
            try {
                builderClass.getDeclaredMethod("setExemptFromEntitlementCheck", boolean.class)
                        .invoke(builder, true);
            } catch (Throwable ignored) {}
            Object request = builderClass.getMethod("build").invoke(builder);

            Class<?> requestClass = Class.forName("android.net.TetheringManager$TetheringRequest");
            Class<?> callbackClass = Class.forName("android.net.TetheringManager$StartTetheringCallback");

            final CountDownLatch latch = new CountDownLatch(1);
            final String[] result = new String[]{"no callback"};
            InvocationHandler handler = new InvocationHandler() {
                @Override public Object invoke(Object proxy, Method method, Object[] args) {
                    String name = method.getName();
                    if ("onTetheringStarted".equals(name)) {
                        result[0] = "ok";
                        latch.countDown();
                    } else if ("onTetheringFailed".equals(name)) {
                        String code = (args != null && args.length > 0 && args[0] != null) ? String.valueOf(args[0]) : "?";
                        result[0] = "onTetheringFailed(" + code + ")";
                        latch.countDown();
                    }
                    return null;
                }
            };
            Object callback = Proxy.newProxyInstance(callbackClass.getClassLoader(),
                    new Class<?>[]{callbackClass}, handler);

            Method start = tmClass.getMethod("startTethering", requestClass, java.util.concurrent.Executor.class, callbackClass);
            start.invoke(tm, request, new java.util.concurrent.Executor() {
                @Override public void execute(Runnable r) {
                    new Thread(r, "tether-cb").start();
                }
            }, callback);

            if (!latch.await(15, TimeUnit.SECONDS)) return "timeout";
            return result[0];
        } catch (Throwable t) {
            return human(unwrap(t));
        }
    }

    private String startViaWifiManager() {
        try {
            Object wifi = context.getSystemService(Context.WIFI_SERVICE);
            if (wifi == null) return "no wifi service";
            Class<?> cfg = Class.forName("android.net.wifi.SoftApConfiguration");
            Method m = wifi.getClass().getMethod("startTetheredHotspot", cfg);
            Object accepted = m.invoke(wifi, new Object[]{null});
            return Boolean.TRUE.equals(accepted) ? "ok" : "startTetheredHotspot returned " + accepted;
        } catch (Throwable t) {
            return human(unwrap(t));
        }
    }

    // ---------- cleanup ----------

    private void cleanupLocked(boolean restoreHotspot) {
        stopDatapath();
        teardownTestTun();
        try {
            preferTestNetworks(false);
        } catch (Throwable t) {
            Log.w(TAG, "clear preferTestNetworks: " + t);
        }
        if (restoreHotspot) {
            // Restart tethering so upstream selection moves off the dead test TUN.
            try {
                stopHotspot();
                Thread.sleep(2000);
                String r = startHotspot();
                Log.i(TAG, "restore hotspot: " + r);
            } catch (Throwable t) {
                Log.w(TAG, "restore hotspot failed", t);
            }
        }
        statUp = statDown = statTcp = statUdp = 0;
    }

    // java.lang.Process gained destroy()/waitFor(timeout)/destroyForcibly() in
    // Android API 26+; javac --release 8 compiles against the JDK 8 stub, so
    // reach them reflectively.
    private static void destroyProcess(java.lang.Process p) {
        try { java.lang.Process.class.getMethod("destroy").invoke(p); } catch (Throwable ignored) {}
    }

    private static boolean waitProcess(java.lang.Process p, long ms) throws Exception {
        Object r = java.lang.Process.class.getMethod("waitFor", long.class, TimeUnit.class)
                .invoke(p, ms, TimeUnit.MILLISECONDS);
        return Boolean.TRUE.equals(r);
    }

    private static void destroyProcessForcibly(java.lang.Process p) {
        try { java.lang.Process.class.getMethod("destroyForcibly").invoke(p); } catch (Throwable ignored) {}
    }

    private static Throwable unwrap(Throwable t) {
        while (t instanceof InvocationTargetException && t.getCause() != null) t = t.getCause();
        return t;
    }

    private static String human(Throwable t) {
        if (t == null) return "unknown";
        String m = t.getMessage();
        return t.getClass().getSimpleName() + (m == null ? "" : ": " + m);
    }
}
