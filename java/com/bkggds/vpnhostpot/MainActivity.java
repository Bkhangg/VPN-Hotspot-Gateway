package com.bkggds.vpnhostpot;

import android.Manifest;
import android.app.Activity;
import android.app.Dialog;
import android.app.PendingIntent;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.util.Log;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.Settings;
import android.text.InputType;
import android.text.method.DigitsKeyListener;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import android.window.OnBackInvokedCallback;
import android.window.OnBackInvokedDispatcher;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.URL;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;

import rikka.shizuku.Shizuku;

public class MainActivity extends Activity {
    private static final int REQ_SHIZUKU = 1001;
    private static final int REQ_NOTIF = 1002;
    private static final String SHIZUKU_PKG = "moe.shizuku.privileged.api";
    private static final String SHIZUKU_NEXT_PKG = "moe.shizuku.privileged.api.next";
    private static final String PREFS = "vpnhotspot";
    private static final String FOOTER = "Build with ❤️ by BKggDs";
    private static final String[] SCREEN_TITLES = {"Trang chủ", "Proxy thủ công", "Hướng dẫn", "Giới thiệu"};

    private final Handler handler = new Handler(Looper.getMainLooper());
    private SharedPreferences prefs;

    // Root / navigation
    private int drawerWidth;
    private View drawerScrim;
    private LinearLayout drawerPanel;
    private boolean drawerOpen = false;
    private final List<View> screens = new ArrayList<>();
    private final LinearLayout[] menuRows = new LinearLayout[4];
    private final TextView[] menuLabels = new TextView[4];
    private final ImageView[] menuIcons = new ImageView[4];
    private int currentScreen = 0;
    private ImageView navIcon;
    private TextView topTitle, statusText;
    private View statusDot;
    private Object backCallback;

    // Home
    private TextView heroTitle, heroDetail, btnToggle, tvUp, tvDown;
    private View shizukuDot;
    private TextView tvShizukuTitle, tvShizukuSub, btnShizuku;
    private IosSwitch switchAuto;
    private View batteryDot;
    private TextView tvBatteryTitle, tvBatterySub, btnBattery;

    // Proxy
    private IosSwitch proxySwitch;
    private EditText editIp, editPort;
    private LinearLayout proxyAddressCard;
    private TextView btnApply, tvProxyAddress, tvProxyHint, tvProxyState, tvAutoIpHint;
    private boolean proxyApplying = false;

    // Updates & battery prompt
    private TextView tvUpdateTitle, tvUpdateSub, btnUpdate;
    private UpdateChecker.Release availableUpdate;
    private UpdateChecker.Release pendingInstallUpdate;
    private boolean downloadingUpdate = false;
    private boolean updateChecking = false;
    private Dialog downloadDialog;
    private TextView tvDownloadMsg;
    private ProgressBar downloadProgress;
    private boolean updateDialogShown = false;
    private boolean batteryPromptedThisRun = false;
    private boolean batteryDialogShowing = false;
    private boolean pendingUpdateDialog = false;

    // State
    private boolean resumed = false;
    private boolean receiverRegistered = false;
    private boolean restoreDone = false;
    private boolean restoreInFlight = false;
    private boolean pendingStartAfterNotif = false;

    private final Shizuku.OnBinderReceivedListener binderReceived = new Shizuku.OnBinderReceivedListener() {
        @Override public void onBinderReceived() {
            refreshShizukuUi();
            if (resumed) maybeAutoRequestPermission();
        }
    };
    private final Shizuku.OnBinderDeadListener binderDead = new Shizuku.OnBinderDeadListener() {
        @Override public void onBinderDead() {
            refreshShizukuUi();
        }
    };
    private final Shizuku.OnRequestPermissionResultListener permissionResult =
            new Shizuku.OnRequestPermissionResultListener() {
        @Override public void onRequestPermissionResult(int requestCode, int grantResult) {
            if (requestCode != REQ_SHIZUKU) return;
            refreshShizukuUi();
            if (grantResult == PackageManager.PERMISSION_GRANTED) {
                toast("Đã cấp quyền Shizuku — các lần sau không cần cấp lại");
                restoreDone = false;
                maybeRestoreOnResume();
            } else {
                toast("Quyền Shizuku bị từ chối");
            }
        }
    };

    private long lastStatsRefresh = 0;

    private final Runnable poller = new Runnable() {
        @Override public void run() {
            if (GatewayController.isActive() || GatewayController.isProxyOn()) {
                long now = android.os.SystemClock.uptimeMillis();
                if (now - lastStatsRefresh >= 1000) {
                    lastStatsRefresh = now;
                    GatewayController.refresh();
                }
            }
            updateUi();
            maybeRestoreOnResume();
            handler.postDelayed(this, 500);
        }
    };

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        Window w = getWindow();
        w.setStatusBarColor(Ui.BG);
        w.setNavigationBarColor(Ui.BG);
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        setContentView(buildRoot());
        try {
            if (Build.VERSION.SDK_INT >= 30) {
                WindowInsetsController c = w.getInsetsController();
                if (c != null) {
                    c.setSystemBarsAppearance(0,
                            WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                                    | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS);
                }
            }
        } catch (Throwable ignored) {}
        registerBackCallback();
        registerShizukuListeners();
        refreshShizukuUi();
        refreshBatteryUi();
        updateUi();
        handler.postDelayed(new Runnable() {
            @Override public void run() { checkForUpdates(false); }
        }, 1200);
    }

    // ------------------------------------------------------------------ layout

    private static final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT;
    private static final int WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;

    private View buildRoot() {
        FrameLayout rootLayer = new FrameLayout(this);
        rootLayer.setBackgroundColor(Ui.BG);

        LinearLayout main = new LinearLayout(this);
        main.setOrientation(LinearLayout.VERTICAL);
        main.setBackgroundColor(Ui.BG);
        rootLayer.addView(main, new FrameLayout.LayoutParams(MATCH, MATCH));

        main.addView(buildTopBar());

        FrameLayout contentHost = new FrameLayout(this);
        main.addView(contentHost, new LinearLayout.LayoutParams(MATCH, 0, 1f));

        screens.add(buildHomeScreen());
        screens.add(buildProxyScreen());
        screens.add(buildGuideScreen());
        screens.add(buildAboutScreen());
        for (int i = 0; i < screens.size(); i++) {
            View s = screens.get(i);
            s.setVisibility(i == 0 ? View.VISIBLE : View.GONE);
            contentHost.addView(s, new FrameLayout.LayoutParams(MATCH, MATCH));
        }

        TextView footer = Ui.tv(this, FOOTER, 11.5f, Ui.MUTED2, false);
        footer.setGravity(Gravity.CENTER);
        footer.setPadding(0, dp(10), 0, dp(12));
        main.addView(footer, new LinearLayout.LayoutParams(MATCH, WRAP));

        buildDrawer(rootLayer);
        if (Build.VERSION.SDK_INT >= 30) {
            rootLayer.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
                @Override public WindowInsets onApplyWindowInsets(View v, WindowInsets insets) {
                    android.graphics.Insets bars = insets.getInsets(
                            WindowInsets.Type.systemBars() | WindowInsets.Type.ime());
                    main.setPadding(0, bars.top, 0, bars.bottom);
                    drawerPanel.setPadding(dp(14), dp(24) + bars.top, dp(14), dp(14) + bars.bottom);
                    return insets;
                }
            });
        }
        selectScreen(0);
        return rootLayer;
    }

    private View buildTopBar() {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(8), dp(8), dp(16), dp(6));

        navIcon = new ImageView(this);
        navIcon.setImageResource(R.drawable.ic_menu);
        navIcon.setContentDescription(t("Mở menu"));
        navIcon.setImageTintList(ColorStateList.valueOf(Ui.TEXT));
        navIcon.setPadding(dp(10), dp(10), dp(10), dp(10));
        navIcon.setBackground(Ui.rippleCircle(this, null, Ui.RIPPLE));
        navIcon.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (currentScreen != 0) selectScreen(0);
                else openDrawer();
            }
        });
        bar.addView(navIcon, new LinearLayout.LayoutParams(dp(44), dp(44)));

        topTitle = Ui.tv(this, "Trang chủ", 20, Ui.TEXT, true);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, WRAP, 1f);
        tlp.leftMargin = dp(6);
        bar.addView(topTitle, tlp);

        LinearLayout status = new LinearLayout(this);
        status.setOrientation(LinearLayout.HORIZONTAL);
        status.setGravity(Gravity.CENTER_VERTICAL);
        statusDot = new View(this);
        statusDot.setBackground(Ui.circle(Ui.MUTED2, this));
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(dp(8), dp(8));
        dlp.rightMargin = dp(6);
        status.addView(statusDot, dlp);
        statusText = Ui.tv(this, "Chưa bật", 12.5f, Ui.MUTED, false);
        status.addView(statusText);
        bar.addView(status, new LinearLayout.LayoutParams(WRAP, WRAP));
        return bar;
    }

    private LinearLayout cardView() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(Ui.rounded(Ui.SURFACE, 16, this));
        return c;
    }

    private TextView sectionLabel(String text, int topDp) {
        TextView t = Ui.tv(this, text, 12.5f, Ui.MUTED, false);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(MATCH, WRAP);
        lp.topMargin = dp(topDp);
        lp.bottomMargin = dp(8);
        lp.leftMargin = dp(4);
        t.setLayoutParams(lp);
        return t;
    }

    private void addDivider(LinearLayout parent, int leftDp) {
        View v = new View(this);
        v.setBackgroundColor(Ui.BORDER);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(MATCH, dp(1));
        lp.leftMargin = dp(leftDp);
        parent.addView(v, lp);
    }

    private ScrollView newScreen(LinearLayout[] outCol) {
        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(true);
        sv.setClipToPadding(false);
        sv.setVerticalScrollBarEnabled(false);
        sv.setOverScrollMode(View.OVER_SCROLL_NEVER);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(20), dp(8), dp(20), dp(24));
        sv.addView(col, new FrameLayout.LayoutParams(MATCH, WRAP));
        outCol[0] = col;
        return sv;
    }

    private LinearLayout.LayoutParams topParams(int topDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(MATCH, WRAP);
        lp.topMargin = dp(topDp);
        return lp;
    }

    private EditText field(String text, String hint, String digits, boolean numeric) {
        EditText e = new EditText(this);
        e.setSingleLine(true);
        if (numeric) {
            e.setInputType(InputType.TYPE_CLASS_NUMBER);
            e.setKeyListener(DigitsKeyListener.getInstance(digits));
        } else {
            e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
            e.setKeyListener(DigitsKeyListener.getInstance(digits));
        }
        e.setTypeface(Typeface.MONOSPACE);
        e.setTextSize(15);
        e.setTextColor(Ui.TEXT);
        e.setHintTextColor(Ui.MUTED2);
        e.setHint(t(hint));
        e.setText(text);
        if (e.getText().length() > 0) e.setSelection(e.getText().length());
        e.setGravity(Gravity.CENTER_VERTICAL);
        e.setPadding(dp(12), 0, dp(12), 0);
        e.setBackground(Ui.rounded(Ui.SURFACE2, 12, this));
        e.setSelectAllOnFocus(false);
        return e;
    }

    // ------------------------------------------------------------------ home

    private View buildHomeScreen() {
        LinearLayout[] holder = new LinearLayout[1];
        ScrollView sv = newScreen(holder);
        LinearLayout col = holder[0];

        col.addView(Ui.tv(this, "Chia sẻ VPN", 13, Ui.MUTED, false));

        heroTitle = Ui.tv(this, "Chưa bật chia sẻ", 30, Ui.TEXT, true);
        col.addView(heroTitle, topParams(6));

        heroDetail = Ui.tv(this, "", 14, Ui.MUTED, false);
        LinearLayout.LayoutParams hdlp = topParams(10);
        hdlp.rightMargin = dp(8);
        col.addView(heroDetail, hdlp);

        btnToggle = Ui.tv(this, "Bật chia sẻ VPN", 15, Ui.BG, true);
        btnToggle.setGravity(Gravity.CENTER);
        btnToggle.setClickable(true);
        btnToggle.setFocusable(true);
        btnToggle.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { onToggleGateway(); }
        });
        col.addView(btnToggle, topParams(22));
        btnToggle.getLayoutParams().height = dp(52);

        // Traffic statistics
        LinearLayout stats = new LinearLayout(this);
        stats.setOrientation(LinearLayout.HORIZONTAL);
        stats.setBackground(Ui.rounded(Ui.SURFACE, 16, this));

        LinearLayout upCol = new LinearLayout(this);
        upCol.setOrientation(LinearLayout.VERTICAL);
        upCol.setPadding(dp(18), dp(15), dp(12), dp(15));
        upCol.addView(Ui.tv(this, "Gửi lên", 12.5f, Ui.MUTED, false));
        tvUp = Ui.tv(this, "0 B", 20, Ui.TEXT, true);
        upCol.addView(tvUp, topParams(4));
        stats.addView(upCol, new LinearLayout.LayoutParams(0, WRAP, 1f));

        View vLine = new View(this);
        vLine.setBackgroundColor(Ui.BORDER);
        LinearLayout.LayoutParams vllp = new LinearLayout.LayoutParams(dp(1), dp(42));
        vllp.topMargin = dp(17);
        stats.addView(vLine, vllp);

        LinearLayout downCol = new LinearLayout(this);
        downCol.setOrientation(LinearLayout.VERTICAL);
        downCol.setPadding(dp(18), dp(15), dp(12), dp(15));
        downCol.addView(Ui.tv(this, "Nhận về", 12.5f, Ui.MUTED, false));
        tvDown = Ui.tv(this, "0 B", 20, Ui.TEXT, true);
        downCol.addView(tvDown, topParams(4));
        stats.addView(downCol, new LinearLayout.LayoutParams(0, WRAP, 1f));
        col.addView(stats, topParams(22));

        col.addView(sectionLabel("Kết nối", 26));

        LinearLayout group = cardView();

        // Shizuku row
        LinearLayout shRow = new LinearLayout(this);
        shRow.setOrientation(LinearLayout.HORIZONTAL);
        shRow.setGravity(Gravity.CENTER_VERTICAL);
        shRow.setPadding(dp(16), dp(14), dp(16), dp(14));
        shRow.setClickable(true);
        shRow.setFocusable(true);
        shRow.setBackground(Ui.ripple(this, Ui.rounded(Ui.SURFACE, 16, this), Ui.RIPPLE, 16));
        shRow.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { onShizukuButton(); }
        });

        shizukuDot = new View(this);
        shizukuDot.setBackground(Ui.circle(Ui.MUTED2, this));
        LinearLayout.LayoutParams dotlp = new LinearLayout.LayoutParams(dp(9), dp(9));
        dotlp.rightMargin = dp(13);
        shRow.addView(shizukuDot, dotlp);

        LinearLayout shText = new LinearLayout(this);
        shText.setOrientation(LinearLayout.VERTICAL);
        tvShizukuTitle = Ui.tv(this, "Shizuku", 15, Ui.TEXT, true);
        shText.addView(tvShizukuTitle);
        tvShizukuSub = Ui.tv(this, "", 13, Ui.MUTED, false);
        shText.addView(tvShizukuSub, topParams(2));
        shRow.addView(shText, new LinearLayout.LayoutParams(0, WRAP, 1f));

        btnShizuku = Ui.tv(this, "Mở", 13, Ui.ACCENT, true);
        btnShizuku.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams bslp = new LinearLayout.LayoutParams(WRAP, WRAP);
        bslp.leftMargin = dp(10);
        shRow.addView(btnShizuku, bslp);
        group.addView(shRow);

        addDivider(group, 38);

        // Battery optimisation row
        LinearLayout batRow = new LinearLayout(this);
        batRow.setOrientation(LinearLayout.HORIZONTAL);
        batRow.setGravity(Gravity.CENTER_VERTICAL);
        batRow.setPadding(dp(16), dp(14), dp(16), dp(14));
        batRow.setClickable(true);
        batRow.setFocusable(true);
        batRow.setBackground(Ui.ripple(this, Ui.rounded(Ui.SURFACE, 16, this), Ui.RIPPLE, 16));
        batRow.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { onBatteryRowClick(); }
        });

        batteryDot = new View(this);
        batteryDot.setBackground(Ui.circle(Ui.MUTED2, this));
        LinearLayout.LayoutParams bdotlp = new LinearLayout.LayoutParams(dp(9), dp(9));
        bdotlp.rightMargin = dp(13);
        batRow.addView(batteryDot, bdotlp);

        LinearLayout batText = new LinearLayout(this);
        batText.setOrientation(LinearLayout.VERTICAL);
        tvBatteryTitle = Ui.tv(this, "Không giới hạn pin", 15, Ui.TEXT, true);
        batText.addView(tvBatteryTitle);
        tvBatterySub = Ui.tv(this, "", 13, Ui.MUTED, false);
        batText.addView(tvBatterySub, topParams(2));
        batRow.addView(batText, new LinearLayout.LayoutParams(0, WRAP, 1f));

        btnBattery = Ui.tv(this, "Cấp quyền", 13, Ui.ACCENT, true);
        btnBattery.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams bblp = new LinearLayout.LayoutParams(WRAP, WRAP);
        bblp.leftMargin = dp(10);
        batRow.addView(btnBattery, bblp);

        group.addView(batRow);

        addDivider(group, 38);

        // Auto-start row
        LinearLayout autoRow = new LinearLayout(this);
        autoRow.setOrientation(LinearLayout.HORIZONTAL);
        autoRow.setGravity(Gravity.CENTER_VERTICAL);
        autoRow.setPadding(dp(16), dp(10), dp(10), dp(10));
        autoRow.setClickable(true);
        autoRow.setFocusable(true);
        autoRow.setBackground(Ui.ripple(this, Ui.rounded(Ui.SURFACE, 16, this), Ui.RIPPLE, 16));

        LinearLayout autoText = new LinearLayout(this);
        autoText.setOrientation(LinearLayout.VERTICAL);
        autoText.addView(Ui.tv(this, "Tự động bật khi mở ứng dụng", 15, Ui.TEXT, true));
        autoText.addView(Ui.tv(this, "Tự bật chia sẻ VPN sau khi mở app", 13, Ui.MUTED, false), topParams(2));
        LinearLayout.LayoutParams atlp = new LinearLayout.LayoutParams(0, WRAP, 1f);
        atlp.rightMargin = dp(10);
        autoRow.addView(autoText, atlp);

        switchAuto = new IosSwitch(this);
        switchAuto.setChecked(prefs.getBoolean("auto_start", false));
        switchAuto.setOnCheckedChangeListener(new IosSwitch.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(boolean isChecked) {
                prefs.edit().putBoolean("auto_start", isChecked).apply();
                if (isChecked) {
                    if (!shizukuAlive()) {
                        toast("Hãy khởi động Shizuku để tự động bật");
                    } else if (!shizukuGranted()) {
                        requestShizukuPermission();
                    } else if (!GatewayController.isActive()
                            && !"STARTING".equals(GatewayController.getState())) {
                        startGatewayInternal();
                    }
                }
            }
        });
        autoRow.addView(switchAuto, new LinearLayout.LayoutParams(WRAP, WRAP));
        autoRow.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { switchAuto.performClick(); }
        });

        group.addView(autoRow);

        col.addView(group);

        TextView tip = Ui.tv(this,
                "Bật VPN và Hotspot trước, rồi nhấn “Bật chia sẻ VPN”. Quyền Shizuku chỉ cần cấp một lần.",
                12.5f, Ui.MUTED2, false);
        LinearLayout.LayoutParams tiplp = topParams(16);
        tiplp.leftMargin = dp(4);
        tiplp.rightMargin = dp(4);
        col.addView(tip, tiplp);

        return sv;
    }

    // ------------------------------------------------------------------ proxy

    private View buildProxyScreen() {
        LinearLayout[] holder = new LinearLayout[1];
        ScrollView sv = newScreen(holder);
        LinearLayout col = holder[0];

        TextView intro = Ui.tv(this,
                "Dùng khi thiết bị khách tự cấu hình proxy để đi qua VPN của điện thoại. "
                        + "Hỗ trợ HTTP, HTTPS CONNECT và SOCKS5.",
                14, Ui.MUTED, false);
        col.addView(intro);

        col.addView(sectionLabel("Cài đặt", 24));

        LinearLayout group = cardView();

        LinearLayout swRow = new LinearLayout(this);
        swRow.setOrientation(LinearLayout.HORIZONTAL);
        swRow.setGravity(Gravity.CENTER_VERTICAL);
        swRow.setPadding(dp(16), dp(14), dp(10), dp(14));

        LinearLayout swText = new LinearLayout(this);
        swText.setOrientation(LinearLayout.VERTICAL);
        swText.addView(Ui.tv(this, "Bật proxy thủ công", 15, Ui.TEXT, true));
        swText.addView(Ui.tv(this, "Chạy qua VPN bằng Shizuku", 13, Ui.MUTED, false), topParams(2));
        LinearLayout.LayoutParams swTlp = new LinearLayout.LayoutParams(0, WRAP, 1f);
        swTlp.rightMargin = dp(10);
        swRow.addView(swText, swTlp);

        proxySwitch = new IosSwitch(this);
        proxySwitch.setOnCheckedChangeListener(new IosSwitch.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(boolean isChecked) {
                if (!isChecked) {
                    int port = prefs.getInt("proxy_port", 7897);
                    String ip = prefs.getString("proxy_ip", "");
                    prefs.edit().putBoolean("proxy_enabled", false).apply();
                    applyProxyNow(false, port, ip);
                    return;
                }
                String ip = readIp();
                if (ip == null) {
                    setProxySwitchSilently(false);
                    return;
                }
                int port = readPort();
                if (port < 0) {
                    setProxySwitchSilently(false);
                    return;
                }
                prefs.edit().putInt("proxy_port", port).putString("proxy_ip", ip)
                        .putBoolean("proxy_enabled", true).apply();
                applyProxyNow(true, port, ip);
            }
        });
        swRow.addView(proxySwitch, new LinearLayout.LayoutParams(WRAP, WRAP));
        group.addView(swRow);

        addDivider(group, 16);

        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(16), dp(14), dp(16), dp(16));

        LinearLayout fields = new LinearLayout(this);
        fields.setOrientation(LinearLayout.HORIZONTAL);

        LinearLayout ipCol = new LinearLayout(this);
        ipCol.setOrientation(LinearLayout.VERTICAL);
        ipCol.addView(Ui.tv(this, "Địa chỉ IP", 12.5f, Ui.MUTED, false));
        editIp = field(prefs.getString("proxy_ip", ""), "Tự động", "0123456789.", false);
        LinearLayout.LayoutParams eilp = topParams(6);
        eilp.height = dp(46);
        ipCol.addView(editIp, eilp);
        LinearLayout.LayoutParams iplp = new LinearLayout.LayoutParams(0, WRAP, 1f);
        iplp.rightMargin = dp(10);
        fields.addView(ipCol, iplp);

        LinearLayout portCol = new LinearLayout(this);
        portCol.setOrientation(LinearLayout.VERTICAL);
        portCol.addView(Ui.tv(this, "Cổng", 12.5f, Ui.MUTED, false));
        editPort = field(String.valueOf(prefs.getInt("proxy_port", 7897)), "7897", "0123456789", true);
        LinearLayout.LayoutParams eplp = topParams(6);
        eplp.height = dp(46);
        portCol.addView(editPort, eplp);
        fields.addView(portCol, new LinearLayout.LayoutParams(dp(92), WRAP));
        form.addView(fields);

        tvAutoIpHint = Ui.tv(this, "", 12.5f, Ui.MUTED2, false);
        form.addView(tvAutoIpHint, topParams(9));

        btnApply = Ui.tv(this, "Áp dụng", 14, Ui.ACCENT, true);
        btnApply.setGravity(Gravity.CENTER);
        btnApply.setClickable(true);
        btnApply.setFocusable(true);
        btnApply.setBackground(Ui.ripple(this, Ui.rounded(Ui.ACCENT_SOFT, 12, this), Ui.RIPPLE, 12));
        btnApply.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { onApplyProxySettings(); }
        });
        LinearLayout.LayoutParams balp = topParams(14);
        balp.height = dp(46);
        form.addView(btnApply, balp);

        group.addView(form);
        col.addView(group);

        col.addView(sectionLabel("Địa chỉ kết nối", 24));

        proxyAddressCard = new LinearLayout(this);
        proxyAddressCard.setOrientation(LinearLayout.VERTICAL);
        proxyAddressCard.setPadding(dp(18), dp(16), dp(18), dp(16));
        proxyAddressCard.setBackground(Ui.rounded(Ui.SURFACE, 16, this));

        tvProxyState = Ui.tv(this, "Đang tắt", 13, Ui.MUTED, true);
        proxyAddressCard.addView(tvProxyState);

        tvProxyAddress = Ui.tv(this, "0.0.0.0:7897", 27, Ui.MUTED, true);
        tvProxyAddress.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        proxyAddressCard.addView(tvProxyAddress, topParams(6));

        tvProxyHint = Ui.tv(this, "Bật proxy để dùng địa chỉ này cho thiết bị khách.",
                13.5f, Ui.MUTED, false);
        proxyAddressCard.addView(tvProxyHint, topParams(6));

        TextView protocols = Ui.tv(this, "HTTP  ·  HTTPS CONNECT  ·  SOCKS5", 12.5f, Ui.MUTED2, false);
        proxyAddressCard.addView(protocols, topParams(12));

        col.addView(proxyAddressCard);

        col.addView(sectionLabel("Trên thiết bị khách", 24));

        LinearLayout how = cardView();
        how.addView(stepRow("1", "Kết nối thiết bị khách vào hotspot hoặc cùng mạng Wi-Fi với điện thoại."));
        addDivider(how, 16);
        how.addView(stepRow("2", "Mở Wi-Fi → Sửa mạng → Proxy → Thủ công, nhập IP và cổng ở trên."));
        addDivider(how, 16);
        how.addView(stepRow("3", "Với ứng dụng hỗ trợ SOCKS5, chọn SOCKS5 và nhập cùng địa chỉ IP:cổng."));
        col.addView(how);

        TextView note = Ui.tv(this,
                "Proxy chạy dưới quyền Shizuku nên mọi kết nối đều đi qua VPN của điện thoại.",
                12.5f, Ui.MUTED2, false);
        LinearLayout.LayoutParams nlp = topParams(14);
        nlp.leftMargin = dp(4);
        nlp.rightMargin = dp(4);
        col.addView(note, nlp);

        return sv;
    }

    private View stepRow(String num, String text) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(dp(16), dp(12), dp(16), dp(12));
        row.setLayoutParams(new LinearLayout.LayoutParams(MATCH, WRAP));

        TextView n = Ui.tv(this, num, 14, Ui.ACCENT, true);
        n.setGravity(Gravity.TOP);
        LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(dp(22), WRAP);
        row.addView(n, nlp);

        row.addView(Ui.tv(this, text, 14, Ui.MUTED, false), new LinearLayout.LayoutParams(0, WRAP, 1f));
        return row;
    }

    // ------------------------------------------------------------------ guide

    private View buildGuideScreen() {
        LinearLayout[] holder = new LinearLayout[1];
        ScrollView sv = newScreen(holder);
        LinearLayout col = holder[0];

        col.addView(sectionLabel("Cách hoạt động", 8));
        LinearLayout how = cardView();
        TextView howText = Ui.tv(this,
                "Ứng dụng dùng Shizuku (không cần root) để tạo một TUN thử nghiệm và yêu cầu hệ thống ưu tiên "
                        + "mạng này cho hotspot. Khi hotspot khởi động lại, mọi thiết bị kết nối sẽ tự động đi qua "
                        + "VPN của điện thoại mà không cần cấu hình proxy trên thiết bị khách.",
                14, Ui.MUTED, false);
        howText.setPadding(dp(18), dp(16), dp(18), dp(16));
        how.addView(howText, new LinearLayout.LayoutParams(MATCH, WRAP));
        col.addView(how);

        col.addView(sectionLabel("Các bước sử dụng", 22));
        LinearLayout steps = cardView();
        steps.addView(stepRow("1", "Cài và khởi động Shizuku (Gỡ lỗi không dây hoặc ADB)."));
        addDivider(steps, 16);
        steps.addView(stepRow("2", "Mở ứng dụng và cấp quyền Shizuku một lần duy nhất."));
        addDivider(steps, 16);
        steps.addView(stepRow("3", "Bật VPN trên điện thoại rồi bật Hotspot."));
        addDivider(steps, 16);
        steps.addView(stepRow("4", "Nhấn “Bật chia sẻ VPN” ở Trang chủ — thiết bị khách tự động dùng VPN."));
        addDivider(steps, 16);
        steps.addView(stepRow("5", "Nhấn “Tắt chia sẻ” để trả hotspot về trạng thái bình thường."));
        col.addView(steps);

        col.addView(sectionLabel("Proxy thủ công", 22));
        LinearLayout proxyCard = cardView();
        TextView pt = Ui.tv(this,
                "Nếu không muốn tự động chuyển hotspot, mở mục Proxy thủ công: bật proxy, nhập IP và cổng "
                        + "(có thể để trống IP để tự động chọn IP hiện tại của điện thoại) rồi nhập IP:cổng vào "
                        + "cài đặt proxy của thiết bị khách. Hỗ trợ HTTP, HTTPS CONNECT và SOCKS5.",
                14, Ui.MUTED, false);
        pt.setPadding(dp(18), dp(16), dp(18), dp(16));
        proxyCard.addView(pt, new LinearLayout.LayoutParams(MATCH, WRAP));
        col.addView(proxyCard);

        col.addView(sectionLabel("Lưu ý", 22));
        LinearLayout notes = cardView();
        notes.addView(bulletRow("Quyền Shizuku được lưu lại, không cần cấp lại mỗi lần mở app."));
        addDivider(notes, 16);
        notes.addView(bulletRow("Sau khi khởi động lại máy, hãy mở Shizuku trước rồi mở ứng dụng."));
        addDivider(notes, 16);
        notes.addView(bulletRow("Bật VPN trước khi bật chia sẻ để thiết bị khách có mạng ngay."));
        addDivider(notes, 16);
        notes.addView(bulletRow("Khi đang chia sẻ, điện thoại có thể mất mạng tạm thời vài giây do hotspot khởi động lại."));
        col.addView(notes);

        return sv;
    }

    private View bulletRow(String text) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(dp(16), dp(12), dp(16), dp(12));
        row.setLayoutParams(new LinearLayout.LayoutParams(MATCH, WRAP));

        View dot = new View(this);
        dot.setBackground(Ui.circle(Ui.ACCENT, this));
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(dp(5), dp(5));
        dlp.rightMargin = dp(11);
        dlp.topMargin = dp(7);
        row.addView(dot, dlp);

        row.addView(Ui.tv(this, text, 14, Ui.MUTED, false), new LinearLayout.LayoutParams(0, WRAP, 1f));
        return row;
    }

    // ------------------------------------------------------------------ about

    private View buildAboutScreen() {
        LinearLayout[] holder = new LinearLayout[1];
        ScrollView sv = newScreen(holder);
        LinearLayout col = holder[0];

        ImageView logo = new ImageView(this);
        logo.setImageResource(R.drawable.ic_fg);
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(dp(94), dp(94));
        llp.gravity = Gravity.CENTER_HORIZONTAL;
        llp.topMargin = dp(18);
        col.addView(logo, llp);

        TextView name = Ui.tv(this, "VPN Hotspot", 24, Ui.TEXT, true);
        name.setGravity(Gravity.CENTER);
        col.addView(name, topParams(10));

        String version = "2.4";
        try {
            version = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Throwable ignored) {}
        TextView ver = Ui.tv(this, t("Phiên bản ") + version, 13, Ui.ACCENT, true);
        ver.setGravity(Gravity.CENTER);
        col.addView(ver, topParams(4));

        TextView desc = Ui.tv(this,
                "Chia sẻ VPN của điện thoại cho mọi thiết bị kết nối Hotspot — không cần root, "
                        + "không cần cấu hình proxy trên thiết bị khách.",
                14, Ui.MUTED, false);
        desc.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams dlp = topParams(12);
        dlp.leftMargin = dp(6);
        dlp.rightMargin = dp(6);
        col.addView(desc, dlp);

        col.addView(sectionLabel("Tính năng", 28));
        LinearLayout features = cardView();
        features.addView(bulletRow("Cấp quyền Shizuku một lần, dùng lại về sau"));
        addDivider(features, 16);
        features.addView(bulletRow("Tự động định tuyến hotspot qua VPN"));
        addDivider(features, 16);
        features.addView(bulletRow("Proxy thủ công HTTP / HTTPS CONNECT / SOCKS5"));
        addDivider(features, 16);
        features.addView(bulletRow("Tự động bật khi mở ứng dụng"));
        addDivider(features, 16);
        features.addView(bulletRow("Giao diện 2 màu Navy & Mint, menu sidebar"));
        col.addView(features);

        col.addView(sectionLabel("Cập nhật", 22));
        LinearLayout updateCard = cardView();
        LinearLayout upRow = new LinearLayout(this);
        upRow.setOrientation(LinearLayout.HORIZONTAL);
        upRow.setGravity(Gravity.CENTER_VERTICAL);
        upRow.setPadding(dp(16), dp(14), dp(16), dp(14));
        upRow.setClickable(true);
        upRow.setFocusable(true);
        upRow.setBackground(Ui.ripple(this, Ui.rounded(Ui.SURFACE, 16, this), Ui.RIPPLE, 16));

        LinearLayout upText = new LinearLayout(this);
        upText.setOrientation(LinearLayout.VERTICAL);
        tvUpdateTitle = Ui.tv(this, "Kiểm tra cập nhật", 15, Ui.TEXT, true);
        upText.addView(tvUpdateTitle);
        tvUpdateSub = Ui.tv(this, tf("Bạn đang dùng phiên bản %s.", appVersion()),
                13, Ui.MUTED, false);
        upText.addView(tvUpdateSub, topParams(2));
        LinearLayout.LayoutParams utlp = new LinearLayout.LayoutParams(0, WRAP, 1f);
        utlp.rightMargin = dp(10);
        upRow.addView(upText, utlp);

        btnUpdate = Ui.tv(this, "Kiểm tra", 13, Ui.ACCENT, true);
        btnUpdate.setGravity(Gravity.CENTER);
        upRow.addView(btnUpdate, new LinearLayout.LayoutParams(WRAP, WRAP));
        upRow.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { onUpdateRowClick(); }
        });
        updateCard.addView(upRow);
        col.addView(updateCard);

        LinearLayout credit = new LinearLayout(this);
        credit.setOrientation(LinearLayout.VERTICAL);
        credit.setGravity(Gravity.CENTER_HORIZONTAL);
        credit.setPadding(dp(16), dp(28), dp(16), dp(10));
        TextView made = Ui.tv(this, FOOTER, 14, Ui.TEXT, true);
        made.setGravity(Gravity.CENTER);
        credit.addView(made, new LinearLayout.LayoutParams(MATCH, WRAP));
        TextView thanks = Ui.tv(this, "Cảm ơn bạn đã sử dụng ứng dụng.", 12.5f, Ui.MUTED2, false);
        thanks.setGravity(Gravity.CENTER);
        credit.addView(thanks, topParams(5));
        col.addView(credit, new LinearLayout.LayoutParams(MATCH, WRAP));

        return sv;
    }

    // ------------------------------------------------------------------ drawer

    private void buildDrawer(FrameLayout rootLayer) {
        drawerWidth = Math.min(dp(304), (int) (getResources().getDisplayMetrics().widthPixels * 0.82f));

        drawerScrim = new View(this);
        drawerScrim.setBackgroundColor(Ui.SCRIM);
        drawerScrim.setAlpha(0f);
        drawerScrim.setVisibility(View.GONE);
        drawerScrim.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { closeDrawer(); }
        });
        rootLayer.addView(drawerScrim, new FrameLayout.LayoutParams(MATCH, MATCH));

        drawerPanel = new LinearLayout(this);
        drawerPanel.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = Ui.rounded(Ui.SURFACE, 0, this);
        float r = dp(26);
        bg.setCornerRadii(new float[]{0, 0, r, r, r, r, 0, 0});
        drawerPanel.setBackground(bg);
        drawerPanel.setPadding(dp(14), dp(24), dp(14), dp(14));
        drawerPanel.setClickable(true);
        drawerPanel.setVisibility(View.GONE);
        drawerPanel.setTranslationX(-drawerWidth);
        FrameLayout.LayoutParams plp = new FrameLayout.LayoutParams(drawerWidth, MATCH);
        plp.gravity = Gravity.START;
        rootLayer.addView(drawerPanel, plp);

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(8), dp(4), dp(8), dp(22));

        ImageView logo = new ImageView(this);
        logo.setImageResource(R.drawable.ic_fg);
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(dp(46), dp(46));
        llp.rightMargin = dp(12);
        header.addView(logo, llp);

        LinearLayout ht = new LinearLayout(this);
        ht.setOrientation(LinearLayout.VERTICAL);
        ht.addView(Ui.tv(this, "VPN Hotspot", 19, Ui.TEXT, true));
        TextView by = Ui.tv(this, "by BKggDs", 13, Ui.ACCENT, true);
        LinearLayout.LayoutParams bylp = new LinearLayout.LayoutParams(WRAP, WRAP);
        bylp.topMargin = dp(2);
        ht.addView(by, bylp);
        header.addView(ht, new LinearLayout.LayoutParams(0, WRAP, 1f));
        drawerPanel.addView(header);

        View line = new View(this);
        line.setBackgroundColor(Ui.BORDER);
        LinearLayout.LayoutParams lineLp = new LinearLayout.LayoutParams(MATCH, dp(1));
        lineLp.leftMargin = dp(8);
        lineLp.rightMargin = dp(8);
        lineLp.bottomMargin = dp(12);
        drawerPanel.addView(line, lineLp);

        String[] titles = {"Trang chủ", "Proxy thủ công", "Hướng dẫn", "Giới thiệu"};
        int[] icons = {R.drawable.ic_home, R.drawable.ic_proxy, R.drawable.ic_guide, R.drawable.ic_info};
        for (int i = 0; i < titles.length; i++) {
            final int index = i;
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(14), dp(12), dp(14), dp(12));
            row.setClickable(true);
            row.setFocusable(true);

            ImageView iv = new ImageView(this);
            iv.setImageResource(icons[i]);
            iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
            iv.setImageTintList(ColorStateList.valueOf(Ui.MUTED));
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(21), dp(21));
            ilp.rightMargin = dp(14);
            row.addView(iv, ilp);

            TextView label = Ui.tv(this, titles[i], 15.5f, Ui.TEXT, false);
            row.addView(label, new LinearLayout.LayoutParams(0, WRAP, 1f));

            row.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    selectScreen(index);
                    closeDrawer();
                }
            });

            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(MATCH, WRAP);
            rlp.bottomMargin = dp(2);
            drawerPanel.addView(row, rlp);
            menuRows[i] = row;
            menuLabels[i] = label;
            menuIcons[i] = iv;
        }

        TextView langLabel = Ui.tv(this, "Ngôn ngữ", 12.5f, Ui.MUTED, false);
        LinearLayout.LayoutParams langLp = new LinearLayout.LayoutParams(MATCH, WRAP);
        langLp.topMargin = dp(20);
        langLp.bottomMargin = dp(8);
        langLp.leftMargin = dp(8);
        drawerPanel.addView(langLabel, langLp);

        LinearLayout langRow = new LinearLayout(this);
        langRow.setOrientation(LinearLayout.HORIZONTAL);
        langRow.setPadding(dp(4), dp(4), dp(4), dp(4));
        langRow.setBackground(Ui.rounded(Ui.SURFACE2, 14, this));
        final String currentLang = Lang.get(this);
        final String[] langCodes = {Lang.VI, Lang.EN};
        final String[] langNames = {"Tiếng Việt", "English"};
        for (int i = 0; i < langCodes.length; i++) {
            final String code = langCodes[i];
            boolean sel = code.equals(currentLang);
            final TextView opt = Ui.tv(this, langNames[i], 13.5f, sel ? Ui.ACCENT : Ui.MUTED, sel);
            opt.setGravity(Gravity.CENTER);
            opt.setPadding(0, dp(9), 0, dp(9));
            opt.setClickable(true);
            opt.setFocusable(true);
            opt.setBackground(sel
                    ? Ui.ripple(this, Ui.rounded(Ui.ACCENT_SOFT, 11, this), Ui.RIPPLE, 11)
                    : Ui.ripple(this, Ui.rounded(Ui.SURFACE2, 11, this), Ui.RIPPLE, 11));
            opt.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { setLanguage(code); }
            });
            langRow.addView(opt, new LinearLayout.LayoutParams(0, WRAP, 1f));
        }
        LinearLayout.LayoutParams lrlp = new LinearLayout.LayoutParams(MATCH, WRAP);
        lrlp.leftMargin = dp(4);
        lrlp.rightMargin = dp(4);
        drawerPanel.addView(langRow, lrlp);

        View spacer = new View(this);
        drawerPanel.addView(spacer, new LinearLayout.LayoutParams(MATCH, 0, 1f));

        View line2 = new View(this);
        line2.setBackgroundColor(Ui.BORDER);
        LinearLayout.LayoutParams line2Lp = new LinearLayout.LayoutParams(MATCH, dp(1));
        line2Lp.leftMargin = dp(8);
        line2Lp.rightMargin = dp(8);
        line2Lp.bottomMargin = dp(12);
        drawerPanel.addView(line2, line2Lp);

        TextView df = Ui.tv(this, FOOTER, 12, Ui.MUTED, false);
        df.setGravity(Gravity.CENTER);
        drawerPanel.addView(df, new LinearLayout.LayoutParams(MATCH, WRAP));

        TextView dv = Ui.tv(this, t("Phiên bản ") + appVersion(), 11, Ui.MUTED2, false);
        dv.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams dvlp = new LinearLayout.LayoutParams(MATCH, WRAP);
        dvlp.topMargin = dp(4);
        drawerPanel.addView(dv, dvlp);
    }

    private String appVersion() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Throwable t) {
            return "2.4";
        }
    }

    private void openDrawer() {
        if (drawerOpen) return;
        drawerOpen = true;
        drawerScrim.setVisibility(View.VISIBLE);
        drawerScrim.setAlpha(0f);
        drawerScrim.animate().alpha(1f).setDuration(180).start();
        drawerPanel.setVisibility(View.VISIBLE);
        drawerPanel.setTranslationX(-drawerWidth);
        drawerPanel.animate().translationX(0f).setDuration(220).start();
    }

    private void closeDrawer() {
        if (!drawerOpen) return;
        drawerOpen = false;
        drawerPanel.animate().translationX(-drawerWidth).setDuration(180).start();
        drawerScrim.animate().alpha(0f).setDuration(160).withEndAction(new Runnable() {
            @Override public void run() {
                if (!drawerOpen) {
                    drawerScrim.setVisibility(View.GONE);
                    drawerPanel.setVisibility(View.GONE);
                }
            }
        }).start();
    }

    private void hideKeyboard() {
        try {
            View f = getCurrentFocus();
            if (f != null) {
                InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
                if (imm != null) imm.hideSoftInputFromWindow(f.getWindowToken(), 0);
                f.clearFocus();
            }
        } catch (Throwable ignored) {}
    }

    private void selectScreen(int index) {
        currentScreen = index;
        hideKeyboard();
        for (int i = 0; i < screens.size(); i++) {
            screens.get(i).setVisibility(i == index ? View.VISIBLE : View.GONE);
        }
        topTitle.setText(t(SCREEN_TITLES[index]));
        if (navIcon != null) {
            navIcon.setImageResource(index == 0 ? R.drawable.ic_menu : R.drawable.ic_back);
            navIcon.setContentDescription(t(index == 0 ? "Mở menu" : "Quay lại trang chủ"));
        }
        for (int i = 0; i < menuRows.length; i++) {
            boolean sel = i == index;
            menuRows[i].setBackground(sel
                    ? Ui.ripple(this, Ui.rounded(Ui.ACCENT_SOFT, 12, this), Ui.RIPPLE, 12)
                    : Ui.ripple(this, Ui.rounded(Ui.SURFACE, 12, this), Ui.RIPPLE, 12));
            menuLabels[i].setTextColor(sel ? Ui.ACCENT : Ui.TEXT);
            menuLabels[i].setTypeface(Typeface.create(sel ? "sans-serif-medium" : "sans-serif",
                    Typeface.NORMAL));
            menuIcons[i].setImageTintList(ColorStateList.valueOf(sel ? Ui.ACCENT : Ui.MUTED));
        }
    }

    // ------------------------------------------------------------------ back

    private void registerBackCallback() {
        if (Build.VERSION.SDK_INT >= 33) {
            try {
                OnBackInvokedCallback cb = new OnBackInvokedCallback() {
                    @Override public void onBackInvoked() {
                        handleBack();
                    }
                };
                backCallback = cb;
                getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                        OnBackInvokedDispatcher.PRIORITY_DEFAULT, cb);
            } catch (Throwable ignored) {}
        }
    }

    private void unregisterBackCallback() {
        if (Build.VERSION.SDK_INT >= 33 && backCallback != null) {
            try {
                getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(
                        (OnBackInvokedCallback) backCallback);
            } catch (Throwable ignored) {}
            backCallback = null;
        }
    }

    private void handleBack() {
        if (drawerOpen) {
            closeDrawer();
        } else if (currentScreen != 0) {
            selectScreen(0);
        } else {
            finish();
        }
    }

    @Override
    public void onBackPressed() {
        handleBack();
    }

    // ------------------------------------------------------------------ lifecycle

    private void registerShizukuListeners() {
        if (receiverRegistered) return;
        receiverRegistered = true;
        try {
            Shizuku.addBinderReceivedListenerSticky(binderReceived);
            Shizuku.addBinderDeadListener(binderDead);
            Shizuku.addRequestPermissionResultListener(permissionResult);
        } catch (Throwable ignored) {}
    }

    private void unregisterShizukuListeners() {
        if (!receiverRegistered) return;
        receiverRegistered = false;
        try { Shizuku.removeBinderReceivedListener(binderReceived); } catch (Throwable ignored) {}
        try { Shizuku.removeBinderDeadListener(binderDead); } catch (Throwable ignored) {}
        try { Shizuku.removeRequestPermissionResultListener(permissionResult); } catch (Throwable ignored) {}
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        restoreDone = false;
        registerShizukuListeners();
        refreshShizukuUi();
        handler.removeCallbacks(poller);
        handler.post(poller);
        refreshBatteryUi();
        handler.postDelayed(new Runnable() {
            @Override public void run() { maybeShowBatteryDialog(); }
        }, 500);
        handler.postDelayed(new Runnable() {
            @Override public void run() { maybeAutoRequestPermission(); }
        }, 700);
        handler.postDelayed(new Runnable() {
            @Override public void run() { maybeShowPendingUpdateDialog(); }
        }, 1000);
        handler.postDelayed(new Runnable() {
            @Override public void run() { maybeContinuePendingInstall(); }
        }, 350);
    }

    @Override
    protected void onPause() {
        resumed = false;
        handler.removeCallbacks(poller);
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        if (downloadDialog != null && downloadDialog.isShowing()) {
            try { downloadDialog.dismiss(); } catch (Throwable ignored) {}
        }
        unregisterShizukuListeners();
        unregisterBackCallback();
        super.onDestroy();
    }

    private void maybeAutoRequestPermission() {
        if (!resumed || batteryDialogShowing) return;
        if (shizukuAlive() && !shizukuGranted() && !prefs.getBoolean("asked_once", false)) {
            prefs.edit().putBoolean("asked_once", true).apply();
            try {
                Shizuku.requestPermission(REQ_SHIZUKU);
            } catch (Throwable ignored) {}
        }
    }

    /**
     * Reconnect to an existing Shizuku UserService when the app reopens, then
     * restore the proxy / auto-start preferences if permissions were granted before.
     */
    private void maybeRestoreOnResume() {
        if (restoreDone || restoreInFlight) return;
        if (!shizukuGranted()) return;
        boolean maybeRunning = GatewayController.isActive() || GatewayController.isProxyOn()
                || prefs.getBoolean("gateway_was_active", false)
                || prefs.getBoolean("proxy_enabled", false);
        boolean autoStart = prefs.getBoolean("auto_start", false);
        if (!maybeRunning) {
            // Nothing was running: no need to wake an idle UserService. Just
            // honour the auto-start switch if it is on.
            restoreDone = true;
            if (autoStart && !GatewayController.isActive()
                    && !"STARTING".equals(GatewayController.getState())) {
                startGatewayInternal();
            }
            updateUi();
            return;
        }
        restoreInFlight = true;
        GatewayController.sync(this, new Runnable() {
            @Override public void run() {
                restoreInFlight = false;
                restoreDone = true;
                if (prefs.getBoolean("proxy_enabled", false) && !GatewayController.isProxyOn()) {
                    int port = prefs.getInt("proxy_port", 7897);
                    String ip = prefs.getString("proxy_ip", "");
                    proxyApplying = true;
                    GatewayController.applyProxy(MainActivity.this, true, port, ip, new Runnable() {
                        @Override public void run() {
                            proxyApplying = false;
                            if (!GatewayController.isProxyOn()) {
                                prefs.edit().putBoolean("proxy_enabled", false).apply();
                            }
                            updateUi();
                        }
                    });
                }
                if (prefs.getBoolean("auto_start", false)
                        && !GatewayController.isActive()
                        && !"STARTING".equals(GatewayController.getState())) {
                    startGatewayInternal();
                }
                updateUi();
            }
        });
    }

    // ------------------------------------------------------------------ shizuku

    private boolean shizukuAlive() {
        try {
            return Shizuku.pingBinder();
        } catch (Throwable t) {
            return false;
        }
    }

    private boolean shizukuGranted() {
        try {
            return shizukuAlive() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable t) {
            return false;
        }
    }

    private void refreshShizukuUi() {
        if (tvShizukuTitle == null) return;
        boolean alive = shizukuAlive();
        boolean granted = shizukuGranted();
        if (granted) {
            int uid = -1;
            try { uid = Shizuku.getUid(); } catch (Throwable ignored) {}
            tvShizukuTitle.setText(t("Shizuku đã sẵn sàng"));
            tvShizukuSub.setText(t("Đã cấp quyền") + (uid >= 0 ? " (uid " + uid + ")" : ""));
            shizukuDot.setBackground(Ui.circle(Ui.ACCENT, this));
            btnShizuku.setText(t("Đã cấp"));
            btnShizuku.setTextColor(Ui.MUTED2);
        } else if (alive) {
            tvShizukuTitle.setText(t("Chưa cấp quyền Shizuku"));
            tvShizukuSub.setText(t("Chạm để cấp quyền một lần."));
            shizukuDot.setBackground(Ui.circle(Ui.MUTED2, this));
            btnShizuku.setText(t("Cấp quyền"));
            btnShizuku.setTextColor(Ui.ACCENT);
        } else {
            tvShizukuTitle.setText(t("Chưa kết nối Shizuku"));
            tvShizukuSub.setText(t("Mở Shizuku để khởi động dịch vụ."));
            shizukuDot.setBackground(Ui.circle(Ui.MUTED2, this));
            btnShizuku.setText(t("Mở"));
            btnShizuku.setTextColor(Ui.ACCENT);
        }
        updateTopStatus();
    }

    private void onShizukuButton() {
        if (!shizukuAlive()) {
            openShizuku();
        } else if (!shizukuGranted()) {
            requestShizukuPermission();
        } else {
            toast("Quyền Shizuku đã được cấp và lưu lại.");
        }
    }

    private void openShizuku() {
        Intent intent = null;
        for (String pkg : new String[]{SHIZUKU_PKG, SHIZUKU_NEXT_PKG}) {
            try {
                Intent launch = getPackageManager().getLaunchIntentForPackage(pkg);
                if (launch != null) { intent = launch; break; }
            } catch (Throwable ignored) {}
        }
        if (intent == null) {
            toast("Không tìm thấy ứng dụng Shizuku. Hãy cài Shizuku trước.");
            return;
        }
        try {
            startActivity(intent);
        } catch (Throwable t) {
            toast(t("Không mở được Shizuku: ") + t.getMessage());
        }
    }

    private void requestShizukuPermission() {
        if (!shizukuAlive()) {
            toast("Shizuku chưa chạy. Hãy mở Shizuku và khởi động dịch vụ trước.");
            openShizuku();
            return;
        }
        if (shizukuGranted()) {
            refreshShizukuUi();
            toast("Quyền Shizuku đã được cấp và lưu lại.");
            return;
        }
        try {
            prefs.edit().putBoolean("asked_once", true).apply();
            Shizuku.requestPermission(REQ_SHIZUKU);
        } catch (Throwable t) {
            toast(t("Không xin được quyền: ") + t.getMessage());
        }
    }

    // ------------------------------------------------------------------ gateway actions

    private void onToggleGateway() {
        if (GatewayController.isActive() || "STARTING".equals(GatewayController.getState())) {
            stopGateway();
        } else {
            startGateway();
        }
    }

    private void startGateway() {
        if (!shizukuAlive()) {
            toast("Shizuku chưa chạy. Hãy mở Shizuku trước.");
            openShizuku();
            return;
        }
        if (!shizukuGranted()) {
            toast("Cần cấp quyền Shizuku trước khi bật chia sẻ.");
            requestShizukuPermission();
            return;
        }
        if (GatewayController.isActive() || "STARTING".equals(GatewayController.getState())) return;
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            pendingStartAfterNotif = true;
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTIF);
            return;
        }
        startGatewayInternal();
    }

    private void startGatewayInternal() {
        Intent svc = new Intent(this, GatewayFgService.class).setAction(GatewayFgService.ACTION_START);
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(svc);
            } else {
                startService(svc);
            }
            toast("Đang bật chia sẻ VPN qua hotspot...");
        } catch (Throwable t) {
            toast(t("Không khởi động được dịch vụ: ") + t.getMessage());
        }
        updateUi();
    }

    private void stopGateway() {
        Intent svc = new Intent(this, GatewayFgService.class).setAction(GatewayFgService.ACTION_STOP);
        try {
            startService(svc);
            toast("Đang tắt chia sẻ...");
        } catch (Throwable t) {
            toast(t("Không gửi được lệnh dừng: ") + t.getMessage());
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_NOTIF && pendingStartAfterNotif) {
            pendingStartAfterNotif = false;
            if (shizukuGranted() && !GatewayController.isActive()) {
                startGatewayInternal();
            }
        }
    }

    // ------------------------------------------------------------------ proxy actions

    private String readIp() {
        String s = editIp.getText().toString().trim();
        if (s.isEmpty()) return "";
        String[] parts = s.split("\\.", -1);
        if (parts.length == 4) {
            int[] vals = new int[4];
            boolean ok = true;
            for (int i = 0; i < 4; i++) {
                String p = parts[i];
                if (p.isEmpty() || p.length() > 3) { ok = false; break; }
                int v = 0;
                for (int j = 0; j < p.length(); j++) {
                    char c = p.charAt(j);
                    if (c < '0' || c > '9') { ok = false; break; }
                    v = v * 10 + (c - '0');
                }
                if (!ok || v < 0 || v > 255) { ok = false; break; }
                vals[i] = v;
            }
            if (ok) return vals[0] + "." + vals[1] + "." + vals[2] + "." + vals[3];
        }
        toast("Địa chỉ IP không hợp lệ (ví dụ 192.168.1.10)");
        return null;
    }

    private int readPort() {
        String s = editPort.getText().toString().trim();
        try {
            int p = Integer.parseInt(s);
            if (p >= 1 && p <= 65535) return p;
        } catch (Throwable ignored) {}
        toast("Cổng phải là số từ 1 đến 65535");
        return -1;
    }

    private int previewPort() {
        try {
            int p = Integer.parseInt(editPort.getText().toString().trim());
            if (p >= 1 && p <= 65535) return p;
        } catch (Throwable ignored) {}
        return prefs.getInt("proxy_port", 7897);
    }

    private String detectAutoIp() {
        try {
            Enumeration<NetworkInterface> ifs = NetworkInterface.getNetworkInterfaces();
            if (ifs == null) return "0.0.0.0";
            String lan = null;
            while (ifs.hasMoreElements()) {
                NetworkInterface ni = ifs.nextElement();
                String name = ni.getName();
                boolean hotspot = name.startsWith("ap") || name.startsWith("swlan")
                        || name.startsWith("softap") || name.startsWith("rndis");
                boolean wifi = name.startsWith("wlan");
                if (!hotspot && !wifi) continue;
                try {
                    if (!ni.isUp()) continue;
                    Enumeration<InetAddress> addrs = ni.getInetAddresses();
                    while (addrs.hasMoreElements()) {
                        InetAddress a = addrs.nextElement();
                        if (a instanceof Inet4Address && !a.isLoopbackAddress()) {
                            if (hotspot) return a.getHostAddress();
                            if (lan == null) lan = a.getHostAddress();
                        }
                    }
                } catch (Throwable ignored) {}
            }
            return lan != null ? lan : "0.0.0.0";
        } catch (Throwable t) {
            return "0.0.0.0";
        }
    }

    private String currentAutoIp() {
        String a = GatewayController.getProxyAutoAddr();
        if (a != null && !a.isEmpty() && !"0.0.0.0".equals(a)) return a;
        return detectAutoIp();
    }

    private void setProxySwitchSilently(boolean checked) {
        proxySwitch.setChecked(checked);
    }

    private void applyProxyNow(final boolean enabled, final int port, final String bindIp) {
        proxyApplying = true;
        updateProxyUi();
        GatewayController.applyProxy(this, enabled, port, bindIp, new Runnable() {
            @Override public void run() {
                proxyApplying = false;
                boolean on = GatewayController.isProxyOn();
                if (enabled && !on) {
                    prefs.edit().putBoolean("proxy_enabled", false).apply();
                    String err = GatewayController.getProxyError();
                    toast(err == null || err.isEmpty() ? t("Không bật được proxy")
                            : t("Không bật được proxy: ") + Lang.dynamic(MainActivity.this, err));
                } else if (enabled) {
                    String addr = GatewayController.getProxyAddr();
                    int p = GatewayController.getProxyPort();
                    toast(t("Proxy đang chạy tại ") + (addr == null || addr.isEmpty() ? "0.0.0.0" : addr) + ":" + p);
                } else {
                    toast("Đã tắt proxy");
                }
                updateUi();
            }
        });
    }

    private void onApplyProxySettings() {
        String ip = readIp();
        if (ip == null) return;
        int port = readPort();
        if (port < 0) return;
        prefs.edit().putInt("proxy_port", port).putString("proxy_ip", ip).apply();
        boolean active = proxySwitch.isChecked() || GatewayController.isProxyOn();
        if (active) {
            prefs.edit().putBoolean("proxy_enabled", true).apply();
            applyProxyNow(true, port, ip);
        } else {
            toast(ip.isEmpty() ? tf("Đã lưu cổng %d (IP tự động)", port) : t("Đã lưu ") + ip + ":" + port);
            updateUi();
        }
    }

    // ------------------------------------------------------------------ state rendering

    private void updateUi() {
        updateHomeUi();
        updateProxyUi();
        updateTopStatus();
        refreshBatteryUi();
    }

    private void updateTopStatus() {
        if (statusDot == null) return;
        boolean active = GatewayController.isActive();
        boolean proxy = GatewayController.isProxyOn();
        boolean starting = "STARTING".equals(GatewayController.getState());
        boolean lit = active || proxy || starting;
        statusDot.setBackground(Ui.circle(lit ? Ui.ACCENT : Ui.MUTED2, this));
        if (statusText != null) {
            if (starting) statusText.setText(t("Đang bật"));
            else if (active) statusText.setText(t("Đang chia sẻ"));
            else if (proxy) statusText.setText(t("Proxy bật"));
            else statusText.setText(t("Chưa bật"));
            statusText.setTextColor(lit ? Ui.TEXT : Ui.MUTED);
        }
    }

    private void applyPrimaryButton(boolean enabled) {
        btnToggle.setBackground(Ui.ripple(this,
                Ui.rounded(enabled ? Ui.ACCENT : Ui.SURFACE2, 14, this), Ui.RIPPLE_DARK, 14));
        btnToggle.setTextColor(enabled ? Ui.BG : Ui.MUTED);
        btnToggle.setAlpha(enabled ? 1f : 0.85f);
        btnToggle.setEnabled(enabled);
    }

    private void updateHomeUi() {
        if (btnToggle == null) return;
        String state = GatewayController.getState();
        boolean active = GatewayController.isActive();
        boolean starting = "STARTING".equals(state);
        boolean error = "ERROR".equals(state);
        String detail = GatewayController.getDetail();

        if (active) {
            heroTitle.setText(t("Đang chia sẻ VPN"));
            heroDetail.setText(detail == null || detail.isEmpty()
                    ? t("Thiết bị kết nối hotspot tự động dùng VPN.") : Lang.dynamic(this, detail));
            heroDetail.setTextColor(Ui.MUTED);
            btnToggle.setText(t("Tắt chia sẻ"));
            btnToggle.setBackground(Ui.ripple(this,
                    Ui.roundedStroke(Ui.SURFACE, Ui.ACCENT, 1, 14, this), Ui.RIPPLE, 14));
            btnToggle.setTextColor(Ui.ACCENT);
            btnToggle.setAlpha(1f);
            btnToggle.setEnabled(true);
        } else if (starting) {
            heroTitle.setText(t("Đang thiết lập…"));
            heroDetail.setText(detail == null || detail.isEmpty()
                    ? t("Đang chuẩn bị TUN và khởi động lại hotspot.") : Lang.dynamic(this, detail));
            heroDetail.setTextColor(Ui.MUTED);
            btnToggle.setText(t("Đang bật…"));
            applyPrimaryButton(false);
        } else if (error) {
            heroTitle.setText(t("Không thể bật chia sẻ"));
            heroDetail.setText(detail == null || detail.isEmpty()
                    ? t("Không bật được chia sẻ.") : Lang.dynamic(this, detail));
            heroDetail.setTextColor(Ui.TEXT);
            btnToggle.setText(t("Thử lại"));
            applyPrimaryButton(true);
        } else {
            heroTitle.setText(t("Chưa bật chia sẻ"));
            heroDetail.setText(t("Bật VPN và Hotspot trên điện thoại, sau đó nhấn nút bên dưới để thiết bị khách tự động dùng VPN."));
            heroDetail.setTextColor(Ui.MUTED);
            btnToggle.setText(t("Bật chia sẻ VPN"));
            applyPrimaryButton(true);
        }

        tvUp.setText(formatBytes(GatewayController.getUp()));
        tvDown.setText(formatBytes(GatewayController.getDown()));
    }

    private void updateProxyUi() {
        if (proxySwitch == null) return;
        boolean on = GatewayController.isProxyOn();
        boolean busy = proxyApplying;
        if (!busy && proxySwitch.isChecked() != on) {
            setProxySwitchSilently(on);
        }
        proxySwitch.setEnabled(!busy);
        btnApply.setEnabled(!busy);
        btnApply.setAlpha(busy ? 0.5f : 1f);

        String autoIp = currentAutoIp();
        if (tvAutoIpHint != null) {
            tvAutoIpHint.setText(tf("Để trống IP để tự động dùng %s.", autoIp));
        }

        int savedPort = prefs.getInt("proxy_port", 7897);
        if (on) {
            int port = GatewayController.getProxyPort();
            if (port <= 0) port = savedPort;
            String addr = GatewayController.getProxyAddr();
            if (addr == null || addr.isEmpty()) addr = autoIp;
            tvProxyAddress.setText(addr + ":" + port);
            tvProxyAddress.setTextColor(Ui.TEXT);
            tvProxyState.setText(t("Đang chạy"));
            tvProxyState.setTextColor(Ui.ACCENT);
            tvProxyHint.setText(t("Nhập địa chỉ này vào cài đặt proxy của thiết bị khách."));
            proxyAddressCard.setBackground(Ui.roundedStroke(Ui.SURFACE, Ui.ACCENT, 1, 16, this));
        } else {
            int port = previewPort();
            String ipShown = editIp == null ? "" : editIp.getText().toString().trim();
            if (ipShown.isEmpty()) ipShown = autoIp;
            tvProxyAddress.setText(ipShown + ":" + port);
            tvProxyAddress.setTextColor(Ui.MUTED);
            String err = GatewayController.getProxyError();
            if (busy) {
                tvProxyState.setText(t("Đang áp dụng…"));
                tvProxyState.setTextColor(Ui.MUTED);
            } else if (err != null && !err.isEmpty()) {
                tvProxyState.setText(t("Lỗi: ") + Lang.dynamic(this, err));
                tvProxyState.setTextColor(Ui.TEXT);
            } else {
                tvProxyState.setText(t("Đang tắt"));
                tvProxyState.setTextColor(Ui.MUTED);
            }
            tvProxyHint.setText(t("Bật proxy để dùng địa chỉ này cho thiết bị khách."));
            proxyAddressCard.setBackground(Ui.rounded(Ui.SURFACE, 16, this));
        }
    }

    private static String formatBytes(long b) {
        if (b < 1024) return b + " B";
        if (b < 1024 * 1024) return String.format("%.1f KB", b / 1024.0);
        if (b < 1024L * 1024 * 1024) return String.format("%.1f MB", b / (1024.0 * 1024.0));
        return String.format("%.2f GB", b / (1024.0 * 1024.0 * 1024.0));
    }

    private int dp(float v) {
        return Ui.dp(this, v);
    }

    private String t(String vi) {
        return Lang.t(this, vi);
    }

    private String tf(String viPattern, Object... args) {
        return Lang.f(this, viPattern, args);
    }

    // ------------------------------------------------------------------ battery optimisation

    private boolean isBatteryExempt() {
        try {
            PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
            return pm != null && pm.isIgnoringBatteryOptimizations(getPackageName());
        } catch (Throwable t) {
            return false;
        }
    }

    private void refreshBatteryUi() {
        if (tvBatteryTitle == null) return;
        boolean exempt = isBatteryExempt();
        tvBatteryTitle.setText(t("Không giới hạn pin"));
        tvBatterySub.setText(t(exempt ? "Đã tắt tối ưu pin" : "Chạm để cấp quyền chạy nền"));
        btnBattery.setText(t(exempt ? "Đã bật" : "Cấp quyền"));
        btnBattery.setTextColor(exempt ? Ui.MUTED2 : Ui.ACCENT);
        if (batteryDot != null) {
            batteryDot.setBackground(Ui.circle(exempt ? Ui.ACCENT : Ui.MUTED2, this));
        }
    }

    private void onBatteryRowClick() {
        if (isBatteryExempt()) {
            toast("Đã tắt tối ưu pin cho VPN Hotspot");
            refreshBatteryUi();
            return;
        }
        showBatteryDialog();
    }

    private void maybeShowBatteryDialog() {
        if (!resumed || batteryPromptedThisRun || batteryDialogShowing) return;
        if (isBatteryExempt()) return;
        batteryPromptedThisRun = true;
        showBatteryDialog();
    }

    private void showBatteryDialog() {
        if (batteryDialogShowing || isFinishing()) return;
        batteryDialogShowing = true;
        showAppDialog("Cấp quyền không giới hạn pin",
                "Để chia sẻ VPN ổn định khi tắt màn hình, hãy cấp quyền không giới hạn pin cho VPN Hotspot.",
                "Cấp quyền",
                new Runnable() {
                    @Override public void run() { requestBatteryExemption(); }
                },
                "Để sau", null);
    }

    private void requestBatteryExemption() {
        try {
            Intent i = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.parse("package:" + getPackageName()));
            startActivity(i);
        } catch (Throwable t) {
            try {
                startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
            } catch (Throwable t2) {
                toast("Không mở được cài đặt pin");
            }
        }
    }

    // ------------------------------------------------------------------ dialogs

    private void showAppDialog(String title, String message, String primaryText,
                               final Runnable onPrimary, String secondaryText,
                               final Runnable onSecondary) {
        final Dialog dialog = new Dialog(this);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(22), dp(22), dp(22), dp(18));
        panel.setBackground(Ui.rounded(Ui.SURFACE, 20, this));

        TextView tvTitle = Ui.tv(this, title, 18, Ui.TEXT, true);
        panel.addView(tvTitle, new LinearLayout.LayoutParams(MATCH, WRAP));
        TextView tvMsg = Ui.tv(this, message, 14, Ui.MUTED, false);
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(MATCH, WRAP);
        mlp.topMargin = dp(10);
        panel.addView(tvMsg, mlp);

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.END);
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(MATCH, WRAP);
        alp.topMargin = dp(20);

        if (secondaryText != null) {
            TextView sec = Ui.tv(this, secondaryText, 14, Ui.MUTED, true);
            sec.setGravity(Gravity.CENTER);
            sec.setPadding(dp(16), dp(11), dp(16), dp(11));
            sec.setClickable(true);
            sec.setFocusable(true);
            sec.setBackground(Ui.ripple(this, Ui.rounded(Ui.SURFACE2, 12, this), Ui.RIPPLE, 12));
            sec.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    dialog.dismiss();
                    if (onSecondary != null) onSecondary.run();
                }
            });
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(WRAP, WRAP);
            slp.rightMargin = dp(10);
            actions.addView(sec, slp);
        }
        TextView pri = Ui.tv(this, primaryText, 14, Ui.BG, true);
        pri.setGravity(Gravity.CENTER);
        pri.setPadding(dp(18), dp(11), dp(18), dp(11));
        pri.setClickable(true);
        pri.setFocusable(true);
        pri.setBackground(Ui.ripple(this, Ui.rounded(Ui.ACCENT, 12, this), Ui.RIPPLE_DARK, 12));
        pri.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                dialog.dismiss();
                if (onPrimary != null) onPrimary.run();
            }
        });
        actions.addView(pri, new LinearLayout.LayoutParams(WRAP, WRAP));
        panel.addView(actions, alp);

        dialog.setContentView(panel);
        dialog.setCanceledOnTouchOutside(true);
        dialog.setOnDismissListener(new DialogInterface.OnDismissListener() {
            @Override public void onDismiss(DialogInterface d) {
                batteryDialogShowing = false;
            }
        });
        Window dw = dialog.getWindow();
        if (dw != null) {
            dw.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            dw.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            WindowManager.LayoutParams lp = dw.getAttributes();
            lp.dimAmount = 0.6f;
            dw.setAttributes(lp);
        }
        dialog.show();
        Window dw2 = dialog.getWindow();
        if (dw2 != null) {
            int width = Math.min(dp(340), getResources().getDisplayMetrics().widthPixels - dp(40));
            dw2.setLayout(width, WRAP);
        }
    }

    // ------------------------------------------------------------------ language

    private void setLanguage(String lang) {
        if (Lang.get(this).equals(lang)) {
            closeDrawer();
            return;
        }
        Lang.set(this, lang);
        recreate();
    }

    // ------------------------------------------------------------------ updates

    private void onUpdateRowClick() {
        if (availableUpdate != null
                && UpdateChecker.isNewer(availableUpdate.version, appVersion())) {
            showUpdateDialog(availableUpdate);
        } else {
            checkForUpdates(true);
        }
    }

    private void checkForUpdates(final boolean manual) {
        if (updateChecking) return;
        updateChecking = true;
        if (manual) {
            if (btnUpdate != null) btnUpdate.setText(t("Đang kiểm tra…"));
            if (tvUpdateSub != null) tvUpdateSub.setText(t("Đang kiểm tra bản cập nhật…"));
        }
        UpdateChecker.check(this, new UpdateChecker.Callback() {
            @Override public void onResult(UpdateChecker.Release release, String error) {
                updateChecking = false;
                if (isFinishing() || isDestroyed()) return;
                String current = appVersion();
                if (error != null || release == null) {
                    availableUpdate = null;
                    if (tvUpdateTitle != null) tvUpdateTitle.setText(t("Kiểm tra cập nhật"));
                    if (tvUpdateSub != null) {
                        tvUpdateSub.setText(tf("Bạn đang dùng phiên bản %s.", current));
                    }
                    if (btnUpdate != null) btnUpdate.setText(t("Kiểm tra"));
                    if (manual) toast("Không kiểm tra được cập nhật");
                    return;
                }
                if (UpdateChecker.isNewer(release.version, current)) {
                    availableUpdate = release;
                    if (tvUpdateTitle != null) tvUpdateTitle.setText(t("Có bản cập nhật mới"));
                    if (tvUpdateSub != null) {
                        tvUpdateSub.setText(tf("Có bản mới v%s", release.version));
                    }
                    if (btnUpdate != null) btnUpdate.setText(t("Tải về"));
                    if (!updateDialogShown) {
                        if (resumed && !batteryDialogShowing) {
                            showUpdateDialog(release);
                        } else {
                            pendingUpdateDialog = true;
                            maybeShowPendingUpdateDialog();
                        }
                    }
                } else {
                    availableUpdate = null;
                    if (tvUpdateTitle != null) tvUpdateTitle.setText(t("Kiểm tra cập nhật"));
                    if (tvUpdateSub != null) {
                        tvUpdateSub.setText(t("Đã là phiên bản mới nhất"));
                    }
                    if (btnUpdate != null) btnUpdate.setText(t("Kiểm tra"));
                    if (manual) toast("Đã là phiên bản mới nhất");
                }
            }
        });
    }

    private void maybeShowPendingUpdateDialog() {
        if (!pendingUpdateDialog || !resumed || availableUpdate == null || updateDialogShown) {
            return;
        }
        if (batteryDialogShowing) {
            handler.postDelayed(new Runnable() {
                @Override public void run() { maybeShowPendingUpdateDialog(); }
            }, 700);
            return;
        }
        pendingUpdateDialog = false;
        showUpdateDialog(availableUpdate);
    }

    private void showUpdateDialog(final UpdateChecker.Release r) {
        if (r == null || isFinishing()) return;
        updateDialogShown = true;
        String body = r.body == null ? "" : r.body.trim();
        if (body.length() > 500) body = body.substring(0, 500) + "…";
        StringBuilder msg = new StringBuilder();
        if (!r.version.isEmpty()) {
            msg.append(tf("Có bản cập nhật mới: v%s", r.version)).append("\n");
        }
        msg.append(tf("Bạn đang dùng phiên bản %s.", appVersion()));
        if (!body.isEmpty()) {
            msg.append("\n\n").append(t("Có gì mới")).append(":\n").append(body);
        }
        showAppDialog("Có bản cập nhật mới", msg.toString(), "Cập nhật ngay",
                new Runnable() {
                    @Override public void run() { startUpdateInstall(r); }
                },
                "Để sau", null);
    }

    private boolean canInstallPackages() {
        try {
            return Build.VERSION.SDK_INT < 26 || getPackageManager().canRequestPackageInstalls();
        } catch (Throwable t) {
            return false;
        }
    }

    private void startUpdateInstall(final UpdateChecker.Release r) {
        if (r == null || downloadingUpdate) return;
        if (r.apkUrl == null || r.apkUrl.isEmpty()) {
            openUpdateUrl(r);
            return;
        }
        if (!canInstallPackages()) {
            showAppDialog("Cấp quyền cài ứng dụng",
                    "Để cài bản cập nhật, hãy cho phép VPN Hotspot cài đặt ứng dụng từ nguồn không xác định.",
                    "Mở cài đặt",
                    new Runnable() {
                        @Override public void run() {
                            pendingInstallUpdate = r;
                            openUnknownSourcesSettings();
                        }
                    },
                    "Để sau", null);
            return;
        }
        downloadAndInstall(r);
    }

    private void openUnknownSourcesSettings() {
        try {
            Intent i = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:" + getPackageName()));
            startActivity(i);
        } catch (Throwable t) {
            try {
                startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES));
            } catch (Throwable t2) {
                pendingInstallUpdate = null;
                toast("Không mở được cài đặt quyền cài ứng dụng");
            }
        }
    }

    private void maybeContinuePendingInstall() {
        if (pendingInstallUpdate == null || downloadingUpdate) return;
        if (canInstallPackages()) {
            UpdateChecker.Release r = pendingInstallUpdate;
            pendingInstallUpdate = null;
            downloadAndInstall(r);
        }
    }

    private Dialog showDownloadDialog() {
        final Dialog dialog = new Dialog(this);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(22), dp(22), dp(22), dp(20));
        panel.setBackground(Ui.rounded(Ui.SURFACE, 20, this));
        panel.addView(Ui.tv(this, "Đang tải bản cập nhật…", 17, Ui.TEXT, true),
                new LinearLayout.LayoutParams(MATCH, WRAP));
        tvDownloadMsg = Ui.tv(this, tf("Đang tải… %d%%", 0), 14, Ui.MUTED, false);
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(MATCH, WRAP);
        mlp.topMargin = dp(8);
        panel.addView(tvDownloadMsg, mlp);
        downloadProgress = new ProgressBar(this, null,
                android.R.attr.progressBarStyleHorizontal);
        downloadProgress.setMax(100);
        downloadProgress.setProgress(0);
        downloadProgress.setProgressTintList(ColorStateList.valueOf(Ui.ACCENT));
        downloadProgress.setProgressBackgroundTintList(ColorStateList.valueOf(Ui.SURFACE2));
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(MATCH, dp(6));
        plp.topMargin = dp(16);
        panel.addView(downloadProgress, plp);
        dialog.setContentView(panel);
        dialog.setCancelable(false);
        dialog.setCanceledOnTouchOutside(false);
        Window dw = dialog.getWindow();
        if (dw != null) {
            dw.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            dw.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            WindowManager.LayoutParams lp = dw.getAttributes();
            lp.dimAmount = 0.6f;
            dw.setAttributes(lp);
        }
        dialog.show();
        Window dw2 = dialog.getWindow();
        if (dw2 != null) {
            int width = Math.min(dp(340), getResources().getDisplayMetrics().widthPixels - dp(40));
            dw2.setLayout(width, WRAP);
        }
        return dialog;
    }

    private void downloadAndInstall(final UpdateChecker.Release r) {
        if (downloadingUpdate) return;
        if (!canInstallPackages()) {
            startUpdateInstall(r);
            return;
        }
        downloadingUpdate = true;
        downloadDialog = showDownloadDialog();
        final String url = r.apkUrl;
        final String safeVersion = r.version == null || r.version.isEmpty() ? "latest" : r.version;
        new Thread(new Runnable() {
            @Override public void run() {
                HttpURLConnection conn = null;
                File outFile = new File(getCacheDir(), "update-" + safeVersion + ".apk");
                String error = null;
                try {
                    URL u = new URL(url);
                    conn = (HttpURLConnection) u.openConnection();
                    conn.setConnectTimeout(15000);
                    conn.setReadTimeout(30000);
                    conn.setRequestProperty("User-Agent", "VPN-Hotspot-App");
                    conn.setInstanceFollowRedirects(true);
                    int code = conn.getResponseCode();
                    if (code != 200) throw new IOException("HTTP " + code);
                    int total = conn.getContentLength();
                    InputStream in = conn.getInputStream();
                    try {
                        FileOutputStream fos = new FileOutputStream(outFile);
                        try {
                            byte[] buf = new byte[16384];
                            long done = 0;
                            long lastReport = 0;
                            int n;
                            while ((n = in.read(buf)) > 0) {
                                fos.write(buf, 0, n);
                                done += n;
                                if (total > 0 && done - lastReport >= 32768) {
                                    lastReport = done;
                                    final int pct = (int) Math.min(100, done * 100 / total);
                                    handler.post(new Runnable() {
                                        @Override public void run() {
                                            if (tvDownloadMsg != null) {
                                                tvDownloadMsg.setText(tf("Đang tải… %d%%", pct));
                                            }
                                            if (downloadProgress != null) {
                                                downloadProgress.setProgress(pct);
                                            }
                                        }
                                    });
                                }
                            }
                        } finally {
                            try { fos.close(); } catch (Throwable ignored) {}
                        }
                    } finally {
                        try { in.close(); } catch (Throwable ignored) {}
                    }
                    if (outFile.length() <= 0) throw new IOException("empty file");
                } catch (Throwable t) {
                    error = t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage();
                    Log.w("VpgUpdate", "download failed", t);
                } finally {
                    if (conn != null) {
                        try { conn.disconnect(); } catch (Throwable ignored) {}
                    }
                }
                final String ferr = error;
                handler.post(new Runnable() {
                    @Override public void run() {
                        downloadingUpdate = false;
                        if (downloadDialog != null && downloadDialog.isShowing()) {
                            try { downloadDialog.dismiss(); } catch (Throwable ignored) {}
                        }
                        downloadDialog = null;
                        tvDownloadMsg = null;
                        downloadProgress = null;
                        if (isFinishing() || isDestroyed()) return;
                        if (ferr != null) {
                            toast(t("Tải bản cập nhật thất bại") + ": " + ferr);
                            return;
                        }
                        if (outFile.length() > 0) installApk(outFile);
                    }
                });
            }
        }, "update-download").start();
    }

    private void installApk(File file) {
        try {
            PackageInstaller installer = getPackageManager().getPackageInstaller();
            PackageInstaller.SessionParams params = new PackageInstaller.SessionParams(
                    PackageInstaller.SessionParams.MODE_FULL_INSTALL);
            params.setAppPackageName(getPackageName());
            params.setSize(file.length());
            int sessionId = installer.createSession(params);
            PackageInstaller.Session session = installer.openSession(sessionId);
            try {
                FileInputStream in = new FileInputStream(file);
                try {
                    OutputStream out = session.openWrite("base.apk", 0, file.length());
                    try {
                        byte[] buf = new byte[65536];
                        int n;
                        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                        session.fsync(out);
                    } finally {
                        try { out.close(); } catch (Throwable ignored) {}
                    }
                } finally {
                    try { in.close(); } catch (Throwable ignored) {}
                }
                Intent result = new Intent(this, InstallResultReceiver.class);
                PendingIntent pi = PendingIntent.getBroadcast(this, sessionId, result,
                        PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_MUTABLE);
                session.commit(pi.getIntentSender());
            } finally {
                try { session.close(); } catch (Throwable ignored) {}
            }
        } catch (Throwable t) {
            Log.w("VpgUpdate", "install failed", t);
            toast(t("Không mở được trình cài đặt") + ": "
                    + (t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage()));
        }
    }

    private void openUpdateUrl(UpdateChecker.Release r) {
        String url = r != null && r.apkUrl != null && !r.apkUrl.isEmpty()
                ? r.apkUrl : (r != null ? r.htmlUrl : "");
        if (url == null || url.isEmpty()) url = UpdateChecker.RELEASES_URL;
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (Throwable t) {
            toast("Không mở được liên kết: " + t.getMessage());
        }
    }

    private void toast(String msg) {
        Toast.makeText(this, Lang.dynamic(this, msg == null ? "" : msg), Toast.LENGTH_SHORT).show();
    }
}
