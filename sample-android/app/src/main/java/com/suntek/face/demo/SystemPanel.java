package com.suntek.face.demo;

import android.app.Activity;
import android.app.AlertDialog;
import android.os.Build;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

import com.suntek.face.sdk.AlarmConfig;
import com.suntek.face.sdk.AlarmCycleType;
import com.suntek.face.sdk.NavBarMode;
import com.suntek.face.sdk.ScreenType;
import com.suntek.face.sdk.StatusBarMode;
import com.suntek.face.sdk.StorageVolume;
import com.suntek.face.sdk.SuntekFaceDevice;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Module 8: Device identity/storage info, Kiosk bars visibility, RTC alarm roundtrip,
 * screenshot, watchdog, and confirmed reboot/shutdown panel.
 */
final class SystemPanel {
    private final Activity activity;
    private final LinearLayout rootView;
    private final TextView outView;

    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "SystemPanelWorker");
        t.setDaemon(true);
        return t;
    });
    private volatile boolean destroyed = false;
    private AlertDialog activeDialog;
    private final AtomicInteger pendingBrightness = new AtomicInteger(-1);
    private final AtomicBoolean screenSleepBusy = new AtomicBoolean(false);

    SystemPanel(Activity activity) {
        this.activity = activity;

        rootView = new LinearLayout(activity);
        rootView.setOrientation(LinearLayout.VERTICAL);

        final String readyText = DemoI18n.t("等待系统查询或控制操作...", "Ready for system info & power checks...");
        UiKit.PinnedOutputCard pinnedOut = UiKit.makePinnedOutputCard(
                activity,
                DemoI18n.t("系统与电源回执（置顶）", "System Output (Pinned)"),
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

        // Card 1: Info, Watchdog & Screenshot
        LinearLayout infoCard = UiKit.makeCard(activity);
        infoCard.addView(UiKit.makeSectionHeader(
                activity,
                DemoI18n.t("设备信息、显示背光与截屏", "Device Info, Display Backlight & Screenshot"),
                DemoI18n.t(
                        "只读查询设备 SN/主板/MAC/密钥特征（getTxWxKey/getFaceCode）、存储与看门狗；支持调节 LCD 背光 (0~255)、息屏 3 秒自动唤醒及系统截屏。",
                        "Reads SN/board/MAC/keys (getTxWxKey/getFaceCode), storage & watchdog; adjusts LCD backlight (0~255), runs safe 3s screen-off wake test, and takes screenshots.")));

        LinearLayout iRow1 = UiKit.makeRow(activity);
        Button btnInfo = UiKit.makeButton(activity, DemoI18n.t("读设备与密钥信息", "Device & Key Info"), UiKit.ACCENT_TEAL, 1f);
        Button btnWdt = UiKit.makeButton(activity, DemoI18n.t("看门狗超时查询", "Watchdog Query"), UiKit.BTN_NEUTRAL, 1f);
        iRow1.addView(btnInfo);
        iRow1.addView(btnWdt);
        infoCard.addView(iRow1);

        LinearLayout iRow2 = UiKit.makeRow(activity);
        Button btnShot = UiKit.makeButton(activity, DemoI18n.t("触发系统截屏", "Take Screenshot"), UiKit.ACCENT_BLUE, 1f);
        Button btnScreenTest = UiKit.makeButton(activity, DemoI18n.t("息屏 3秒自动亮屏", "Screen Off 3s & Wake"), UiKit.BTN_NEUTRAL, 1f);
        iRow2.addView(btnShot);
        iRow2.addView(btnScreenTest);
        infoCard.addView(iRow2);

        int initBri = SuntekFaceDevice.getInstance().getLcdBrightness();
        if (initBri < 0) {
            initBri = 128;
            try {
                initBri = Math.max(0, Math.min(255, Settings.System.getInt(
                        activity.getContentResolver(), Settings.System.SCREEN_BRIGHTNESS, 128)));
            } catch (Throwable ignored) {
            }
        }
        final String briPrefix = DemoI18n.t("屏幕背光亮度 setLcdBrightness (0~255): ", "LCD Backlight setLcdBrightness (0~255): ");
        final TextView briLabel = UiKit.makeInfoText(activity, briPrefix + initBri);
        briLabel.setPadding(0, UiKit.dp(activity, 8), 0, 0);
        SeekBar briBar = new SeekBar(activity);
        briBar.setMax(255);
        briBar.setProgress(initBri);
        briBar.setPadding(UiKit.dp(activity, 6), UiKit.dp(activity, 6), UiKit.dp(activity, 6), UiKit.dp(activity, 8));
        briBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                briLabel.setText(briPrefix + progress);
                if (fromUser) {
                    scheduleBrightnessCoalesced(progress);
                }
            }

            @Override public void onStartTrackingTouch(SeekBar seekBar) {}

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
                scheduleBrightnessCoalesced(seekBar.getProgress());
            }
        });
        infoCard.addView(briLabel);
        infoCard.addView(briBar);
        body.addView(infoCard);

        // Card 2: Kiosk Bars & RTC Power Alarm
        LinearLayout kioskCard = UiKit.makeCard(activity);
        kioskCard.addView(UiKit.makeSectionHeader(
                activity,
                DemoI18n.t("Kiosk 导航栏/状态栏与 RTC 定时开关机", "Kiosk Bars & RTC Power Alarm"),
                DemoI18n.t(
                        "切换系统导航栏和状态栏显隐（自动识别 HIDE / HIDE_FOREVER 状态）；定时开关机闭环将短暂测试 DAILY 计划后立即取消清除。",
                        "Toggles system NavBar/StatusBar visibility; RTC alarm roundtrip sets a brief DAILY schedule and cancels it immediately after readback.")));

        LinearLayout kRow1 = UiKit.makeRow(activity);
        Button btnNav = UiKit.makeButton(activity, DemoI18n.t("导航栏显/隐", "Toggle NavBar"), UiKit.BTN_NEUTRAL, 1f);
        Button btnStatus = UiKit.makeButton(activity, DemoI18n.t("状态栏显/隐", "Toggle StatusBar"), UiKit.BTN_NEUTRAL, 1f);
        kRow1.addView(btnNav);
        kRow1.addView(btnStatus);
        kioskCard.addView(kRow1);

        LinearLayout kRow2 = UiKit.makeRow(activity);
        Button btnAlarm = UiKit.makeButton(activity, DemoI18n.t("定时开关机读写闭环测试", "RTC Alarm Roundtrip Test"), UiKit.BTN_NEUTRAL, 1f);
        kRow2.addView(btnAlarm);
        kioskCard.addView(kRow2);
        body.addView(kioskCard);

        // Card 3: Power Actions
        LinearLayout pwrCard = UiKit.makeCard(activity);
        pwrCard.addView(UiKit.makeSectionHeader(
                activity,
                DemoI18n.t("电源控制（危险操作二次确认）", "Power Control (Confirmation Required)"),
                DemoI18n.t(
                        "直接调用 SDK reboot() / shutdown() 控制整机硬件重启或关机，点击后将弹出确认框防止误触。",
                        "Invokes SDK reboot() / shutdown() directly on hardware; shows a confirmation dialog to avoid accidental triggers.")));

        LinearLayout pRow = UiKit.makeRow(activity);
        Button btnReboot = UiKit.makeButton(activity, DemoI18n.t("重启 (需确认)", "Reboot (Confirm)"), UiKit.BTN_DANGER, 1f);
        Button btnShutdown = UiKit.makeButton(activity, DemoI18n.t("关机 (需确认)", "Shutdown (Confirm)"), UiKit.BTN_DANGER, 1f);
        pRow.addView(btnReboot);
        pRow.addView(btnShutdown);
        pwrCard.addView(pRow);
        body.addView(pwrCard);

        btnInfo.setOnClickListener(v -> runBg(() -> {
            SuntekFaceDevice dev = SuntekFaceDevice.getInstance();
            List<StorageVolume> vols = dev.getStorageInfos();
            Map<String, String> apps = dev.get3rdAppInfo();
            String txWxKey = dev.getTxWxKey();
            String faceCode = dev.getFaceCode();
            String empty = DemoI18n.t("(空)", "(empty)");
            setOutput(String.format(Locale.US,
                    DemoI18n.t(
                            "型号=%s (%s) | SN=%s | 主板=%s | MAC=%s\n屏幕旋转=%d DPI=%d | 亮屏=%s | 卷数=%d | 第三方App=%d\nTxWxKey=%s | FaceCode=%s",
                            "Model=%s (%s) | SN=%s | Board=%s | MAC=%s\nRot=%d DPI=%d | ScreenOn=%s | Volumes=%d | 3rdApps=%d\nTxWxKey=%s | FaceCode=%s"),
                    Build.MODEL, dev.getProductModel(), dev.getSerialNo(), dev.getBoardModel(),
                    dev.getEthernetMAC(), dev.getScreenRotation(ScreenType.MAIN), dev.getLcdDensity(),
                    dev.isScreenOn(), vols.size(), apps.size(),
                    (txWxKey != null && !txWxKey.isEmpty()) ? txWxKey : empty,
                    (faceCode != null && !faceCode.isEmpty()) ? faceCode : empty));
        }));
        btnWdt.setOnClickListener(v -> runBg(() ->
                setOutput(DemoI18n.t("当前看门狗超时=", "Watchdog timeout=")
                        + SuntekFaceDevice.getInstance().getWatchdogTimeout()
                        + DemoI18n.t(" 秒（-1为未启用）", " s (-1=disabled)"))));
        btnShot.setOnClickListener(v -> runBg(() -> {
            SuntekFaceDevice.getInstance().screenshot();
            setOutput(DemoI18n.t("✅ 已触发系统截屏 screenshot()", "✅ Triggered system screenshot()"));
        }));
        btnScreenTest.setOnClickListener(v -> {
            if (!screenSleepBusy.compareAndSet(false, true)) {
                setOutput(DemoI18n.t("息屏唤醒测试正在进行中，请等待亮屏...", "Screen-off wake test already in progress..."));
                return;
            }
            setOutput(DemoI18n.t("正在息屏 3 秒后自动亮屏...", "Turning screen off for 3s before auto-wake..."));
            runBg(() -> {
                SuntekFaceDevice dev = SuntekFaceDevice.getInstance();
                try {
                    dev.setScreenOnOff(false);
                    SystemClock.sleep(3000L);
                } finally {
                    try {
                        dev.setScreenOnOff(true);
                        dev.wakeup();
                    } catch (Throwable ignored) {
                    }
                    screenSleepBusy.set(false);
                }
                setOutput(DemoI18n.t("✅ 息屏 3 秒并自动唤醒完成 | isScreenOn=", "✅ Screen off 3s & wake completed | isScreenOn=")
                        + dev.isScreenOn());
            });
        });

        btnNav.setOnClickListener(v -> runBg(() -> {
            SuntekFaceDevice dev = SuntekFaceDevice.getInstance();
            int cur = dev.getNavigationBarVisibilityValue();
            boolean hidden = (cur == NavBarMode.HIDE.value
                    || cur == NavBarMode.HIDE_ALWAYS.value
                    || cur == NavBarMode.HIDE_FOREVER.value
                    || cur == NavBarMode.HIDE_ALWAYS_FOREVER.value);
            NavBarMode next = hidden ? NavBarMode.SHOW : NavBarMode.HIDE;
            dev.setNavigationBarVisibility(next);
            setOutput(DemoI18n.t("导航栏已切换为 ", "NavBar switched to ") + next.name() + "(" + next.value + ")");
        }));
        btnStatus.setOnClickListener(v -> runBg(() -> {
            SuntekFaceDevice dev = SuntekFaceDevice.getInstance();
            int cur = dev.getExtendStatusBarVisibilityValue();
            boolean hidden = (cur == StatusBarMode.HIDE.value || cur == StatusBarMode.HIDE_FOREVER.value);
            StatusBarMode next = hidden ? StatusBarMode.SHOW_EXPANDABLE : StatusBarMode.HIDE;
            dev.setExtendStatusBarVisibility(next);
            setOutput(DemoI18n.t("状态栏已切换为 ", "StatusBar switched to ") + next.name() + "(" + next.value + ")");
        }));
        btnAlarm.setOnClickListener(v -> runBg(() -> {
            SuntekFaceDevice dev = SuntekFaceDevice.getInstance();
            AlarmConfig existing = dev.getPowerOnOffAlarmConfig();
            if (existing.enabled) {
                setOutput(DemoI18n.t("⚠️ 检测到设备已配置有效定时开关机 (", "⚠️ Active RTC alarm detected (")
                        + existing
                        + DemoI18n.t(")，跳过闭环测试以免覆盖用户计划", "), skipped roundtrip to preserve user schedule"));
                return;
            }
            dev.setPowerOnOffAlarmCycle(AlarmCycleType.DAILY, null, new int[]{23, 55}, new int[]{7, 5});
            AlarmConfig setCfg = dev.getPowerOnOffAlarmConfig();
            SystemClock.sleep(80);
            dev.cancelPowerOnOffAlarm();
            AlarmConfig clrCfg = dev.getPowerOnOffAlarmConfig();
            setOutput(DemoI18n.t("定时开关机设置后=", "Alarm set=") + setCfg
                    + DemoI18n.t("\n取消还原后=", "\nAlarm cleared=") + clrCfg);
        }));

        btnReboot.setOnClickListener(v -> confirmAction(
                DemoI18n.t("确认重启设备？", "Confirm Reboot?"),
                () -> SuntekFaceDevice.getInstance().reboot()));
        btnShutdown.setOnClickListener(v -> confirmAction(
                DemoI18n.t("确认立即关机？", "Confirm Shutdown?"),
                () -> SuntekFaceDevice.getInstance().shutdown()));
    }

    View getView() {
        return rootView;
    }

    void onDestroy() {
        destroyed = true;
        if (activeDialog != null && activeDialog.isShowing()) {
            activeDialog.dismiss();
            activeDialog = null;
        }
        worker.shutdownNow();
    }

    private void scheduleBrightnessCoalesced(int value) {
        if (destroyed) {
            return;
        }
        pendingBrightness.set(value);
        runBg(() -> {
            int val = pendingBrightness.getAndSet(-1);
            if (val >= 0 && !destroyed) {
                SuntekFaceDevice dev = SuntekFaceDevice.getInstance();
                dev.setLcdBrightness(val);
                int readback = dev.getLcdBrightness();
                setOutput(DemoI18n.t("✅ LCD 背光亮度已设为 ", "✅ LCD backlight brightness set to ") + val
                        + (readback >= 0 ? DemoI18n.t(" | 回读=", " | readback=") + readback : ""));
            }
        });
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

    private void confirmAction(String title, final ThrowingTask action) {
        if (destroyed) {
            return;
        }
        if (activeDialog != null && activeDialog.isShowing()) {
            activeDialog.dismiss();
        }
        activeDialog = new AlertDialog.Builder(activity)
                .setTitle(title)
                .setMessage(DemoI18n.t("该操作会直接作用于实机硬件，请确认后执行。",
                        "This action runs directly on device hardware. Proceed?"))
                .setPositiveButton(DemoI18n.t("确认执行", "Confirm"), (d, w) -> runBg(action))
                .setNegativeButton(DemoI18n.t("取消", "Cancel"), null)
                .show();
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
