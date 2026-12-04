package com.suntek.face.demo;

import android.Manifest;
import android.app.Activity;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.suntek.face.sdk.IpMode;
import com.suntek.face.sdk.NetworkConfig;
import com.suntek.face.sdk.SuntekFaceDevice;

import java.io.File;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Module 7: Ethernet / Wi-Fi / Bluetooth status and silent APK install + broadcast receiver panel.
 */
final class NetworkInstallPanel {
    private final Activity activity;
    private final LinearLayout rootView;
    private final TextView outView;
    private final EditText apkPathEdit;
    private final Button btnPkgReceiver;

    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "NetInstallWorker");
        t.setDaemon(true);
        return t;
    });
    private volatile boolean destroyed = false;
    private BroadcastReceiver pkgInstallReceiver;

    NetworkInstallPanel(Activity activity) {
        this.activity = activity;

        rootView = new LinearLayout(activity);
        rootView.setOrientation(LinearLayout.VERTICAL);

        final String readyText = DemoI18n.t("等待网络或静默安装操作...", "Ready for network & install actions...");
        UiKit.PinnedOutputCard pinnedOut = UiKit.makePinnedOutputCard(
                activity,
                DemoI18n.t("网络 / 安装输出（置顶）", "Network / Install Output (Pinned)"),
                DemoI18n.t("清空", "Clear"),
                v -> setOutput(readyText));
        outView = pinnedOut.outputView;
        outView.setText(readyText);
        rootView.addView(pinnedOut.root);

        ScrollView scrollRoot = new ScrollView(activity);
        scrollRoot.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1.0f));
        LinearLayout body = new LinearLayout(activity);
        body.setOrientation(LinearLayout.VERTICAL);
        scrollRoot.addView(body);
        rootView.addView(scrollRoot);

        // Card 1: Network & Bluetooth
        LinearLayout netCard = UiKit.makeCard(activity);
        netCard.addView(UiKit.makeSectionHeader(
                activity,
                DemoI18n.t("以太网 / Wi-Fi / 蓝牙状态检查", "Ethernet / Wi-Fi / Bluetooth Status"),
                DemoI18n.t(
                        "读取 SDK 有线以太网开关与 DHCP/静态 IP 配置，同时联合查询 Android 原生 Wi-Fi 与蓝牙状态（Android 12+ 自动检测 BLUETOOTH_CONNECT 权限）。",
                        "Queries SDK Ethernet state and IpConfig alongside native WifiManager & BluetoothAdapter (checks BLUETOOTH_CONNECT on API 31+).")));

        LinearLayout netRow = UiKit.makeRow(activity);
        Button btnNet = UiKit.makeButton(activity, DemoI18n.t("刷新网络与蓝牙状态", "Refresh Net & BT State"), UiKit.ACCENT_BLUE, 1f);
        netRow.addView(btnNet);
        netCard.addView(netRow);
        body.addView(netCard);

        // Card 2: Silent APK Install
        LinearLayout apkCard = UiKit.makeCard(activity);
        apkCard.addView(UiKit.makeSectionHeader(
                activity,
                DemoI18n.t("APK 静默安装 & 安装结果广播监听", "Silent APK Install & Broadcast Receiver"),
                DemoI18n.t(
                        "先开启 ACTION_PACKAGE_ADDED / REPLACED 动态广播接收（Android 13+ 带 RECEIVER_EXPORTED），再下发 installApk(path) 验证静默升级回调。",
                        "Registers PACKAGE_ADDED / REPLACED receiver (RECEIVER_EXPORTED on API 33+), then submits SDK installApk(path) to verify completion.")));

        apkPathEdit = UiKit.makeEditText(
                activity,
                DemoI18n.t("输入设备上存在的 APK 绝对路径", "Absolute APK file path on device"),
                "/data/local/tmp/test.apk");
        apkCard.addView(apkPathEdit);

        LinearLayout apkRow = UiKit.makeRow(activity);
        btnPkgReceiver = UiKit.makeButton(activity, DemoI18n.t("开启安装广播监听", "Start Pkg Receiver"), UiKit.ACCENT_TEAL, 1f);
        Button btnInstall = UiKit.makeButton(activity, DemoI18n.t("触发静默安装", "Trigger Install"), UiKit.BTN_NEUTRAL, 1f);
        apkRow.addView(btnPkgReceiver);
        apkRow.addView(btnInstall);
        apkCard.addView(apkRow);
        body.addView(apkCard);

        btnNet.setOnClickListener(v -> runBg(this::queryNetworkState));
        btnPkgReceiver.setOnClickListener(v -> togglePkgReceiver());
        btnInstall.setOnClickListener(v -> {
            final String path = apkPathEdit.getText().toString().trim();
            runBg(() -> triggerSilentInstall(path));
        });
    }

    View getView() {
        return rootView;
    }

    void onDestroy() {
        destroyed = true;
        if (pkgInstallReceiver != null) {
            try {
                activity.unregisterReceiver(pkgInstallReceiver);
            } catch (Throwable ignored) {
            }
            pkgInstallReceiver = null;
        }
        worker.shutdownNow();
    }

    private void queryNetworkState() throws Exception {
        SuntekFaceDevice dev = SuntekFaceDevice.getInstance();
        boolean ethOpen = dev.isEthernetOpen();
        IpMode ipMode = dev.getIpMode();
        NetworkConfig cfg = dev.getIpConfig();
        WifiManager wm = (WifiManager) activity.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
        BluetoothManager bm = (BluetoothManager) activity.getSystemService(Context.BLUETOOTH_SERVICE);
        BluetoothAdapter bt = bm != null ? bm.getAdapter() : null;

        String btDesc = DemoI18n.t("无", "none");
        if (bt != null) {
            boolean canReadBtName = Build.VERSION.SDK_INT < 31
                    || activity.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)
                    == PackageManager.PERMISSION_GRANTED;
            if (canReadBtName) {
                btDesc = bt.getName() + (bt.isEnabled()
                        ? DemoI18n.t("(已启用)", "(enabled)")
                        : DemoI18n.t("(未启用)", "(disabled)"));
            } else {
                btDesc = DemoI18n.t("已就绪(未授 BLUETOOTH_CONNECT 权限，跳过读取名称)",
                        "ready (BLUETOOTH_CONNECT not granted, skipped name read)");
            }
        }
        setOutput(String.format(Locale.US,
                DemoI18n.t("以太网开启=%s | 模式=%s | 配置=%s\nWi-Fi开启=%s | 蓝牙=%s",
                        "Ethernet=%s | Mode=%s | Config=%s\nWi-Fi=%s | Bluetooth=%s"),
                ethOpen, ipMode, cfg,
                wm != null && wm.isWifiEnabled(), btDesc));
    }

    private void togglePkgReceiver() {
        if (pkgInstallReceiver != null) {
            activity.unregisterReceiver(pkgInstallReceiver);
            pkgInstallReceiver = null;
            btnPkgReceiver.setText(DemoI18n.t("开启安装广播监听", "Start Pkg Receiver"));
            UiKit.setButtonBg(btnPkgReceiver, UiKit.ACCENT_TEAL);
            setOutput(DemoI18n.t("已停止安装广播监听", "Package install receiver stopped"));
        } else {
            BroadcastReceiver candidate = new BroadcastReceiver() {
                @Override
                public void onReceive(Context context, Intent intent) {
                    String action = intent.getAction();
                    String pkg = intent.getData() != null ? intent.getData().getSchemeSpecificPart() : "";
                    setOutput(DemoI18n.t("📦 收到安装结果广播: ", "📦 Package broadcast: ") + action + " | package=" + pkg);
                }
            };
            IntentFilter filter = new IntentFilter();
            filter.addAction(Intent.ACTION_PACKAGE_ADDED);
            filter.addAction(Intent.ACTION_PACKAGE_REPLACED);
            filter.addDataScheme("package");
            if (Build.VERSION.SDK_INT >= 33) {
                activity.registerReceiver(candidate, filter, Context.RECEIVER_EXPORTED);
            } else {
                activity.registerReceiver(candidate, filter);
            }
            pkgInstallReceiver = candidate;
            btnPkgReceiver.setText(DemoI18n.t("停止安装广播监听", "Stop Pkg Receiver"));
            UiKit.setButtonBg(btnPkgReceiver, UiKit.ACCENT_AMBER);
            setOutput(DemoI18n.t("✅ 已开启 ACTION_PACKAGE_ADDED / REPLACED 广播监听，可配合静默安装确认结果",
                    "✅ Listening for ACTION_PACKAGE_ADDED / REPLACED broadcasts"));
        }
    }

    private void triggerSilentInstall(String path) throws Exception {
        if (path.isEmpty()) {
            setOutput(DemoI18n.t("⚠️ 请输入有效的 APK 文件路径", "⚠️ Enter a valid APK path"));
            return;
        }
        File f = new File(path);
        if (!f.isFile()) {
            setOutput(DemoI18n.t("⚠️ 文件不存在: " + path + "（请先 push 测试 APK 或修改路径）",
                    "⚠️ File not found: " + path + " (push a test APK or edit path)"));
            return;
        }
        SuntekFaceDevice.getInstance().installApk(path);
        setOutput(DemoI18n.t("✅ 已提交 installApk(" + path + ")，请关注上方安装结果广播回调",
                "✅ Submitted installApk(" + path + "); watch pinned output above for install broadcast"));
    }

    private interface ThrowingTask {
        void run() throws Exception;
    }

    private void runBg(final ThrowingTask task) {
        if (destroyed) {
            return;
        }
        try {
            worker.execute(() -> {
                if (destroyed) {
                    return;
                }
                try {
                    task.run();
                } catch (Throwable th) {
                    setOutput(DemoI18n.t("❌ 异常: ", "❌ Error: ") + th.getMessage());
                }
            });
        } catch (RuntimeException ignored) {
        }
    }

    private void setOutput(final String text) {
        if (destroyed) {
            return;
        }
        activity.runOnUiThread(() -> {
            if (!destroyed) {
                outView.setText(text);
            }
        });
    }
}
