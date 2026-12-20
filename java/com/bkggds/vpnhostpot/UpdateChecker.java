package com.bkggds.vpnhostpot;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;

/** Checks the latest GitHub release for this app. */
final class UpdateChecker {
    private static final String TAG = "VpgUpdate";
    static final String REPO_OWNER = "Bkhangg";
    static final String REPO_NAME = "VPN-Hotspot-Gateway";
    static final String API_URL = "https://api.github.com/repos/" + REPO_OWNER + "/" + REPO_NAME + "/releases/latest";
    static final String RELEASES_URL = "https://github.com/" + REPO_OWNER + "/" + REPO_NAME + "/releases/latest";

    interface Callback {
        void onResult(Release release, String error);
    }

    static final class Release {
        String tag = "";
        String version = "";
        String name = "";
        String body = "";
        String htmlUrl = "";
        String apkUrl = "";
    }

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ExecutorService POOL = Executors.newSingleThreadExecutor(new ThreadFactory() {
        @Override public Thread newThread(Runnable r) {
            Thread t = new Thread(r, "update-check");
            t.setDaemon(true);
            return t;
        }
    });

    private UpdateChecker() {}

    static String currentVersion(Context ctx) {
        try {
            String v = ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0).versionName;
            return v == null ? "0" : v;
        } catch (Throwable t) {
            return "0";
        }
    }

    static void check(final Context ctx, final Callback cb) {
        final Context app = ctx.getApplicationContext();
        POOL.execute(new Runnable() {
            @Override public void run() {
                Release release = null;
                String error = null;
                HttpURLConnection conn = null;
                try {
                    URL url = new URL(API_URL);
                    conn = (HttpURLConnection) url.openConnection();
                    conn.setConnectTimeout(9000);
                    conn.setReadTimeout(9000);
                    conn.setRequestMethod("GET");
                    conn.setRequestProperty("Accept", "application/vnd.github+json");
                    conn.setRequestProperty("User-Agent", "VPN-Hotspot-App");
                    conn.setInstanceFollowRedirects(true);
                    int code = conn.getResponseCode();
                    InputStream in = code >= 200 && code < 300 ? conn.getInputStream() : conn.getErrorStream();
                    String body = readAll(in);
                    if (code != 200) {
                        String msg = "HTTP " + code;
                        try {
                            JSONObject err = new JSONObject(body);
                            String m = err.optString("message", "");
                            if (!m.isEmpty()) msg = m;
                        } catch (Throwable ignored) {}
                        error = msg;
                        Log.w(TAG, "GitHub API HTTP " + code + ": " + body);
                    } else {
                        JSONObject o = new JSONObject(body);
                        Release r = new Release();
                        r.tag = o.optString("tag_name", "");
                        r.version = normalizeVersion(r.tag);
                        if (r.version.isEmpty()) r.version = normalizeVersion(o.optString("name", ""));
                        r.name = o.optString("name", "");
                        r.body = o.optString("body", "");
                        r.htmlUrl = o.optString("html_url", "");
                        JSONArray assets = o.optJSONArray("assets");
                        if (assets != null) {
                            for (int i = 0; i < assets.length(); i++) {
                                JSONObject a = assets.optJSONObject(i);
                                if (a == null) continue;
                                String an = a.optString("name", "");
                                String au = a.optString("browser_download_url", "");
                                if (an.toLowerCase().endsWith(".apk") && !au.isEmpty()) {
                                    r.apkUrl = au;
                                    break;
                                }
                            }
                        }
                        if (r.htmlUrl.isEmpty()) r.htmlUrl = RELEASES_URL;
                        Log.i(TAG, "latest release tag=" + r.tag + " version=" + r.version
                                + " apk=" + r.apkUrl);
                        release = r;
                    }
                } catch (Throwable t) {
                    error = t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage();
                    Log.w(TAG, "update check failed", t);
                } finally {
                    if (conn != null) {
                        try { conn.disconnect(); } catch (Throwable ignored) {}
                    }
                }
                final Release fr = release;
                final String fe = error;
                MAIN.post(new Runnable() {
                    @Override public void run() {
                        cb.onResult(fr, fe);
                    }
                });
            }
        });
    }

    private static String readAll(InputStream in) throws Exception {
        if (in == null) return "";
        StringBuilder sb = new StringBuilder();
        BufferedReader br = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
        try {
            String line;
            while ((line = br.readLine()) != null) sb.append(line).append('\n');
        } finally {
            try { br.close(); } catch (Throwable ignored) {}
        }
        return sb.toString();
    }

    static String normalizeVersion(String v) {
        if (v == null) return "";
        String s = v.trim();
        if (s.startsWith("v") || s.startsWith("V")) s = s.substring(1);
        int cut = s.length();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (!(Character.isDigit(c) || c == '.')) {
                cut = i;
                break;
            }
        }
        s = s.substring(0, cut);
        while (s.endsWith(".")) s = s.substring(0, s.length() - 1);
        return s;
    }

    static boolean isNewer(String latest, String current) {
        String a = normalizeVersion(latest);
        String b = normalizeVersion(current);
        if (a.isEmpty()) return false;
        if (b.isEmpty()) return true;
        String[] pa = a.split("\\.");
        String[] pb = b.split("\\.");
        int n = Math.max(pa.length, pb.length);
        for (int i = 0; i < n; i++) {
            int x = parseInt(pa, i);
            int y = parseInt(pb, i);
            if (x != y) return x > y;
        }
        return false;
    }

    private static int parseInt(String[] parts, int i) {
        if (i >= parts.length) return 0;
        try {
            return Integer.parseInt(parts[i]);
        } catch (Throwable t) {
            return 0;
        }
    }
}
