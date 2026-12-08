package com.suntek.face.demo;

import android.app.Activity;
import android.app.AlertDialog;
import android.os.Build;
import android.os.SystemClock;
import android.provider.Settings;
import android.widget.Button;
import android.widget.LinearLayout;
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
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Module 9: Device identity/storage info, backlight, Kiosk bars visibility, RTC alarm roundtrip,
 * screenshot, watchdog, and confirmed reboot/shutdown panel.
 *
 * <p>Customer SDK integration guide:
 * <ul>
 *   <li>All SDK queries (including initial {@link SuntekFaceDevice#getLcdBrightness()}) run off the UI thread.</li>
 *   <li>Always inspect {@link SuntekFaceDevice#getPowerOnOffAlarmConfig()} before modifying schedules, and
 *       wrap screen-off tests with {@code finally} wakeup restoration.</li>
 * </ul>
 */
final class SystemPanel extends SdkPanelBase {
    private AlertDialog activeDialog;
    private final AtomicInteger pendingBrightness = new AtomicInteger(-1);
    private final AtomicBoolean screenSleepBusy = new AtomicBoolean(false);

    SystemPanel(Activity activity) {
        super(activity,
                DemoI18n.t("系统与电源回执（置顶）", "System Output (Pinned)"),
                DemoI18n.t("等待系统查询或控制操作...", "Ready for system info & power checks..."));

        // Card 1: Info, Backlight & Screenshot
        LinearLayout infoCard = UiKit.makeCard(activity);
        infoCard.addView(UiKit.makeSectionHeader(activity,
                DemoI18n.t("设备信息、显示背光与截屏", "Device Info, Display Backlight & Screenshot"),
                DemoI18n.t("查询设备 SN/主板/MAC/密钥、存储与看门狗；调节 LCD 背光(0~255)、息屏 3 秒唤醒及系统截屏。",
                        "Reads SN/board/MAC/keys, storage & watchdog; adjusts LCD backlight, runs 3s screen-off wake, and takes screenshots.")));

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

        final String briPrefix = DemoI18n.t("屏幕背光亮度 setLcdBrightness (0~255): ", "LCD Backlight setLcdBrightness (0~255): ");
        final TextView briLabel = UiKit.makeInfoText(activity, briPrefix + "--");
        briLabel.setPadding(0, UiKit.dp(activity, 8), 0, 0);
        final SeekBar briBar = new SeekBar(activity);
        briBar.setMax(255);
        briBar.setProgress(128);
        briBar.setPadding(UiKit.dp(activity, 6), UiKit.dp(activity, 6), UiKit.dp(activity, 6), UiKit.dp(activity, 8));
        briBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar sb, int p, boolean fromUser) {
                briLabel.setText(briPrefix + p);
                if (fromUser) scheduleBrightnessCoalesced(p);
            }
            @Override public void onStartTrackingTouch(SeekBar sb) {}
            @Override public void onStopTrackingTouch(SeekBar sb) { scheduleBrightnessCoalesced(sb.getProgress()); }
        });
        infoCard.addView(briLabel);
        infoCard.addView(briBar);
        body.addView(infoCard);

        // Load initial backlight off UI thread
        runBg(() -> {
            int initBri = SuntekFaceDevice.getInstance().getLcdBrightness();
            if (initBri < 0) {
                initBri = Math.max(0, Math.min(255, Settings.System.getInt(
                        activity.getContentResolver(), Settings.System.SCREEN_BRIGHTNESS, 128)));
            }
            final int val = initBri;
            postUi(() -> { briBar.setProgress(val); briLabel.setText(briPrefix + val); });
        });

        // Card 2: Kiosk Bars & RTC Power Alarm
        LinearLayout kioskCard = UiKit.makeCard(activity);
        kioskCard.addView(UiKit.makeSectionHeader(activity,
                DemoI18n.t("Kiosk 导航栏/状态栏与 RTC 定时开关机", "Kiosk Bars & RTC Power Alarm"),
                DemoI18n.t("切换系统导航栏/状态栏显隐；定时开关机闭环将短暂测试 DAILY 计划后立即取消。",
                        "Toggles system NavBar/StatusBar visibility; RTC alarm roundtrip sets a brief DAILY schedule and cancels it.")));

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
        pwrCard.addView(UiKit.makeSectionHeader(activity,
                DemoI18n.t("电源控制（危险操作二次确认）", "Power Control (Confirmation Required)"),
                DemoI18n.t("直接调用 SDK reboot() / shutdown()，点击后将弹出确认框防止误触。",
                        "Invokes SDK reboot() / shutdown() with a confirmation dialog.")));
        LinearLayout pRow = UiKit.makeRow(activity);
        Button btnReboot = UiKit.makeButton(activity, DemoI18n.t("重启 (需确认)", "Reboot (Confirm)"), UiKit.BTN_DANGER, 1f);
        Button btnShutdown = UiKit.makeButton(activity, DemoI18n.t("关机 (需确认)", "Shutdown (Confirm)"), UiKit.BTN_DANGER, 1f);
        pRow.addView(btnReboot);
        pRow.addView(btnShutdown);
        pwrCard.addView(pRow);
        body.addView(pwrCard);

        btnInfo.setOnClickListener(v -> runBg(this::queryDeviceInfo));
        btnWdt.setOnClickListener(v -> runBg(() -> setOutput(
                DemoI18n.t("当前看门狗超时=", "Watchdog timeout=") + SuntekFaceDevice.getInstance().getWatchdogTimeout()
                        + DemoI18n.t(" 秒（-1为未启用）", " s (-1=disabled)"))));
        btnShot.setOnClickListener(v -> runBg(() -> {
            SuntekFaceDevice.getInstance().screenshot();
            setOutput(DemoI18n.t("✅ 已触发系统截屏 screenshot()", "✅ Triggered system screenshot()"));
        }));
        btnScreenTest.setOnClickListener(v -> runScreenSleepTest());
        btnNav.setOnClickListener(v -> toggleNavBar());
        btnStatus.setOnClickListener(v -> toggleStatusBar());
        btnAlarm.setOnClickListener(v -> runBg(this::runRtcAlarmRoundtrip));
        btnReboot.setOnClickListener(v -> confirmAction(DemoI18n.t("确认重启设备？", "Confirm Reboot?"), () -> SuntekFaceDevice.getInstance().reboot()));
        btnShutdown.setOnClickListener(v -> confirmAction(DemoI18n.t("确认立即关机？", "Confirm Shutdown?"), () -> SuntekFaceDevice.getInstance().shutdown()));
    }

    @Override
    void onDestroy() {
        super.onDestroy();
        if (activeDialog != null && activeDialog.isShowing()) {
            activeDialog.dismiss();
            activeDialog = null;
        }
    }

    private void queryDeviceInfo() throws Exception {
        SuntekFaceDevice dev = SuntekFaceDevice.getInstance();
        List<StorageVolume> vols = dev.getStorageInfos();
        Map<String, String> apps = dev.get3rdAppInfo();
        String txWxKey = dev.getTxWxKey(), faceCode = dev.getFaceCode();
        String empty = DemoI18n.t("(空)", "(empty)");
        setOutput(String.format(Locale.US,
                DemoI18n.t("型号=%s (%s) | SN=%s | 主板=%s | MAC=%s\n屏幕旋转=%d DPI=%d | 亮屏=%s | 卷数=%d | 第三方App=%d\nTxWxKey=%s | FaceCode=%s",
                        "Model=%s (%s) | SN=%s | Board=%s | MAC=%s\nRot=%d DPI=%d | ScreenOn=%s | Volumes=%d | 3rdApps=%d\nTxWxKey=%s | FaceCode=%s"),
                Build.MODEL, dev.getProductModel(), dev.getSerialNo(), dev.getBoardModel(), dev.getEthernetMAC(),
                dev.getScreenRotation(ScreenType.MAIN), dev.getLcdDensity(), dev.isScreenOn(), vols.size(), apps.size(),
                (txWxKey != null && !txWxKey.isEmpty()) ? txWxKey : empty,
                (faceCode != null && !faceCode.isEmpty()) ? faceCode : empty));
    }

    private void runScreenSleepTest() {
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
                try { dev.setScreenOnOff(true); dev.wakeup(); } catch (Throwable ignored) {}
                screenSleepBusy.set(false);
            }
            setOutput(DemoI18n.t("✅ 息屏 3 秒并自动唤醒完成 | isScreenOn=", "✅ Screen off 3s & wake completed | isScreenOn=") + dev.isScreenOn());
        });
    }

    private void toggleNavBar() {
        runBg(() -> {
            SuntekFaceDevice dev = SuntekFaceDevice.getInstance();
            int cur = dev.getNavigationBarVisibilityValue();
            boolean hidden = (cur == NavBarMode.HIDE.value || cur == NavBarMode.HIDE_ALWAYS.value
                    || cur == NavBarMode.HIDE_FOREVER.value || cur == NavBarMode.HIDE_ALWAYS_FOREVER.value);
            NavBarMode next = hidden ? NavBarMode.SHOW : NavBarMode.HIDE;
            dev.setNavigationBarVisibility(next);
            setOutput(DemoI18n.t("导航栏已切换为 ", "NavBar switched to ") + next.name() + "(" + next.value + ")");
        });
    }

    private void toggleStatusBar() {
        runBg(() -> {
            SuntekFaceDevice dev = SuntekFaceDevice.getInstance();
            int cur = dev.getExtendStatusBarVisibilityValue();
            StatusBarMode next = (cur == StatusBarMode.HIDE.value || cur == StatusBarMode.HIDE_FOREVER.value)
                    ? StatusBarMode.SHOW_EXPANDABLE : StatusBarMode.HIDE;
            dev.setExtendStatusBarVisibility(next);
            setOutput(DemoI18n.t("状态栏已切换为 ", "StatusBar switched to ") + next.name() + "(" + next.value + ")");
        });
    }

    private void runRtcAlarmRoundtrip() throws Exception {
        SuntekFaceDevice dev = SuntekFaceDevice.getInstance();
        AlarmConfig existing = dev.getPowerOnOffAlarmConfig();
        if (existing.enabled) {
            setOutput(DemoI18n.t("⚠️ 检测到设备已配置有效定时开关机 (", "⚠️ Active RTC alarm detected (")
                    + existing + DemoI18n.t(")，跳过闭环测试以免覆盖用户计划", "), skipped roundtrip to preserve user schedule"));
            return;
        }
        dev.setPowerOnOffAlarmCycle(AlarmCycleType.DAILY, null, new int[]{23, 55}, new int[]{7, 5});
        AlarmConfig setCfg = dev.getPowerOnOffAlarmConfig();
        SystemClock.sleep(80);
        dev.cancelPowerOnOffAlarm();
        setOutput(DemoI18n.t("定时开关机设置后=", "Alarm set=") + setCfg
                + DemoI18n.t("\n取消还原后=", "\nAlarm cleared=") + dev.getPowerOnOffAlarmConfig());
    }

    private void scheduleBrightnessCoalesced(int value) {
        if (destroyed) return;
        pendingBrightness.set(value);
        runBg(() -> {
            int val = pendingBrightness.getAndSet(-1);
            if (val >= 0 && !destroyed) {
                SuntekFaceDevice dev = SuntekFaceDevice.getInstance();
                dev.setLcdBrightness(val);
                int rb = dev.getLcdBrightness();
                setOutput(DemoI18n.t("✅ LCD 背光亮度已设为 ", "✅ LCD backlight brightness set to ") + val
                        + (rb >= 0 ? DemoI18n.t(" | 回读=", " | readback=") + rb : ""));
            }
        });
    }

    private void confirmAction(String title, final ThrowingTask action) {
        if (destroyed) return;
        if (activeDialog != null && activeDialog.isShowing()) activeDialog.dismiss();
        activeDialog = new AlertDialog.Builder(activity)
                .setTitle(title)
                .setMessage(DemoI18n.t("该操作会直接作用于实机硬件，请确认后执行。", "This action runs directly on device hardware. Proceed?"))
                .setPositiveButton(DemoI18n.t("确认执行", "Confirm"), (d, w) -> runBg(action))
                .setNegativeButton(DemoI18n.t("取消", "Cancel"), null)
                .show();
    }
}
