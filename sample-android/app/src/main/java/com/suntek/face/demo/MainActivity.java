package com.suntek.face.demo;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsetsController;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.graphics.Typeface;

import com.suntek.face.sdk.SdkBuildInfo;
import com.suntek.face.sdk.SuntekFaceDevice;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * SUNTEK FA Series SDK customer-facing 9-module Light-theme bilingual (EN / ZH) Demo entry point:
 * <ol>
 *   <li>Auto Check ({@link AutoCheckPanel})</li>
 *   <li>Dual Cam ({@link DualCameraPanel})</li>
 *   <li>Audio ({@link AudioPanel})</li>
 *   <li>Relay &amp; LED ({@link RelayLightPanel})</li>
 *   <li>GPIO &amp; Wiegand ({@link GpioWiegandPanel})</li>
 *   <li>NFC &amp; Scan ({@link NfcScanPanel})</li>
 *   <li>UART &amp; USB ({@link SerialUsbPanel})</li>
 *   <li>Network &amp; APK ({@link NetworkInstallPanel})</li>
 *   <li>System &amp; Power ({@link SystemPanel})</li>
 * </ol>
 */
public class MainActivity extends Activity {
    private static final int TAB_AUTO = 0;
    private static final int TAB_CAMERA = 1;
    private static final int TAB_AUDIO = 2;
    private static final int TAB_RELAY_LIGHT = 3;
    private static final int TAB_GPIO_WIEGAND = 4;
    private static final int TAB_NFC_SCAN = 5;
    private static final int TAB_SERIAL_USB = 6;
    private static final int TAB_NETWORK_INSTALL = 7;
    private static final int TAB_SYSTEM = 8;

    private static final String STATE_TAB = "active_tab";
    private static final String EXTRA_APPLY_RECREATE = "_apply_on_recreate";
    private static final int REQ_PERMISSIONS = 1000;

    private FrameLayout contentContainer;
    private TextView statusBanner;
    private TextView svcChip;
    private final Button[] tabButtons = new Button[9];
    private final View[] tabPanels = new View[9];

    private AutoCheckPanel autoCheckPanel;
    private DualCameraPanel dualCameraPanel;
    private AudioPanel audioPanel;
    private RelayLightPanel relayLightPanel;
    private GpioWiegandPanel gpioWiegandPanel;
    private NfcScanPanel nfcScanPanel;
    private SerialUsbPanel serialUsbPanel;
    private NetworkInstallPanel networkInstallPanel;
    private SystemPanel systemPanel;
    private SystemMonitorBar systemMonitorBar;

    private int currentTab = TAB_AUTO;
    private boolean permissionDialogInFlight = false;
    private boolean pendingCameraStartAfterPermission = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        Intent launch = getIntent();
        DemoI18n.init(this, launch != null ? launch.getStringExtra("lang") : null);
        super.onCreate(savedInstanceState);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(UiKit.BG_PAGE);

        // Single clean white header card (Manifest uses Light.NoActionBar -> zero duplicate title)
        LinearLayout headerWrap = new LinearLayout(this);
        headerWrap.setOrientation(LinearLayout.VERTICAL);
        headerWrap.setBackgroundColor(UiKit.BG_HEADER);
        int hPad = UiKit.dp(this, 12);
        int vPad = UiKit.dp(this, 10);
        headerWrap.setPadding(hPad, vPad, hPad, UiKit.dp(this, 8));

        LinearLayout headerRow = new LinearLayout(this);
        headerRow.setOrientation(LinearLayout.HORIZONTAL);
        headerRow.setGravity(Gravity.CENTER_VERTICAL);

        TextView title = new TextView(this);
        title.setText(DemoI18n.t(
                "人脸终端 SDK 演示 v" + SdkBuildInfo.SDK_VERSION,
                "Face Terminal SDK Demo v" + SdkBuildInfo.SDK_VERSION));
        title.setTextColor(UiKit.TEXT_PRIMARY);
        title.setTextSize(17f);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setLayoutParams(new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        headerRow.addView(title);

        svcChip = UiKit.makeStatusChip(this, DemoI18n.t("探测中", "Probing"),
                UiKit.CHIP_NEUTRAL_BG, UiKit.CHIP_NEUTRAL_FG);
        LinearLayout.LayoutParams chipLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        chipLp.rightMargin = UiKit.dp(this, 6);
        svcChip.setLayoutParams(chipLp);
        headerRow.addView(svcChip);

        Button btnLang = UiKit.makeButton(this, DemoI18n.isZh() ? "EN" : "中文", UiKit.ACCENT_TEAL, 0f);
        btnLang.setMinHeight(UiKit.dp(this, 36));
        btnLang.setMinimumHeight(UiKit.dp(this, 36));
        btnLang.setPadding(UiKit.dp(this, 12), UiKit.dp(this, 4), UiKit.dp(this, 12), UiKit.dp(this, 4));
        btnLang.setOnClickListener(v -> {
            DemoI18n.toggle(MainActivity.this);
            recreate();
        });
        headerRow.addView(btnLang);
        headerWrap.addView(headerRow);

        statusBanner = new TextView(this);
        statusBanner.setTextColor(UiKit.TEXT_MUTED);
        statusBanner.setTextSize(11.5f);
        LinearLayout.LayoutParams banLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        banLp.topMargin = UiKit.dp(this, 3);
        banLp.bottomMargin = UiKit.dp(this, 8);
        statusBanner.setLayoutParams(banLp);
        headerWrap.addView(statusBanner);

        // 3 x 3 all-visible tab grid for focused single-purpose modules
        String[] labels = {
                DemoI18n.t("一键自检", "Auto Check"),
                DemoI18n.t("双摄视觉", "Dual Cam"),
                DemoI18n.t("音频对讲", "Audio"),
                DemoI18n.t("门禁灯控", "Relay & LED"),
                DemoI18n.t("GPIO/韦根", "GPIO & WG"),
                DemoI18n.t("NFC/扫码", "NFC & Scan"),
                DemoI18n.t("串口/USB", "UART & USB"),
                DemoI18n.t("网络/安装", "Net & APK"),
                DemoI18n.t("系统/电源", "System")
        };

        LinearLayout tabRow1 = new LinearLayout(this);
        tabRow1.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout tabRow2 = new LinearLayout(this);
        tabRow2.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout tabRow3 = new LinearLayout(this);
        tabRow3.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rowMarginLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rowMarginLp.topMargin = UiKit.dp(this, 5);
        tabRow2.setLayoutParams(rowMarginLp);
        LinearLayout.LayoutParams row3Lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        row3Lp.topMargin = UiKit.dp(this, 5);
        tabRow3.setLayoutParams(row3Lp);

        for (int i = 0; i < labels.length; i++) {
            final int idx = i;
            Button b = UiKit.makeTabButton(this, labels[i]);
            int compactH = UiKit.dp(this, 36);
            b.setMinHeight(compactH);
            b.setMinimumHeight(compactH);
            b.setOnClickListener(v -> selectTab(idx, idx == TAB_CAMERA));
            tabButtons[i] = b;
            if (i < 3) {
                tabRow1.addView(b);
            } else if (i < 6) {
                tabRow2.addView(b);
            } else {
                tabRow3.addView(b);
            }
        }
        headerWrap.addView(tabRow1);
        headerWrap.addView(tabRow2);
        headerWrap.addView(tabRow3);
        root.addView(headerWrap);

        View divider = new View(this);
        divider.setBackgroundColor(UiKit.BORDER_SUBTLE);
        divider.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, UiKit.dp(this, 1))));
        root.addView(divider);

        FrameLayout overlayHost = new FrameLayout(this);
        overlayHost.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1.0f));

        contentContainer = new FrameLayout(this);
        contentContainer.setPadding(hPad, UiKit.dp(this, 10), hPad, UiKit.dp(this, 76));
        contentContainer.setLayoutParams(new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        overlayHost.addView(contentContainer);

        systemMonitorBar = new SystemMonitorBar(this, () -> {
            int bottomPad = UiKit.dp(this, systemMonitorBar.isCollapsed() ? 54 : 76);
            contentContainer.setPadding(hPad, UiKit.dp(this, 10), hPad, bottomPad);
        });
        overlayHost.addView(systemMonitorBar.getView());
        root.addView(overlayHost);
        setContentView(root);
        applyLightStatusBar();

        refreshBanner();

        boolean applyLaunchIntent = (savedInstanceState == null)
                || (launch != null && launch.getBooleanExtra(EXTRA_APPLY_RECREATE, false));
        if (launch != null) {
            launch.removeExtra(EXTRA_APPLY_RECREATE);
        }

        if (applyLaunchIntent) {
            if (!handleIntent(launch)) {
                selectTab(TAB_AUTO, false);
            }
            requestAllStartupPermissions();
        } else {
            int restoredTab = savedInstanceState.getInt(STATE_TAB, TAB_AUTO);
            if (restoredTab < 0 || restoredTab >= tabPanels.length) {
                restoredTab = TAB_AUTO;
            }
            selectTab(restoredTab, restoredTab == TAB_CAMERA);
            requestAllStartupPermissions();
        }
    }

    @SuppressWarnings("deprecation")
    private void applyLightStatusBar() {
        if (getWindow() == null) {
            return;
        }
        getWindow().setStatusBarColor(UiKit.BG_HEADER);
        if (Build.VERSION.SDK_INT >= 30) {
            WindowInsetsController c = getWindow().getInsetsController();
            if (c != null) {
                c.setSystemBarsAppearance(
                        WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS,
                        WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS);
            }
        } else if (Build.VERSION.SDK_INT >= 23) {
            View decor = getWindow().getDecorView();
            if (decor != null) {
                decor.setSystemUiVisibility(decor.getSystemUiVisibility() | View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);
            }
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putInt(STATE_TAB, currentTab);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (intent != null && intent.hasExtra("lang")) {
            String reqLang = intent.getStringExtra("lang");
            String norm = DemoI18n.LANG_ZH.equalsIgnoreCase(reqLang)
                    ? DemoI18n.LANG_ZH
                    : (DemoI18n.LANG_EN.equalsIgnoreCase(reqLang) ? DemoI18n.LANG_EN : DemoI18n.lang());
            if (!norm.equals(DemoI18n.lang())) {
                DemoI18n.init(this, norm);
                intent.putExtra(EXTRA_APPLY_RECREATE, true);
                recreate();
                return;
            }
        }
        handleIntent(intent);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (systemMonitorBar != null) {
            systemMonitorBar.onResume();
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (systemMonitorBar != null) {
            systemMonitorBar.onPause();
        }
        if (audioPanel != null) {
            audioPanel.onPause();
        }
        if (dualCameraPanel != null) {
            dualCameraPanel.stopBoth();
        }
        if (nfcScanPanel != null) {
            nfcScanPanel.onPause();
        }
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (currentTab == TAB_NFC_SCAN && nfcScanPanel != null && nfcScanPanel.handleKeyEvent(event)) {
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (systemMonitorBar != null) systemMonitorBar.onDestroy();
        if (autoCheckPanel != null) autoCheckPanel.onDestroy();
        if (dualCameraPanel != null) dualCameraPanel.onDestroy();
        if (audioPanel != null) audioPanel.onDestroy();
        if (relayLightPanel != null) relayLightPanel.onDestroy();
        if (gpioWiegandPanel != null) gpioWiegandPanel.onDestroy();
        if (nfcScanPanel != null) nfcScanPanel.onDestroy();
        if (serialUsbPanel != null) serialUsbPanel.onDestroy();
        if (networkInstallPanel != null) networkInstallPanel.onDestroy();
        if (systemPanel != null) systemPanel.onDestroy();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_PERMISSIONS) {
            permissionDialogInFlight = false;
            if (pendingCameraStartAfterPermission
                    && checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
                    && dualCameraPanel != null) {
                pendingCameraStartAfterPermission = false;
                dualCameraPanel.startBoth();
            }
        }
    }

    private View ensurePanelCreated(int idx) {
        if (tabPanels[idx] != null) {
            return tabPanels[idx];
        }
        View created;
        switch (idx) {
            case TAB_AUTO:
                autoCheckPanel = new AutoCheckPanel(this, this::refreshBanner);
                created = autoCheckPanel.getView();
                break;
            case TAB_CAMERA:
                dualCameraPanel = new DualCameraPanel(this, () -> {
                    pendingCameraStartAfterPermission = true;
                    requestPermissionsCoordinated(Manifest.permission.CAMERA);
                });
                created = dualCameraPanel.getView();
                break;
            case TAB_AUDIO:
                audioPanel = new AudioPanel(this, () -> requestPermissionsCoordinated(Manifest.permission.RECORD_AUDIO));
                created = audioPanel.getView();
                break;
            case TAB_RELAY_LIGHT:
                relayLightPanel = new RelayLightPanel(this);
                created = relayLightPanel.getView();
                break;
            case TAB_GPIO_WIEGAND:
                gpioWiegandPanel = new GpioWiegandPanel(this);
                created = gpioWiegandPanel.getView();
                break;
            case TAB_NFC_SCAN:
                nfcScanPanel = new NfcScanPanel(this);
                created = nfcScanPanel.getView();
                break;
            case TAB_SERIAL_USB:
                serialUsbPanel = new SerialUsbPanel(this);
                created = serialUsbPanel.getView();
                break;
            case TAB_NETWORK_INSTALL:
                networkInstallPanel = new NetworkInstallPanel(this);
                created = networkInstallPanel.getView();
                break;
            case TAB_SYSTEM:
            default:
                systemPanel = new SystemPanel(this);
                created = systemPanel.getView();
                break;
        }
        tabPanels[idx] = created;
        contentContainer.addView(created, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        return created;
    }

    private void selectTab(int idx, boolean autoStartCamera) {
        currentTab = idx;
        ensurePanelCreated(idx);
        for (int i = 0; i < tabPanels.length; i++) {
            if (tabPanels[i] != null) {
                tabPanels[i].setVisibility(i == idx ? View.VISIBLE : View.GONE);
            }
            UiKit.setTabButtonActive(tabButtons[i], i == idx);
        }
        if (idx == TAB_RELAY_LIGHT && relayLightPanel != null) {
            relayLightPanel.refreshFillLights();
        }
        if (idx == TAB_CAMERA && dualCameraPanel != null) {
            dualCameraPanel.refreshFillLightState();
        }
        if (idx != TAB_AUDIO && audioPanel != null) {
            audioPanel.onPause();
        }
        if (nfcScanPanel != null) {
            nfcScanPanel.onTabSelected(idx == TAB_NFC_SCAN);
        }
        if (idx != TAB_CAMERA && dualCameraPanel != null) {
            pendingCameraStartAfterPermission = false;
            dualCameraPanel.stopBoth();
        } else if (idx == TAB_CAMERA && autoStartCamera && dualCameraPanel != null) {
            if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
                pendingCameraStartAfterPermission = false;
                dualCameraPanel.startBoth();
            } else {
                pendingCameraStartAfterPermission = true;
            }
        }
    }

    private boolean handleIntent(Intent intent) {
        if (intent == null) {
            return false;
        }
        String tab = intent.getStringExtra("initial_tab");
        if ("camera".equalsIgnoreCase(tab)) {
            selectTab(TAB_CAMERA, true);
            return true;
        } else if ("audio".equalsIgnoreCase(tab)) {
            selectTab(TAB_AUDIO, false);
            return true;
        } else if ("relay".equalsIgnoreCase(tab) || "hardware".equalsIgnoreCase(tab)) {
            selectTab(TAB_RELAY_LIGHT, false);
            return true;
        } else if ("gpio".equalsIgnoreCase(tab) || "wiegand".equalsIgnoreCase(tab)) {
            selectTab(TAB_GPIO_WIEGAND, false);
            return true;
        } else if ("nfc".equalsIgnoreCase(tab)) {
            selectTab(TAB_NFC_SCAN, false);
            nfcScanPanel.selectSubTab(NfcScanPanel.SUB_NFC);
            return true;
        } else if ("scan".equalsIgnoreCase(tab) || "qr".equalsIgnoreCase(tab)) {
            selectTab(TAB_NFC_SCAN, false);
            nfcScanPanel.selectSubTab(NfcScanPanel.SUB_SCAN);
            return true;
        } else if ("serial".equalsIgnoreCase(tab) || "usb".equalsIgnoreCase(tab) || "peripheral".equalsIgnoreCase(tab)) {
            selectTab(TAB_SERIAL_USB, false);
            return true;
        } else if ("network".equalsIgnoreCase(tab) || "install".equalsIgnoreCase(tab)) {
            selectTab(TAB_NETWORK_INSTALL, false);
            return true;
        } else if ("system".equalsIgnoreCase(tab) || "power".equalsIgnoreCase(tab)) {
            selectTab(TAB_SYSTEM, false);
            return true;
        } else if ("auto".equalsIgnoreCase(tab)) {
            selectTab(TAB_AUTO, false);
            if (!intent.getBooleanExtra("auto_run", false) && !intent.getBooleanExtra("autorun", false)) {
                return true;
            }
        }
        if (intent.getBooleanExtra("auto_run", false) || intent.getBooleanExtra("autorun", false)) {
            selectTab(TAB_AUTO, false);
            autoCheckPanel.triggerSuite(true);
            return true;
        }
        return false;
    }

    private void requestAllStartupPermissions() {
        if (Build.VERSION.SDK_INT >= 31) {
            requestPermissionsCoordinated(
                    Manifest.permission.CAMERA,
                    Manifest.permission.RECORD_AUDIO,
                    Manifest.permission.BLUETOOTH_CONNECT);
        } else {
            requestPermissionsCoordinated(
                    Manifest.permission.CAMERA,
                    Manifest.permission.RECORD_AUDIO);
        }
    }

    private void requestPermissionsCoordinated(String... candidates) {
        if (permissionDialogInFlight) {
            return;
        }
        List<String> needed = new ArrayList<>();
        for (String perm : candidates) {
            if (checkSelfPermission(perm) != PackageManager.PERMISSION_GRANTED) {
                needed.add(perm);
            }
        }
        if (!needed.isEmpty()) {
            permissionDialogInFlight = true;
            requestPermissions(needed.toArray(new String[0]), REQ_PERMISSIONS);
        }
    }

    private void refreshBanner() {
        Thread t = new Thread(() -> {
            boolean avail = SuntekFaceDevice.isAvailable();
            String msg;
            boolean ok = false;
            if (avail) {
                try {
                    float api = SuntekFaceDevice.getInstance().getApiVersion();
                    ok = true;
                    msg = String.format(Locale.US,
                            DemoI18n.t(
                                    "适配基线：%s | [%s] API v%.1f | 本机：%s",
                                    "Target: %s | [%s] API v%.1f | Device: %s"),
                            SdkBuildInfo.TARGET_FIRMWARE,
                            SuntekFaceDevice.getBoundServiceName(), api, Build.MODEL);
                } catch (Throwable th) {
                    msg = DemoI18n.t("服务已找到但读取版本失败：", "Service found, version read failed: ")
                            + th.getMessage();
                }
            } else {
                msg = DemoI18n.t("❌ 未检测到 suntek 系统服务", "❌ suntek system service not detected");
            }
            final String text = msg;
            final boolean connected = ok;
            runOnUiThread(() -> {
                statusBanner.setText(text);
                UiKit.updateStatusChip(
                        svcChip,
                        connected ? DemoI18n.t("SDK 已连接", "SDK Ready") : DemoI18n.t("未连接", "Offline"),
                        connected ? UiKit.CHIP_GREEN_BG : UiKit.CHIP_RED_BG,
                        connected ? UiKit.CHIP_GREEN_FG : UiKit.CHIP_RED_FG);
            });
        }, "BannerProbe");
        t.setDaemon(true);
        t.start();
    }
}
