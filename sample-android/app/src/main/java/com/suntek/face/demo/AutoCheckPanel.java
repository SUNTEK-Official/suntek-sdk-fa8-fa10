package com.suntek.face.demo;

import android.app.Activity;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.graphics.ImageFormat;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbManager;
import android.media.AudioManager;
import android.media.audiofx.AcousticEchoCanceler;
import android.media.audiofx.NoiseSuppressor;
import android.net.wifi.WifiManager;
import android.nfc.NfcAdapter;
import android.os.Build;
import android.os.RemoteException;
import android.os.SystemClock;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import android.util.Log;
import android.util.Size;
import android.view.InputDevice;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.suntek.face.sdk.AlarmConfig;
import com.suntek.face.sdk.AlarmCycleType;
import com.suntek.face.sdk.Callbacks;
import com.suntek.face.sdk.GpioMode;
import com.suntek.face.sdk.GpioPin;
import com.suntek.face.sdk.GpioState;
import com.suntek.face.sdk.HardwareFeature;
import com.suntek.face.sdk.IpMode;
import com.suntek.face.sdk.LightType;
import com.suntek.face.sdk.NavBarMode;
import com.suntek.face.sdk.NetworkConfig;
import com.suntek.face.sdk.RotationDegree;
import com.suntek.face.sdk.ScreenType;
import com.suntek.face.sdk.SdkBuildInfo;
import com.suntek.face.sdk.StatusBarMode;
import com.suntek.face.sdk.StorageVolume;
import com.suntek.face.sdk.SuntekFaceDevice;
import com.suntek.face.sdk.WiegandFormat;
import com.suntek.face.sdk.WiegandMode;

import java.io.File;
import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Module 1: One-tap automated self-check suite (19 groups covering SUNTEK Face Terminal SDK + native capabilities).
 * <p>
 * Reference for customers: demonstrates standard call sequencing, thread-safe listeners, and
 * strict finally restoration. Skips setAppKeepLive to avoid FW-03 on current Android 14 firmware.
 */
final class AutoCheckPanel {
    private static final String TAG = "FACE_SDK_DEMO";
    private static final int MAX_LOG_LINES = 400;

    private final Activity activity;
    private final LinearLayout rootView;
    private final ScrollView scrollView;
    private final TextView reportView;
    private final TextView passChip;
    private final TextView failChip;
    private final TextView skipChip;
    private final ArrayDeque<String> logLines = new ArrayDeque<>();
    private final StringBuilder fullReportForFile = new StringBuilder();
    private final AtomicBoolean busy = new AtomicBoolean(false);
    private final AtomicBoolean destroyed = new AtomicBoolean(false);
    private final Runnable onFinishedCallback;

    AutoCheckPanel(Activity activity, Runnable onFinishedCallback) {
        this.activity = activity;
        this.onFinishedCallback = onFinishedCallback;

        rootView = new LinearLayout(activity);
        rootView.setOrientation(LinearLayout.VERTICAL);

        LinearLayout introCard = UiKit.makeCard(activity);
        introCard.addView(UiKit.makeSectionHeader(
                activity,
                DemoI18n.t("自动化实机自检套件 (19组)", "Automated Self-Check Suite (19 Groups)"),
                DemoI18n.t(
                        "按顺序验证 SDK 核心能力（设备信息、GPIO/继电器、补光灯、韦根、定时开关机）及外设（串口/HID、音频、Wi-Fi/BLE、双摄、安装广播）。测试会短暂点动门禁继电器 RELAY(20) 并自动复位还原。",
                        "Sequentially tests core SDK APIs (device info, GPIO/relay, fill LEDs, Wiegand, alarms) and native hardware (UART/HID, audio, Wi-Fi/BLE, dual cameras, package broadcast). Briefly pulses RELAY(20) and restores it afterward.")));

        LinearLayout row1 = UiKit.makeRow(activity);
        Button btnRunAll = UiKit.makeButton(activity,
                DemoI18n.t("一键全项自检 (19组)", "Run All Checks (19)"), UiKit.ACCENT_BLUE, 1.2f);
        Button btnExtOnly = UiKit.makeButton(activity,
                DemoI18n.t("仅测外设/串口", "External & UART Only"), UiKit.ACCENT_TEAL, 1.0f);
        row1.addView(btnRunAll);
        row1.addView(btnExtOnly);
        introCard.addView(row1);

        LinearLayout row2 = UiKit.makeRow(activity);
        passChip = UiKit.makeStatusChip(activity, DemoI18n.t("通过: 0", "PASS: 0"),
                UiKit.CHIP_GREEN_BG, UiKit.CHIP_GREEN_FG);
        failChip = UiKit.makeStatusChip(activity, DemoI18n.t("失败: 0", "FAIL: 0"),
                UiKit.CHIP_NEUTRAL_BG, UiKit.CHIP_NEUTRAL_FG);
        skipChip = UiKit.makeStatusChip(activity, DemoI18n.t("跳过: 0", "SKIP: 0"),
                UiKit.CHIP_NEUTRAL_BG, UiKit.CHIP_NEUTRAL_FG);

        int chipGap = UiKit.dp(activity, 6);
        LinearLayout.LayoutParams c1 = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        c1.rightMargin = chipGap;
        passChip.setLayoutParams(c1);
        LinearLayout.LayoutParams c2 = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        c2.rightMargin = chipGap;
        failChip.setLayoutParams(c2);
        LinearLayout.LayoutParams c3 = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        c3.rightMargin = chipGap;
        skipChip.setLayoutParams(c3);

        View spacer = new View(activity);
        spacer.setLayoutParams(new LinearLayout.LayoutParams(0, 0, 1f));
        Button btnClear = UiKit.makeButton(activity, DemoI18n.t("清空日志", "Clear Log"), UiKit.BTN_NEUTRAL, 0f);

        row2.addView(passChip);
        row2.addView(failChip);
        row2.addView(skipChip);
        row2.addView(spacer);
        row2.addView(btnClear);
        introCard.addView(row2);
        rootView.addView(introCard);

        scrollView = new ScrollView(activity);
        LinearLayout.LayoutParams svLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1.0f);
        scrollView.setLayoutParams(svLp);
        reportView = UiKit.createMonospaceLogView(activity, scrollView);
        rootView.addView(scrollView);

        btnRunAll.setOnClickListener(v -> triggerSuite(true));
        btnExtOnly.setOnClickListener(v -> triggerSuite(false));
        btnClear.setOnClickListener(v -> clearReport());

        appendLog(DemoI18n.t(
                "就绪：点击「一键全项自检」验证 SDK v" + SdkBuildInfo.SDK_VERSION
                        + "（注：自检过程会短暂点动 RELAY(20) 门禁继电器并自动复位还原）。",
                "Ready: tap 'Run All Checks' to verify SDK v" + SdkBuildInfo.SDK_VERSION
                        + " (note: briefly pulses door relay RELAY(20) and restores it)."));
    }

    View getView() {
        return rootView;
    }

    void onDestroy() {
        destroyed.set(true);
    }

    void triggerSuite(final boolean includeSdkCore) {
        if (destroyed.get()) {
            return;
        }
        if (!busy.compareAndSet(false, true)) {
            appendLog(DemoI18n.t("自检已在运行中，请稍候...", "Self-check already running, please wait..."));
            return;
        }
        clearReport();
        Thread t = new Thread(() -> {
            try {
                runSuite(includeSdkCore);
            } catch (Throwable th) {
                appendLog(DemoI18n.t("❌ 自检发生未捕获异常：", "❌ Uncaught error during self-check: ")
                        + Log.getStackTraceString(th));
            } finally {
                if (!destroyed.get()) {
                    appendLog(DemoI18n.t("=== 全部自检完成 ===", "=== All Checks Finished ==="));
                } else {
                    Log.i(TAG, "=== Self-check aborted safely on exit ===");
                }
                saveReportFile();
                if (!destroyed.get() && onFinishedCallback != null) {
                    onFinishedCallback.run();
                }
                busy.set(false);
            }
        }, "AutoCheckSuite");
        t.setDaemon(true);
        t.start();
    }

    private void runSuite(boolean includeSdkCore) {
        final AtomicInteger pass = new AtomicInteger();
        final AtomicInteger fail = new AtomicInteger();
        final AtomicInteger skip = new AtomicInteger();
        updateChips(0, 0, 0);

        appendLog(includeSdkCore
                ? DemoI18n.t("=== SUNTEK Face Terminal SDK + 外部原生能力 全项实机自检报告 ===",
                        "=== SUNTEK Face Terminal SDK + Native Capabilities Full Device Report ===")
                : DemoI18n.t("=== 外部原生能力专项体检报告 ===",
                        "=== External & Native Hardware Check Report ==="));
        appendLog(DemoI18n.t("SDK版本=", "SDK=") + SdkBuildInfo.SDK_VERSION
                + DemoI18n.t(" | 适配基线=", " | Target=") + SdkBuildInfo.TARGET_FIRMWARE);
        appendLog(DemoI18n.t("实机型号=", "Model=") + Build.MODEL
                + DemoI18n.t(" | 实机固件=", " | Display=") + Build.DISPLAY
                + DemoI18n.t(" | 测试包名=", " | Pkg=") + activity.getPackageName()
                + " | UID=" + android.os.Process.myUid());

        if (includeSdkCore && !destroyed.get()) {
            runSdkCoreSuite(pass, fail, skip);
        }
        if (!destroyed.get()) {
            runExternalCapabilitiesSuite(pass, fail, skip);
        }
        printSummary(pass.get(), fail.get(), skip.get());
    }

    private void runSdkCoreSuite(AtomicInteger pass, AtomicInteger fail, AtomicInteger skip) {
        SuntekFaceDevice dev = SuntekFaceDevice.getInstance();

        // 1. Service & compatibility
        if (destroyed.get()) return;
        appendLog(DemoI18n.t("\n[1] 服务连接与版本校验", "\n[1] Service Binding & Version Check"));
        boolean avail = SuntekFaceDevice.isAvailable();
        record(pass, fail, skip, avail,
                DemoI18n.t("连接 suntek 服务 (", "Bind suntek service (") + SuntekFaceDevice.getBoundInterfaceName() + ")");
        if (!avail) {
            appendLog(DemoI18n.t("严重：未发现 suntek 服务，SDK 核心用例终止。",
                    "CRITICAL: suntek service unavailable, aborting core SDK checks."));
            return;
        }
        try {
            float api = dev.getApiVersion();
            boolean compat = dev.isFirmwareCompatible();
            record(pass, fail, skip, compat && api >= SdkBuildInfo.MIN_API_VERSION,
                    String.format(Locale.US, DemoI18n.t("API版本=%.1f, 兼容性=%s", "apiVersion=%.1f, compatible=%s"),
                            api, compat));
        } catch (Throwable t) {
            record(pass, fail, skip, false, DemoI18n.t("读取API版本异常: ", "Read API version error: ") + t.getMessage());
        }

        // 2. Identity & read-only info
        if (destroyed.get()) return;
        appendLog(DemoI18n.t("\n[2] 设备基础信息只读读取", "\n[2] Read-Only Device Identity & Info"));
        try {
            String sn = dev.getSerialNo();
            String board = dev.getBoardModel();
            String prod = dev.getProductModel();
            String mac = dev.getEthernetMAC();
            String imei = dev.getIMEI();
            String lcd = dev.getLcdParams();
            boolean isRoot = dev.isRoot();
            boolean aux = dev.isAuxScreenSupported();
            Map<String, String> apps = dev.get3rdAppInfo();
            boolean ok = sn != null && !sn.isEmpty() && board != null;
            record(pass, fail, skip, ok,
                    String.format(Locale.US,
                            DemoI18n.t("SN=%s, 主板=%s, 产品=%s, MAC=%s, IMEI=%s, isRoot=%s, 副屏=%s, 第三方App数=%d, LcdParam长度=%d",
                                    "SN=%s, board=%s, product=%s, MAC=%s, IMEI=%s, isRoot=%s, aux=%s, 3rdApps=%d, lcdLen=%d"),
                            sn, board, prod, mac, imei, isRoot, aux, apps.size(), lcd != null ? lcd.length() : 0));
        } catch (Throwable t) {
            record(pass, fail, skip, false, DemoI18n.t("基础信息读取失败: ", "Device info failed: ") + t.getMessage());
        }

        // 3. Storage & network read-only
        if (destroyed.get()) return;
        appendLog(DemoI18n.t("\n[3] 存储与网络只读读取", "\n[3] Read-Only Storage & Network Config"));
        try {
            List<StorageVolume> vols = dev.getStorageInfos();
            boolean ethOpen = dev.isEthernetOpen();
            IpMode ipMode = dev.getIpMode();
            NetworkConfig ipCfg = dev.getIpConfig();
            List<String> mods4g = dev.get4GModuleNames();
            List<String> modsGps = dev.getGPSModuleNames();
            record(pass, fail, skip, vols != null && !vols.isEmpty(),
                    String.format(Locale.US,
                            DemoI18n.t("存储卷数=%d (%s) | 以太网开启=%s | IpMode=%s | IP=%s | 4G=%d | GPS=%d",
                                    "volumes=%d (%s) | ethOpen=%s | IpMode=%s | IP=%s | 4G=%d | GPS=%d"),
                            vols != null ? vols.size() : 0,
                            vols != null && !vols.isEmpty() ? vols.get(0).toString() : DemoI18n.t("无", "none"),
                            ethOpen, ipMode, ipCfg, mods4g.size(), modsGps.size()));
        } catch (Throwable t) {
            record(pass, fail, skip, false, DemoI18n.t("存储/网络读取失败: ", "Storage/net failed: ") + t.getMessage());
        }

        // 4. Feature & GPIO/Light discovery
        if (destroyed.get()) return;
        appendLog(DemoI18n.t("\n[4] 硬件特性与引脚探测", "\n[4] Hardware Features & GPIO/Light Discovery"));
        List<Integer> supportedLights = new ArrayList<>();
        try {
            boolean hasRtc = dev.isFeatureSupported(HardwareFeature.RTC);
            boolean hasWg = dev.isFeatureSupported(HardwareFeature.WIEGAND);
            boolean hasWdt = dev.isFeatureSupported(HardwareFeature.WATCHDOG);
            boolean hasCash = dev.isFeatureSupported(HardwareFeature.CASHBOX_0);

            List<String> gpioDesc = new ArrayList<>();
            for (int pin = 0; pin <= GpioPin.USB_10; pin++) {
                if (dev.isGpioSupport(pin)) {
                    gpioDesc.add(dev.getGpioName(pin) + "(" + pin + ")");
                }
            }
            for (LightType lt : LightType.values()) {
                if (dev.isLightSupported(lt)) {
                    supportedLights.add(lt.value);
                }
            }
            record(pass, fail, skip, hasRtc && hasWg && hasWdt && dev.isGpioSupport(GpioPin.RELAY),
                    String.format(Locale.US,
                            DemoI18n.t("RTC=%s Wiegand=%s WDT=%s Cashbox0=%s | 已启用引脚(%d)=%s | 支持灯=%s",
                                    "RTC=%s Wiegand=%s WDT=%s Cashbox0=%s | pins(%d)=%s | lights=%s"),
                            hasRtc, hasWg, hasWdt, hasCash, gpioDesc.size(), gpioDesc, supportedLights));
        } catch (Throwable t) {
            record(pass, fail, skip, false, DemoI18n.t("特性/引脚探测失败: ", "Feature/GPIO probe failed: ") + t.getMessage());
        }

        // 5. RELAY(20) write/readback with strict finally restore
        if (destroyed.get()) return;
        appendLog(DemoI18n.t("\n[5] 继电器 RELAY(20) 写入回读与还原", "\n[5] RELAY(20) Write/Readback & Restore"));
        Integer origRelayState = null;
        try {
            int origMode = dev.getGpioModeValue(GpioPin.RELAY);
            String recoveredTag = "";
            if (origMode != GpioMode.OUTPUT.value) {
                boolean switched = dev.setGpioMode(GpioPin.RELAY, GpioMode.OUTPUT);
                int postMode = dev.getGpioModeValue(GpioPin.RELAY);
                recoveredTag = DemoI18n.t(
                        " (原mode=" + origMode + "已切OUTPUT:" + switched + "->mode=" + postMode + ")",
                        " (origMode=" + origMode + "->OUTPUT:" + switched + ",mode=" + postMode + ")");
            }
            origRelayState = dev.readGpio(GpioPin.RELAY);
            int mode = dev.getGpioModeValue(GpioPin.RELAY);
            boolean w1 = dev.writeGpio(GpioPin.RELAY, GpioState.HIGH);
            int v1 = dev.readGpio(GpioPin.RELAY);
            SystemClock.sleep(120);
            boolean w2 = dev.writeGpio(GpioPin.RELAY, origRelayState == 1 ? GpioState.HIGH : GpioState.LOW);
            int v2 = dev.readGpio(GpioPin.RELAY);
            record(pass, fail, skip, w1 && w2 && mode == GpioMode.OUTPUT.value && v1 == 1 && v2 == origRelayState,
                    String.format(Locale.US,
                            DemoI18n.t("原值=%d(mode=%d)%s -> 置HIGH写=%s 读=%d -> 还原写=%s 读=%d",
                                    "orig=%d(mode=%d)%s -> HIGH write=%s read=%d -> restore write=%s read=%d"),
                            origRelayState, mode, recoveredTag, w1, v1, w2, v2));
        } catch (Throwable t) {
            record(pass, fail, skip, false, DemoI18n.t("继电器测试异常: ", "Relay test error: ") + t.getMessage());
        } finally {
            if (origRelayState != null) {
                try {
                    dev.writeGpio(GpioPin.RELAY, origRelayState == 1 ? GpioState.HIGH : GpioState.LOW);
                } catch (Throwable ignored) {
                }
            }
        }

        // 6. LEDs (15..19) write/readback & finally restore
        if (destroyed.get()) return;
        appendLog(DemoI18n.t("\n[6] 补光/指示灯读写闭环与还原", "\n[6] Indicator & Fill LEDs Roundtrip & Restore"));
        if (supportedLights.isEmpty()) {
            recordSkip(pass, fail, skip, DemoI18n.t("本机无支持灯光通道", "No supported light channels on device"));
        } else {
            for (int pin : supportedLights) {
                if (destroyed.get()) break;
                LightType lt = LightType.fromValue(pin);
                int origB = -1;
                try {
                    origB = dev.getLightBrightness(pin);
                    boolean isBinaryGpioLed = (pin == GpioPin.LIGHT_RED || pin == GpioPin.LIGHT_GREEN);
                    int target = isBinaryGpioLed ? (origB == 0 ? 255 : 0) : (origB == 120 ? 60 : 120);
                    dev.setLightBrightness(pin, target);
                    SystemClock.sleep(60);
                    int readBack = dev.getLightBrightness(pin);
                    dev.setLightBrightness(pin, origB);
                    SystemClock.sleep(40);
                    int restored = dev.getLightBrightness(pin);
                    record(pass, fail, skip, (readBack == target) && (restored == origB),
                            String.format(Locale.US,
                                    DemoI18n.t("%s(pin=%d): 原=%d -> 设=%d 读=%d -> 还原=%d",
                                            "%s(pin=%d): orig=%d -> set=%d read=%d -> restored=%d"),
                                    lt != null ? lt.name() : "LIGHT", pin, origB, target, readBack, restored));
                } catch (Throwable t) {
                    record(pass, fail, skip, false,
                            DemoI18n.t("灯 pin=", "LED pin=") + pin + DemoI18n.t(" 测试失败: ", " test failed: ") + t.getMessage());
                } finally {
                    if (origB >= 0) {
                        try {
                            dev.setLightBrightness(pin, origB);
                        } catch (Throwable ignored) {
                        }
                    }
                }
            }
        }

        // 7. Multiplexed IGpioListener callback roundtrip
        if (destroyed.get()) return;
        appendLog(DemoI18n.t("\n[7] 原生 IGpioListener 注册/电平变化回调/注销",
                "\n[7] IGpioListener Register / Edge Callback / Unregister"));
        Integer origRelayGpio = null;
        Callbacks.GpioListener gpioListener = null;
        try {
            if (dev.getGpioModeValue(GpioPin.RELAY) != GpioMode.OUTPUT.value) {
                dev.setGpioMode(GpioPin.RELAY, GpioMode.OUTPUT);
            }
            origRelayGpio = dev.readGpio(GpioPin.RELAY);
            CountDownLatch latch = new CountDownLatch(1);
            final StringBuffer cbInfo = new StringBuffer();
            gpioListener = (pin, oldVal, newVal) -> {
                if (cbInfo.length() == 0) {
                    cbInfo.append(String.format(Locale.US, "pin=%d %d->%d", pin, oldVal, newVal));
                }
                latch.countDown();
            };
            dev.registerGpioListener(GpioPin.RELAY, gpioListener);
            SystemClock.sleep(80);
            int toggled = (origRelayGpio == 1) ? 0 : 1;
            dev.writeGpio(GpioPin.RELAY, toggled);
            boolean fired = latch.await(1500, TimeUnit.MILLISECONDS);
            dev.unregisterGpioListener(GpioPin.RELAY, gpioListener);
            gpioListener = null;
            dev.writeGpio(GpioPin.RELAY, origRelayGpio);
            record(pass, fail, skip, fired,
                    fired ? DemoI18n.t("原生回调触发成功 (", "Native callback fired (") + cbInfo
                            + DemoI18n.t(") 且已还原注销", ") & restored/unregistered")
                            : DemoI18n.t("等待原生 GPIO 回调超时(1.5s)", "Timeout waiting for GPIO callback (1.5s)"));
        } catch (Throwable t) {
            record(pass, fail, skip, false, DemoI18n.t("原生 GPIO 监听测试异常: ", "GPIO listener error: ") + t.getMessage());
        } finally {
            if (gpioListener != null) {
                try {
                    dev.unregisterGpioListener(GpioPin.RELAY, gpioListener);
                } catch (Throwable ignored) {
                }
            }
            if (origRelayGpio != null) {
                try {
                    dev.writeGpio(GpioPin.RELAY, origRelayGpio);
                } catch (Throwable ignored) {
                }
            }
        }

        // 8. NavBar & StatusBar roundtrip preserving FOREVER modes
        if (destroyed.get()) return;
        appendLog(DemoI18n.t("\n[8] 导航栏与状态栏显隐控制及精准还原",
                "\n[8] Navigation & Status Bar Visibility Roundtrip"));
        Integer origNav = null;
        try {
            origNav = dev.getNavigationBarVisibilityValue();
            boolean wasHidden = (origNav == NavBarMode.HIDE.value
                    || origNav == NavBarMode.HIDE_ALWAYS.value
                    || origNav == NavBarMode.HIDE_FOREVER.value
                    || origNav == NavBarMode.HIDE_ALWAYS_FOREVER.value);
            NavBarMode testMode = wasHidden ? NavBarMode.SHOW : NavBarMode.HIDE;
            dev.setNavigationBarVisibility(testMode);
            int readNav = waitForNavBarValue(dev, testMode.value, 1000);
            NavBarMode restoreNavEnum = NavBarMode.fromValue(origNav);
            dev.setNavigationBarVisibility(restoreNavEnum != null ? restoreNavEnum : NavBarMode.SHOW);
            int restoredNav = waitForNavBarValue(dev, origNav, 1000);
            boolean hideAlwaysSupported = (NavBarMode.fromValue(2) == NavBarMode.HIDE_ALWAYS
                    && NavBarMode.fromValue(5) == NavBarMode.HIDE_ALWAYS_FOREVER);
            record(pass, fail, skip, readNav == testMode.value && restoredNav == origNav && hideAlwaysSupported,
                    String.format(Locale.US,
                            DemoI18n.t("导航栏: 原=%d -> 切=%d 读=%d -> 还原=%d",
                                    "NavBar: orig=%d -> set=%d read=%d -> restored=%d"),
                            origNav, testMode.value, readNav, restoredNav));
        } catch (Throwable t) {
            record(pass, fail, skip, false, DemoI18n.t("导航栏控制异常: ", "NavBar control error: ") + t.getMessage());
        } finally {
            if (origNav != null) {
                try {
                    NavBarMode restoreNavEnum = NavBarMode.fromValue(origNav);
                    dev.setNavigationBarVisibility(restoreNavEnum != null ? restoreNavEnum : NavBarMode.SHOW);
                } catch (Throwable ignored) {
                }
            }
        }

        Integer origStatus = null;
        try {
            origStatus = dev.getExtendStatusBarVisibilityValue();
            boolean wasHidden = (origStatus == StatusBarMode.HIDE.value || origStatus == StatusBarMode.HIDE_FOREVER.value);
            StatusBarMode testMode = wasHidden ? StatusBarMode.SHOW_EXPANDABLE : StatusBarMode.HIDE;
            dev.setExtendStatusBarVisibility(testMode);
            int readStatus = waitForStatusBarValue(dev, testMode.value, 1200);
            StatusBarMode origEnum = StatusBarMode.fromValue(origStatus);
            dev.setExtendStatusBarVisibility(origEnum != null ? origEnum : StatusBarMode.SHOW_EXPANDABLE);
            int restoredStatus = waitForStatusBarValue(dev, origStatus, 1200);
            record(pass, fail, skip, readStatus == testMode.value && restoredStatus == origStatus,
                    String.format(Locale.US,
                            DemoI18n.t("状态栏: 原=%d -> 切=%d 读=%d -> 还原=%d",
                                    "StatusBar: orig=%d -> set=%d read=%d -> restored=%d"),
                            origStatus, testMode.value, readStatus, restoredStatus));
        } catch (Throwable t) {
            record(pass, fail, skip, false, DemoI18n.t("状态栏控制异常: ", "StatusBar control error: ") + t.getMessage());
        } finally {
            if (origStatus != null) {
                try {
                    StatusBarMode origEnum = StatusBarMode.fromValue(origStatus);
                    dev.setExtendStatusBarVisibility(origEnum != null ? origEnum : StatusBarMode.SHOW_EXPANDABLE);
                } catch (Throwable ignored) {
                }
            }
        }

        // 9. Wiegand write & single-slot async registration
        if (destroyed.get()) return;
        appendLog(DemoI18n.t("\n[9] 韦根26/34发卡与单槽位异步读卡注册",
                "\n[9] Wiegand 26/34 Write & Async Reader Registration"));
        try {
            WiegandMode wgMode = dev.readWiegandMode();
            boolean w26 = dev.writeWiegand(WiegandFormat.WIEGAND_26, 12345L);
            boolean w34 = dev.writeWiegand(WiegandFormat.WIEGAND_34, 12345678L);
            dev.readWiegandAsync(new Callbacks.WiegandCallback() {
                @Override
                public void onCardRead(long cardNo) {
                    Log.i(TAG, "Wiegand async card=" + cardNo);
                }

                @Override
                public void onError() {
                    Log.w(TAG, "Wiegand async onError");
                }
            });
            dev.stopWiegandReader();
            record(pass, fail, skip, w26 && w34,
                    String.format(Locale.US,
                            DemoI18n.t("readWiegandMode=%s | WG26写入=%s | WG34写入=%s | 单槽异步注册=OK",
                                    "mode=%s | WG26=%s | WG34=%s | asyncSlot=OK"),
                            wgMode, w26, w34));
        } catch (Throwable t) {
            record(pass, fail, skip, false, DemoI18n.t("韦根测试异常: ", "Wiegand test error: ") + t.getMessage());
        }

        // 10. Power on/off alarm roundtrip (skips overwriting if an existing schedule is already active)
        if (destroyed.get()) return;
        appendLog(DemoI18n.t("\n[10] 定时开关机与 null 可选参数校验",
                "\n[10] Power On/Off Alarm & Null Optional Param Validation"));
        AlarmConfig existingAlarm = dev.getPowerOnOffAlarmConfig();
        if (existingAlarm.enabled) {
            recordSkip(pass, fail, skip, DemoI18n.t("检测到设备已配置有效定时开关机(" + existingAlarm + ")，跳过以免覆盖用户计划",
                    "Existing active alarm schedule detected (" + existingAlarm + "), skipped to preserve user schedule"));
        } else {
            try {
                dev.setPowerOnOffAlarm(
                        new int[]{2030, 12, 31, 23, 50},
                        new int[]{2030, 12, 31, 23, 55});
                dev.setPowerOnOffAlarmCycle(
                        AlarmCycleType.DAILY,
                        null,
                        new int[]{23, 50},
                        new int[]{7, 0});
                dev.cancelPowerOnOffAlarm();
                record(pass, fail, skip, true,
                        DemoI18n.t("单次定时 + DAILY(weekdays=null) + cancelPowerOnOffAlarm 正常",
                                "One-shot + DAILY(weekdays=null) + cancelPowerOnOffAlarm OK"));
            } catch (Throwable t) {
                record(pass, fail, skip, false, DemoI18n.t("定时开关机测试异常: ", "Power alarm error: ") + t.getMessage());
            } finally {
                try {
                    dev.cancelPowerOnOffAlarm();
                } catch (Throwable ignored) {
                }
            }
        }

        // 11. Display, watchdog & KeyEvent listener (KeepLive skipped in auto-run per FW-03)
        if (destroyed.get()) return;
        appendLog(DemoI18n.t("\n[11] 显示/看门狗只读参数与按键监听闭环",
                "\n[11] Display/Watchdog Params & KeyEvent Listener Roundtrip"));
        Callbacks.KeyEventListener keyCb = null;
        Integer origBri = null;
        try {
            int rot0 = dev.getScreenRotation(ScreenType.MAIN);
            int irot0 = dev.getInputRotation(ScreenType.MAIN);
            boolean rotEnumOk = (RotationDegree.fromValue(rot0) != null);
            int density = dev.getLcdDensity();
            int sleepTimeout = dev.getSleepTimeout();
            int wdtTimeout = dev.getWatchdogTimeout();
            boolean screenOn = dev.isScreenOn();
            boolean ntp = dev.isEnableNetworkProvidedTime();

            int curBri = dev.getLcdBrightness();
            String briNote = "unavail";
            boolean briOk = true;
            if (curBri >= 0) {
                origBri = curBri;
                int testBri = (curBri == 147) ? 160 : 147;
                dev.setLcdBrightness(testBri);
                int readBri = dev.getLcdBrightness();
                dev.setLcdBrightness(curBri);
                int restoredBri = dev.getLcdBrightness();
                briOk = (readBri == testBri && restoredBri == curBri);
                briNote = curBri + "->" + testBri + "->" + restoredBri;
            }

            keyCb = event -> false;
            dev.registerKeyEventListener(keyCb);
            dev.unregisterKeyEventListener(keyCb);
            keyCb = null;

            record(pass, fail, skip, density > 0 && wdtTimeout >= -1 && rotEnumOk && briOk,
                    String.format(Locale.US,
                            DemoI18n.t("主屏旋转=%d°, 触摸旋转=%d°, DPI=%d, 休眠=%dms, 看门狗=%ds, 亮屏=%s, NTP=%s, 背光(%s), 按键闭环=OK (跳过setAppKeepLive防FW-03残留)",
                                    "rot=%d°, inputRot=%d°, DPI=%d, sleep=%dms, WDT=%ds, screenOn=%s, NTP=%s, backlight(%s), keyLoop=OK (setAppKeepLive skipped per FW-03)"),
                            rot0, irot0, density, sleepTimeout, wdtTimeout, screenOn, ntp, briNote));
        } catch (Throwable t) {
            record(pass, fail, skip, false, DemoI18n.t("系统参数/按键测试异常: ", "Display/key error: ") + t.getMessage());
        } finally {
            if (origBri != null) {
                try {
                    dev.setLcdBrightness(origBri);
                } catch (Throwable ignored) {
                }
            }
            if (keyCb != null) {
                try {
                    dev.unregisterKeyEventListener(keyCb);
                } catch (Throwable ignored) {
                }
            }
        }

        // 12. Desensitization & unmodifiable empty list boundary check
        if (destroyed.get()) return;
        appendLog(DemoI18n.t("\n[12] 脱敏与只读边界保护校验",
                "\n[12] Desensitization & Immutable Boundary Validation"));
        try {
            NetworkConfig nc = new NetworkConfig("192.0.2.99", "255.255.255.0", "192.0.2.1", null);
            boolean dnsSafe = nc.safeDnsList() != null && nc.safeDnsList().isEmpty();
            String svc = SuntekFaceDevice.getBoundServiceName();
            record(pass, fail, skip, dnsSafe && "suntek".equals(svc),
                    DemoI18n.t("dnsList=null 自动归一=", "dnsList=null normalized=") + dnsSafe
                            + DemoI18n.t(" | 绑定服务名=", " | boundService=") + svc);
        } catch (Throwable t) {
            record(pass, fail, skip, false, DemoI18n.t("边界保护校验异常: ", "Boundary check error: ") + t.getMessage());
        }

        // 13. pulseRelayAsync + AlarmConfig + continuous Wiegand start/stop
        if (destroyed.get()) return;
        appendLog(DemoI18n.t("\n[13] 异步继电器点动 / 定时回读 / 持续读韦根闭环",
                "\n[13] Async Relay Pulse / Alarm Readback / Continuous Wiegand Loop"));
        try {
            dev.pulseRelay(150);
            int afterSync = dev.readGpio(GpioPin.RELAY);

            CountDownLatch pulseLatch = new CountDownLatch(1);
            final AtomicReference<Throwable> pulseErr = new AtomicReference<>();
            dev.pulseRelayAsync(150, new Callbacks.RelayPulseCallback() {
                @Override
                public void onSuccess() {
                    pulseLatch.countDown();
                }

                @Override
                public void onError(Throwable error) {
                    pulseErr.set(error);
                    pulseLatch.countDown();
                }
            });
            boolean asyncDone = pulseLatch.await(3, TimeUnit.SECONDS);
            int afterAsync = dev.readGpio(GpioPin.RELAY);

            boolean alarmRoundtripOk = true;
            String alarmSummary = DemoI18n.t("已有计划跳过", "skipped(existing)");
            if (!existingAlarm.enabled) {
                dev.setPowerOnOffAlarmCycle(AlarmCycleType.DAILY, null, new int[]{23, 50}, new int[]{7, 0});
                AlarmConfig activeAlarm = dev.getPowerOnOffAlarmConfig();
                dev.cancelPowerOnOffAlarm();
                AlarmConfig clearedAlarm = dev.getPowerOnOffAlarmConfig();
                alarmRoundtripOk = activeAlarm.enabled && activeAlarm.type == AlarmCycleType.DAILY.value
                        && !clearedAlarm.enabled;
                alarmSummary = activeAlarm + " -> " + clearedAlarm;
            }

            dev.startWiegandReader(new Callbacks.WiegandCallback() {
                @Override public void onCardRead(long cardNo) {}
                @Override public void onError() {}
            });
            boolean loopStarted = dev.isWiegandReaderRunning();
            dev.stopWiegandReader();
            boolean loopStopped = !dev.isWiegandReaderRunning();

            boolean ok = afterSync == 0 && asyncDone && pulseErr.get() == null && afterAsync == 0
                    && alarmRoundtripOk && loopStarted && loopStopped;
            record(pass, fail, skip, ok,
                    String.format(Locale.US,
                            DemoI18n.t("同步点动=%d | 异步点动=%s(状态=%d) | 定时=%s | 韦根启停=%s/%s",
                                    "syncPulse=%d | asyncPulse=%s(state=%d) | alarm=%s | wgLoop=%s/%s"),
                            afterSync, asyncDone && pulseErr.get() == null, afterAsync,
                            alarmSummary, loopStarted, loopStopped));
        } catch (Throwable t) {
            record(pass, fail, skip, false, DemoI18n.t("异步闭环异常: ", "Async roundtrip error: ") + t.getMessage());
        } finally {
            try { dev.writeGpio(GpioPin.RELAY, GpioState.LOW); } catch (Throwable ignored) {}
            if (!existingAlarm.enabled) {
                try { dev.cancelPowerOnOffAlarm(); } catch (Throwable ignored) {}
            }
            dev.stopWiegandReader();
        }
    }

    private void runExternalCapabilitiesSuite(AtomicInteger pass, AtomicInteger fail, AtomicInteger skip) {
        if (destroyed.get()) return;
        appendLog(DemoI18n.t("\n[14] 串口 / RS485 与 HID 节点非阻塞内核直访校验 (Os.open O_NONBLOCK)",
                "\n[14] UART / RS485 & HID Non-Blocking Kernel Access Check (Os.open O_NONBLOCK)"));
        try {
            String[] ttyCandidates = {"/dev/ttyS0", "/dev/ttyS1", "/dev/ttyS3", "/dev/ttyS6", "/dev/ttyS7"};
            List<String> okTty = new ArrayList<>();
            List<String> failNodes = new ArrayList<>();
            for (String p : ttyCandidates) {
                File f = new File(p);
                if (!f.exists()) continue;
                String err = probeNonBlockingOpen(p);
                if (err == null) {
                    okTty.add(p);
                } else {
                    failNodes.add(p + "(" + err + ")");
                }
            }
            List<String> okHid = new ArrayList<>();
            for (int i = 0; i < 6; i++) {
                String p = "/dev/hidraw" + i;
                File f = new File(p);
                if (!f.exists()) continue;
                String err = probeNonBlockingOpen(p);
                if (err == null) {
                    okHid.add(p);
                } else {
                    failNodes.add(p + "(" + err + ")");
                }
            }
            record(pass, fail, skip, !okTty.isEmpty() && failNodes.isEmpty(),
                    String.format(Locale.US,
                            DemoI18n.t("可O_RDWR|O_NONBLOCK直访串口(%d)=%s | HID(%d)=%s | 失败=%s",
                                    "O_RDWR|O_NONBLOCK TTY(%d)=%s | HID(%d)=%s | fail=%s"),
                            okTty.size(), okTty, okHid.size(), okHid, failNodes));
        } catch (Throwable t) {
            record(pass, fail, skip, false, DemoI18n.t("串口/HID探测异常: ", "UART/HID probe error: ") + t.getMessage());
        }

        if (destroyed.get()) return;
        appendLog(DemoI18n.t("\n[15] 音频音量控制 & 系统 AEC/NS 能力检测",
                "\n[15] Audio Volume Control & System AEC/NS Capability Check"));
        AudioManager am = (AudioManager) activity.getSystemService(Context.AUDIO_SERVICE);
        if (am == null) {
            record(pass, fail, skip, false, DemoI18n.t("AudioManager 获取为 null", "AudioManager is null"));
        } else {
            int origMusic = am.getStreamVolume(AudioManager.STREAM_MUSIC);
            try {
                int maxMusic = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
                int curVoice = am.getStreamVolume(AudioManager.STREAM_VOICE_CALL);
                int maxVoice = am.getStreamMaxVolume(AudioManager.STREAM_VOICE_CALL);
                int testVol = (origMusic > 1) ? (origMusic - 1) : (origMusic + 1);
                am.setStreamVolume(AudioManager.STREAM_MUSIC, testVol, 0);
                int readBack = am.getStreamVolume(AudioManager.STREAM_MUSIC);
                am.setStreamVolume(AudioManager.STREAM_MUSIC, origMusic, 0);
                int restored = am.getStreamVolume(AudioManager.STREAM_MUSIC);

                boolean aecAvail = AcousticEchoCanceler.isAvailable();
                boolean nsAvail = NoiseSuppressor.isAvailable();
                record(pass, fail, skip, readBack == testVol && restored == origMusic,
                        String.format(Locale.US,
                                DemoI18n.t("媒体音量 %d->%d->%d(max=%d) | 通话=%d/%d | AEC=%s | NS=%s",
                                        "musicVol %d->%d->%d(max=%d) | voice=%d/%d | AEC=%s | NS=%s"),
                                origMusic, readBack, restored, maxMusic, curVoice, maxVoice, aecAvail, nsAvail));
            } catch (Throwable t) {
                record(pass, fail, skip, false, DemoI18n.t("音量控制异常: ", "Volume control error: ") + t.getMessage());
            } finally {
                try {
                    am.setStreamVolume(AudioManager.STREAM_MUSIC, origMusic, 0);
                } catch (Throwable ignored) {
                }
            }
        }

        if (destroyed.get()) return;
        appendLog(DemoI18n.t("\n[16] Wi-Fi & 蓝牙原生接口 (WifiManager / BluetoothManager)",
                "\n[16] Wi-Fi & Bluetooth Native APIs (WifiManager / BluetoothManager)"));
        try {
            PackageManager pm = activity.getPackageManager();
            boolean hasWifi = pm.hasSystemFeature(PackageManager.FEATURE_WIFI);
            boolean hasBle = pm.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE);
            WifiManager wm = (WifiManager) activity.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            BluetoothManager bm = (BluetoothManager) activity.getSystemService(Context.BLUETOOTH_SERVICE);
            BluetoothAdapter bt = bm != null ? bm.getAdapter() : null;
            record(pass, fail, skip, hasWifi && hasBle && wm != null && bt != null,
                    String.format(Locale.US,
                            DemoI18n.t("Wi-Fi特性=%s(开启=%s) | BLE特性=%s(适配器=%s,启用=%s)",
                                    "Wi-Fi=%s(on=%s) | BLE=%s(adapter=%s,enabled=%s)"),
                            hasWifi, wm != null && wm.isWifiEnabled(),
                            hasBle, bt != null ? DemoI18n.t("就绪", "ready") : DemoI18n.t("无", "none"),
                            bt != null && bt.isEnabled()));
        } catch (Throwable t) {
            record(pass, fail, skip, false, DemoI18n.t("Wi-Fi/蓝牙原生接口异常: ", "Wi-Fi/BT API error: ") + t.getMessage());
        }

        if (destroyed.get()) return;
        appendLog(DemoI18n.t("\n[17] USB 外设/读卡器枚举 & 原生 NFC 检查",
                "\n[17] USB Peripherals / Card Readers & Native NFC Check"));
        try {
            NfcAdapter nfc = NfcAdapter.getDefaultAdapter(activity);
            boolean hasNfc = activity.getPackageManager().hasSystemFeature(PackageManager.FEATURE_NFC);
            UsbManager um = (UsbManager) activity.getSystemService(Context.USB_SERVICE);
            List<String> usbList = new ArrayList<>();
            if (um != null) {
                for (UsbDevice d : um.getDeviceList().values()) {
                    String pname = d.getProductName() != null ? d.getProductName().trim() : "";
                    usbList.add(String.format(Locale.US, "%04x:%04x(%s)",
                            d.getVendorId(), d.getProductId(), pname));
                }
            }
            List<String> inputNames = new ArrayList<>();
            for (int id : InputDevice.getDeviceIds()) {
                InputDevice idv = InputDevice.getDevice(id);
                if (idv != null && !idv.isVirtual()) {
                    inputNames.add(idv.getName());
                }
            }
            record(pass, fail, skip, um != null,
                    String.format(Locale.US,
                            DemoI18n.t("原生NFC=%s(特性=%s，刷卡走USB HID/韦根) | USB(%d)=%s | 输入设备=%s",
                                    "nativeNFC=%s(feature=%s, card=USB HID/Wiegand) | USB(%d)=%s | inputs=%s"),
                            nfc != null ? DemoI18n.t("有", "yes") : DemoI18n.t("无", "no"),
                            hasNfc, usbList.size(), usbList, inputNames));
        } catch (Throwable t) {
            record(pass, fail, skip, false, DemoI18n.t("USB/NFC 检查异常: ", "USB/NFC check error: ") + t.getMessage());
        }

        if (destroyed.get()) return;
        appendLog(DemoI18n.t("\n[18] 双摄 RGB + 红外原生能力校验 (Camera2)",
                "\n[18] Dual Camera RGB + IR Native Capability Check (Camera2)"));
        try {
            CameraManager cm = (CameraManager) activity.getSystemService(Context.CAMERA_SERVICE);
            String[] camIds = cm != null ? cm.getCameraIdList() : new String[0];
            List<String> camDesc = new ArrayList<>();
            if (cm != null) {
                for (String id : camIds) {
                    CameraCharacteristics cc = cm.getCameraCharacteristics(id);
                    Integer facing = cc.get(CameraCharacteristics.LENS_FACING);
                    Integer orient = cc.get(CameraCharacteristics.SENSOR_ORIENTATION);
                    StreamConfigurationMap map = cc.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
                    Size maxYuv = null;
                    if (map != null) {
                        Size[] sizes = map.getOutputSizes(ImageFormat.YUV_420_888);
                        if (sizes != null) {
                            for (Size s : sizes) {
                                if (maxYuv == null || (long) s.getWidth() * s.getHeight() > (long) maxYuv.getWidth() * maxYuv.getHeight()) {
                                    maxYuv = s;
                                }
                            }
                        }
                    }
                    camDesc.add(id + ":" + UiKit.cameraFacingLabel(facing) + "/rot" + orient
                            + (maxYuv != null ? "(" + maxYuv.getWidth() + "x" + maxYuv.getHeight() + ")" : ""));
                }
            }
            SuntekFaceDevice sdkDev = SuntekFaceDevice.getInstance();
            int aiRot = sdkDev.getCameraAiRotation();
            boolean aiMir = sdkDev.isCameraMirrorEnabled();
            record(pass, fail, skip, camIds.length >= 2,
                    String.format(Locale.US,
                            DemoI18n.t("Camera2数量=%d %s | 系统相机提示(rot=%d°, mirror=%s)（可切「双摄视觉」实时预览）",
                                    "Camera2 count=%d %s | sdkHint(rot=%d°, mirror=%s) (open 'Dual Cam' tab for live preview)"),
                            camIds.length, camDesc, aiRot, aiMir));
        } catch (Throwable t) {
            record(pass, fail, skip, false, DemoI18n.t("双摄检查异常: ", "Dual-camera check error: ") + t.getMessage());
        }

        if (destroyed.get()) return;
        appendLog(DemoI18n.t("\n[19] 静默安装结果广播监听能力 (ACTION_PACKAGE_ADDED / REPLACED)",
                "\n[19] Silent Install Broadcast Receiver Check (PACKAGE_ADDED / REPLACED)"));
        BroadcastReceiver pkgReceiver = null;
        try {
            PackageInfo pi = activity.getPackageManager().getPackageInfo(activity.getPackageName(), 0);
            pkgReceiver = new BroadcastReceiver() {
                @Override public void onReceive(Context context, Intent intent) {}
            };
            IntentFilter filter = new IntentFilter();
            filter.addAction(Intent.ACTION_PACKAGE_ADDED);
            filter.addAction(Intent.ACTION_PACKAGE_REPLACED);
            filter.addDataScheme("package");
            if (Build.VERSION.SDK_INT >= 33) {
                activity.registerReceiver(pkgReceiver, filter, Context.RECEIVER_EXPORTED);
            } else {
                activity.registerReceiver(pkgReceiver, filter);
            }
            activity.unregisterReceiver(pkgReceiver);
            pkgReceiver = null;
            record(pass, fail, skip, pi != null,
                    DemoI18n.t("当前包=", "CurrentPkg=") + (pi != null ? pi.packageName + "(" + pi.versionName + ")" : "null")
                            + DemoI18n.t(" | 安装广播动态注册与注销=OK", " | dynamic receiver register/unregister=OK"));
        } catch (Throwable t) {
            record(pass, fail, skip, false, DemoI18n.t("安装广播能力检查异常: ", "Package receiver error: ") + t.getMessage());
        } finally {
            if (pkgReceiver != null) {
                try {
                    activity.unregisterReceiver(pkgReceiver);
                } catch (Throwable ignored) {
                }
            }
        }
    }

    static String probeNonBlockingOpen(String path) {
        FileDescriptor fd = null;
        try {
            fd = Os.open(path, OsConstants.O_RDWR | OsConstants.O_NONBLOCK, 0);
            return null;
        } catch (ErrnoException e) {
            return OsConstants.errnoName(e.errno);
        } finally {
            if (fd != null) {
                try {
                    Os.close(fd);
                } catch (ErrnoException ignored) {
                }
            }
        }
    }

    private int waitForNavBarValue(SuntekFaceDevice dev, int expected, long timeoutMs) throws RemoteException {
        long end = SystemClock.uptimeMillis() + timeoutMs;
        int val = dev.getNavigationBarVisibilityValue();
        while (val != expected && SystemClock.uptimeMillis() < end && !destroyed.get()) {
            SystemClock.sleep(50);
            val = dev.getNavigationBarVisibilityValue();
        }
        return val;
    }

    private int waitForStatusBarValue(SuntekFaceDevice dev, int expected, long timeoutMs) throws RemoteException {
        long end = SystemClock.uptimeMillis() + timeoutMs;
        int val = dev.getExtendStatusBarVisibilityValue();
        while (val != expected && SystemClock.uptimeMillis() < end && !destroyed.get()) {
            SystemClock.sleep(60);
            val = dev.getExtendStatusBarVisibilityValue();
        }
        return val;
    }

    private void printSummary(int pass, int fail, int skip) {
        appendLog(String.format(Locale.US,
                DemoI18n.t(
                        "\n----------------\n验收汇总：通过=%d | 失败=%d | 跳过=%d\n最终判定：%s",
                        "\n----------------\nSummary: PASS=%d | FAIL=%d | SKIP=%d\nVerdict: %s"),
                pass, fail, skip,
                fail == 0
                        ? DemoI18n.t(
                                "✅ 全部通过（SDK v" + SdkBuildInfo.SDK_VERSION + " 与外部原生接口在 " + Build.MODEL + " 实机验证完整可用）",
                                "✅ ALL PASSED (SDK v" + SdkBuildInfo.SDK_VERSION + " & native APIs verified on " + Build.MODEL + ")")
                        : DemoI18n.t("❌ 存在失败项，请排查", "❌ Failures detected, please inspect above")));
    }

    private void record(AtomicInteger pass, AtomicInteger fail, AtomicInteger skip, boolean ok, String detail) {
        if (ok) {
            int p = pass.incrementAndGet();
            appendLog("  ✅ PASS: " + detail);
            updateChips(p, fail.get(), skip.get());
        } else {
            int f = fail.incrementAndGet();
            appendLog("  ❌ FAIL: " + detail);
            updateChips(pass.get(), f, skip.get());
        }
    }

    private void recordSkip(AtomicInteger pass, AtomicInteger fail, AtomicInteger skip, String detail) {
        int s = skip.incrementAndGet();
        appendLog("  ⏭ SKIP: " + detail);
        updateChips(pass.get(), fail.get(), s);
    }

    private void updateChips(final int p, final int f, final int s) {
        if (destroyed.get()) return;
        activity.runOnUiThread(() -> {
            if (destroyed.get()) return;
            UiKit.updateStatusChip(passChip, DemoI18n.t("通过: ", "PASS: ") + p,
                    UiKit.CHIP_GREEN_BG, UiKit.CHIP_GREEN_FG);
            UiKit.updateStatusChip(failChip, DemoI18n.t("失败: ", "FAIL: ") + f,
                    f > 0 ? UiKit.CHIP_RED_BG : UiKit.CHIP_NEUTRAL_BG,
                    f > 0 ? UiKit.CHIP_RED_FG : UiKit.CHIP_NEUTRAL_FG);
            UiKit.updateStatusChip(skipChip, DemoI18n.t("跳过: ", "SKIP: ") + s,
                    s > 0 ? UiKit.CHIP_AMBER_BG : UiKit.CHIP_NEUTRAL_BG,
                    s > 0 ? UiKit.CHIP_AMBER_FG : UiKit.CHIP_NEUTRAL_FG);
        });
    }

    private void clearReport() {
        synchronized (logLines) {
            logLines.clear();
            fullReportForFile.setLength(0);
        }
        updateChips(0, 0, 0);
        if (!destroyed.get()) {
            activity.runOnUiThread(() -> {
                if (!destroyed.get()) {
                    reportView.setText("");
                }
            });
        }
    }

    private void appendLog(String line) {
        Log.i(TAG, line);
        final String uiSnapshot;
        synchronized (logLines) {
            fullReportForFile.append(line).append('\n');
            for (String part : line.split("\n")) {
                if (logLines.size() >= MAX_LOG_LINES) {
                    logLines.removeFirst();
                }
                logLines.addLast(part);
            }
            StringBuilder sb = new StringBuilder();
            for (String s : logLines) {
                sb.append(s).append('\n');
            }
            uiSnapshot = sb.toString();
        }
        if (!destroyed.get()) {
            activity.runOnUiThread(() -> {
                if (!destroyed.get()) {
                    reportView.setText(uiSnapshot);
                    scrollView.post(() -> scrollView.fullScroll(ScrollView.FOCUS_DOWN));
                }
            });
        }
    }

    private void saveReportFile() {
        File dir = activity.getExternalFilesDir(null);
        if (dir == null) {
            dir = activity.getFilesDir();
        }
        File out = new File(dir, "sdk_test_report.txt");
        String content;
        synchronized (logLines) {
            content = fullReportForFile.toString();
        }
        try (FileOutputStream fos = new FileOutputStream(out, false)) {
            fos.write(content.getBytes(StandardCharsets.UTF_8));
            fos.flush();
            Log.i(TAG, "Report written: " + out.getAbsolutePath());
        } catch (IOException e) {
            Log.e(TAG, "Failed writing report", e);
        }
    }
}
