package com.suntek.face.demo;

import android.app.Activity;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;

import com.suntek.face.sdk.Callbacks;
import com.suntek.face.sdk.SuntekFaceDevice;

import java.io.ByteArrayOutputStream;
import java.io.FileDescriptor;
import java.nio.charset.StandardCharsets;
import java.text.DateFormat;
import java.util.ArrayDeque;
import java.util.Date;
import java.util.Deque;
import java.util.Locale;

/**
 * Module 6: Separated NFC Reader &amp; Barcode/QR Scanner diagnostic sub-tabs.
 *
 * <p>Customer reference highlights:
 * <ul>
 *   <li>Peripheral NFC &amp; HID/UART scanning stay decoupled from {@code suntek-face-sdk}.</li>
 *   <li>Optional relay unlock invokes {@link SuntekFaceDevice#pulseRelayAsync(long, Callbacks.RelayPulseCallback)}
 *       and defaults to OFF so accidental triggers never actuate door locks.</li>
 *   <li>Native driver loading runs off the UI thread; sub-tabs isolate HID capture and RF polling.</li>
 * </ul>
 */
final class NfcScanPanel {
    static final int SUB_NFC = 0;
    static final int SUB_SCAN = 1;

    private static final String[] TRANSPORT_LABELS = {
            "USB (ComPro HID/Bulk)", "UART /dev/ttyS0", "UART /dev/ttyS1",
            "UART /dev/ttyS3", "UART /dev/ttyS6", "UART /dev/ttyS7"
    };
    private static final String[] TRANSPORT_TTY = {null, "/dev/ttyS0", "/dev/ttyS1", "/dev/ttyS3", "/dev/ttyS6", "/dev/ttyS7"};
    private static final int[] BAUD_VALUES = {115200, 9600, 38400, 57600};
    private static final int[] POLL_MS = {200, 400, 800, 1500};
    private static final long[] DEDUP_MS = {0L, 1500L, 3000L, 5000L};
    private static final int[] MAX_SECTORS = {3, 6, 16};
    private static final byte[] READER_MODES = {1, 2, 3, 4};
    private static final String[] UART_SCAN_NODES = {"/dev/ttyS0", "/dev/ttyS1", "/dev/ttyS3", "/dev/ttyS6", "/dev/ttyS7"};
    private static final int[] SCAN_TIMEOUT_MS = {80, 150, 300, 500};

    private final Activity activity;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final LinearLayout rootView;
    private final Button btnSubNfc, btnSubScan;
    private final LinearLayout nfcPageView, scanPageView;
    private int activeSubTab = SUB_NFC;

    // NFC UI & Engine
    private final TextView nfcOutView, nfcStateChip, nfcCountChip, nfcSpeedChip, nfcHistoryView;
    private final Deque<String> nfcHistoryLines = new ArrayDeque<>();
    private final NfcReaderEngine nfcEngine = new NfcReaderEngine();
    private final Button btnNfcPoll;
    private final Spinner transportSpinner, baudSpinner, pollIntervalSpinner, dedupSpinner, keyModeSpinner, maxSectorsSpinner, readerModeSpinner;
    private final EditText keyHexEdit;
    private final CheckBox cbTypeA, cbTypeB, cbIso15693, cbTypeF, cbReadContent, cbBeep, cbNfcDoorLink;

    // Scanner UI & Analyzer
    private final TextView scanOutView, scanStateChip, scanCountChip, scanSpeedChip, scanHistoryView;
    private final Deque<String> scanHistoryLines = new ArrayDeque<>();
    private final BarcodeScannerAnalyzer scannerAnalyzer = new BarcodeScannerAnalyzer();
    private final Button btnHidCapture, btnUartScan;
    private final Spinner uartScanSpinner, scanTimeoutSpinner, terminatorSpinner;
    private final CheckBox cbParseAim, cbScanDedup, cbScanDoorLink;
    private final EditText manualScanEdit;

    private volatile boolean tabSelected = false, destroyed = false, hidCaptureEnabled = true, uartScanning = false;
    private Thread uartScanThread;
    private int nfcDetectCount = 0, scanDetectCount = 0;
    private String lastScanText = "", hidSourceDesc = "HID Keyboard Wedge";
    private long lastScanAtMs = 0L, hidFirstCharNanos = 0L, hidLastCharNanos = 0L;
    private final StringBuilder hidBuffer = new StringBuilder();
    private final Runnable hidTimeoutTask = () -> flushHidBuffer("TIMEOUT");

    NfcScanPanel(Activity activity) {
        this.activity = activity;
        rootView = new LinearLayout(activity);
        rootView.setOrientation(LinearLayout.VERTICAL);

        // Top Sub-Tab Switcher Bar
        LinearLayout subTabBar = new LinearLayout(activity);
        subTabBar.setOrientation(LinearLayout.HORIZONTAL);
        subTabBar.setBackground(UiKit.makeRoundRect(activity, UiKit.BG_CARD, 10, UiKit.BORDER_SUBTLE, 1));
        int barPad = UiKit.dp(activity, 4);
        subTabBar.setPadding(barPad, barPad, barPad, barPad);
        LinearLayout.LayoutParams barLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        barLp.bottomMargin = UiKit.dp(activity, 8);
        subTabBar.setLayoutParams(barLp);

        int subH = UiKit.dp(activity, 38);
        btnSubNfc = UiKit.makeTabButton(activity, DemoI18n.t("NFC 读卡", "NFC Reader"));
        btnSubNfc.setMinHeight(subH);
        btnSubNfc.setMinimumHeight(subH);
        btnSubScan = UiKit.makeTabButton(activity, DemoI18n.t("扫码测试", "Barcode & QR"));
        btnSubScan.setMinHeight(subH);
        btnSubScan.setMinimumHeight(subH);
        btnSubNfc.setOnClickListener(v -> selectSubTab(SUB_NFC));
        btnSubScan.setOnClickListener(v -> selectSubTab(SUB_SCAN));
        subTabBar.addView(btnSubNfc);
        subTabBar.addView(btnSubScan);
        rootView.addView(subTabBar);

        FrameLayout pageHost = new FrameLayout(activity);
        pageHost.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1.0f));

        // ==================== Sub-Page 1: NFC Reader ====================
        nfcPageView = new LinearLayout(activity);
        nfcPageView.setOrientation(LinearLayout.VERTICAL);
        final String nfcReady = DemoI18n.t(
                "等待 NFC 读卡...\n提示：点击「开启 NFC 轮询」或「单次读卡」检测 USB/串口读卡器与卡片。",
                "Ready for NFC card...\nTip: Tap 'Start NFC Poll' or 'Read Once' to probe USB/UART reader.");
        UiKit.PinnedOutputCard nfcPinned = UiKit.makePinnedOutputCard(
                activity, DemoI18n.t("NFC 读卡详细回执（置顶）", "NFC Reader Output (Pinned)"),
                DemoI18n.t("清空", "Clear"), 136, v -> setNfcOutput(nfcReady));
        nfcOutView = nfcPinned.outputView;
        nfcOutView.setText(nfcReady);

        LinearLayout nfcChipRow = UiKit.makeRow(activity);
        nfcChipRow.setPadding(0, 0, 0, UiKit.dp(activity, 4));
        nfcStateChip = UiKit.makeStatusChip(activity, DemoI18n.t("NFC 检测中", "NFC Checking"),
                UiKit.CHIP_NEUTRAL_BG, UiKit.CHIP_NEUTRAL_FG);
        nfcCountChip = UiKit.makeStatusChip(activity, DemoI18n.t("读卡: 0", "Cards: 0"),
                UiKit.CHIP_BLUE_BG, UiKit.CHIP_BLUE_FG);
        nfcSpeedChip = UiKit.makeStatusChip(activity, DemoI18n.t("耗时: --", "Time: --"),
                UiKit.CHIP_NEUTRAL_BG, UiKit.CHIP_NEUTRAL_FG);
        UiKit.addChipsToRow(activity, nfcChipRow, nfcStateChip, nfcCountChip, nfcSpeedChip);
        nfcPinned.root.addView(nfcChipRow, 1);
        nfcPageView.addView(nfcPinned.root);

        LinearLayout nfcBody = addScrollBody(nfcPageView);

        // NFC Card 1: Actions
        LinearLayout nfcActCard = UiKit.makeCard(activity);
        nfcActCard.addView(UiKit.makeSectionHeader(activity,
                DemoI18n.t("1. 读卡操作与诊断", "1. Reader Actions & Diagnostics"),
                DemoI18n.t("支持连续轮询与单次探测；读取固件/SN/模式，或触发蜂鸣与射频复位。",
                        "Run continuous polling or single-shot probes; query firmware/SN/mode, beep, or RF reset.")));
        LinearLayout nfcAct1 = UiKit.makeRow(activity);
        btnNfcPoll = UiKit.makeButton(activity, DemoI18n.t("开启 NFC 轮询", "Start NFC Poll"), UiKit.ACCENT_BLUE, 1.2f);
        Button btnNfcOnce = UiKit.makeButton(activity, DemoI18n.t("单次读卡", "Read Once"), UiKit.ACCENT_TEAL, 1f);
        Button btnNfcInfo = UiKit.makeButton(activity, DemoI18n.t("读卡器信息", "Reader Info"), UiKit.BTN_NEUTRAL, 1f);
        nfcAct1.addView(btnNfcPoll);
        nfcAct1.addView(btnNfcOnce);
        nfcAct1.addView(btnNfcInfo);
        nfcActCard.addView(nfcAct1);

        LinearLayout nfcAct2 = UiKit.makeRow(activity);
        Button btnBeep = UiKit.makeButton(activity, DemoI18n.t("蜂鸣器测试", "Beep Test"), UiKit.BTN_NEUTRAL, 1f);
        Button btnRfReset = UiKit.makeButton(activity, DemoI18n.t("射频复位", "RF Reset"), UiKit.BTN_NEUTRAL, 1f);
        nfcAct2.addView(btnBeep);
        nfcAct2.addView(btnRfReset);
        nfcActCard.addView(nfcAct2);
        nfcBody.addView(nfcActCard);

        // NFC Card 2: Config
        LinearLayout nfcCfgCard = UiKit.makeCard(activity);
        nfcCfgCard.addView(UiKit.makeSectionHeader(activity,
                DemoI18n.t("2. NFC 协议与读卡配置", "2. NFC Protocol & Reader Configuration"),
                DemoI18n.t("默认仅开启 14443-A 以获得极速轮询；可按需勾选其他协议。联动开门默认关闭。",
                        "Defaults to 14443-A for maximum polling speed; enable extra protocols as needed. Relay unlock defaults to OFF.")));

        nfcCfgCard.addView(UiKit.makeGroupLabel(activity, DemoI18n.t("传输通道与波特率", "Transport & Baud Rate")));
        LinearLayout trRow = UiKit.makeRow(activity);
        transportSpinner = UiKit.makeStyledSpinner(activity, TRANSPORT_LABELS);
        UiKit.setWeightedView(transportSpinner, 1.4f, 0);
        baudSpinner = UiKit.makeStyledSpinner(activity, new String[]{"115200 bps", "9600 bps", "38400 bps", "57600 bps"});
        UiKit.setWeightedView(baudSpinner, 1f, 6);
        trRow.addView(transportSpinner);
        trRow.addView(baudSpinner);
        nfcCfgCard.addView(trRow);

        nfcCfgCard.addView(UiKit.makeGroupLabel(activity, DemoI18n.t("支持协议", "Enabled Protocols")));
        LinearLayout protoRow = UiKit.makeRow(activity);
        cbTypeA = UiKit.makeCheckBox(activity, "14443-A", true);
        cbTypeB = UiKit.makeCheckBox(activity, "14443-B", false);
        cbIso15693 = UiKit.makeCheckBox(activity, "15693", false);
        cbTypeF = UiKit.makeCheckBox(activity, "FeliCa", false);
        protoRow.addView(cbTypeA);
        protoRow.addView(cbTypeB);
        protoRow.addView(cbIso15693);
        protoRow.addView(cbTypeF);
        nfcCfgCard.addView(protoRow);

        nfcCfgCard.addView(UiKit.makeGroupLabel(activity, DemoI18n.t("轮询周期与去重冷却", "Poll Interval & Dedup Cooldown")));
        LinearLayout timingRow = UiKit.makeRow(activity);
        pollIntervalSpinner = UiKit.makeStyledSpinner(activity, new String[]{
                DemoI18n.t("轮询 200ms", "Poll 200ms"), DemoI18n.t("轮询 400ms", "Poll 400ms"),
                DemoI18n.t("轮询 800ms", "Poll 800ms"), DemoI18n.t("轮询 1500ms", "Poll 1500ms")
        });
        UiKit.setWeightedView(pollIntervalSpinner, 1f, 0);
        dedupSpinner = UiKit.makeStyledSpinner(activity, new String[]{
                DemoI18n.t("不去重 0s", "No Dedup"), DemoI18n.t("去重 1.5s", "Dedup 1.5s"),
                DemoI18n.t("去重 3.0s", "Dedup 3.0s"), DemoI18n.t("去重 5.0s", "Dedup 5.0s")
        });
        dedupSpinner.setSelection(2);
        UiKit.setWeightedView(dedupSpinner, 1f, 6);
        timingRow.addView(pollIntervalSpinner);
        timingRow.addView(dedupSpinner);
        nfcCfgCard.addView(timingRow);

        nfcCfgCard.addView(UiKit.makeGroupLabel(activity, DemoI18n.t("Mifare 认证与读取扇区", "Mifare Authentication & Sectors")));
        LinearLayout authRow = UiKit.makeRow(activity);
        keyModeSpinner = UiKit.makeStyledSpinner(activity, new String[]{"Key A (0x60)", "Key B (0x61)"});
        UiKit.setWeightedView(keyModeSpinner, 1.05f, 0);
        keyHexEdit = UiKit.makeEditText(activity, "FFFFFFFFFFFF", "FFFFFFFFFFFF");
        UiKit.setWeightedView(keyHexEdit, 1.15f, 6);
        maxSectorsSpinner = UiKit.makeStyledSpinner(activity, new String[]{
                DemoI18n.t("读 3 扇区", "3 Sectors"), DemoI18n.t("读 6 扇区", "6 Sectors"), DemoI18n.t("读 16 扇区", "16 Sectors")
        });
        UiKit.setWeightedView(maxSectorsSpinner, 0.9f, 6);
        authRow.addView(keyModeSpinner);
        authRow.addView(keyHexEdit);
        authRow.addView(maxSectorsSpinner);
        nfcCfgCard.addView(authRow);

        nfcCfgCard.addView(UiKit.makeGroupLabel(activity, DemoI18n.t("读卡器硬件工作模式", "Reader Hardware Mode")));
        LinearLayout modeRow = UiKit.makeRow(activity);
        readerModeSpinner = UiKit.makeStyledSpinner(activity, new String[]{
                DemoI18n.t("模式 1: 读写模式 (Read/Write)", "Mode 1: Read/Write"),
                DemoI18n.t("模式 2: 只读十进制 (Dec)", "Mode 2: Read-Only Dec"),
                DemoI18n.t("模式 3: 只读十六进制 (Hex)", "Mode 3: Read-Only Hex"),
                DemoI18n.t("模式 4: 只读带头 (Header)", "Mode 4: Read-Only Header")
        });
        UiKit.setWeightedView(readerModeSpinner, 1.6f, 0);
        Button btnSetMode = UiKit.makeButton(activity, DemoI18n.t("设置模式", "Set Mode"), UiKit.ACCENT_TEAL, 0.8f);
        modeRow.addView(readerModeSpinner);
        modeRow.addView(btnSetMode);
        nfcCfgCard.addView(modeRow);

        nfcCfgCard.addView(UiKit.makeGroupLabel(activity, DemoI18n.t("读卡行为与门禁联动", "Behavior & Relay Unlock")));
        LinearLayout nfcOptRow = UiKit.makeRow(activity);
        cbReadContent = UiKit.makeCheckBox(activity, DemoI18n.t("读卡内容", "Read Content"), true);
        cbBeep = UiKit.makeCheckBox(activity, DemoI18n.t("蜂鸣提示", "Beep"), true);
        cbNfcDoorLink = UiKit.makeCheckBox(activity, DemoI18n.t("刷卡联动开门(1.5s)", "Unlock Relay(1.5s)"), false);
        nfcOptRow.addView(cbReadContent);
        nfcOptRow.addView(cbBeep);
        nfcOptRow.addView(cbNfcDoorLink);
        nfcCfgCard.addView(nfcOptRow);
        nfcBody.addView(nfcCfgCard);

        LinearLayout nfcHistCard = UiKit.makeCard(activity);
        nfcHistCard.addView(UiKit.makeSectionHeader(activity,
                DemoI18n.t("3. NFC 近期读卡记录（最近 20 条）", "3. Recent NFC Events (Last 20)"), null));
        nfcHistoryView = makeMonoHistoryView();
        nfcHistCard.addView(nfcHistoryView);
        nfcBody.addView(nfcHistCard);

        // ==================== Sub-Page 2: Barcode / QR Scanner ====================
        scanPageView = new LinearLayout(activity);
        scanPageView.setOrientation(LinearLayout.VERTICAL);
        final String scanReady = DemoI18n.t(
                "等待扫码输入...\n提示：USB HID 扫码枪在本页签直接对着条码/二维码扫码即可自动捕获；也可开启串口扫码或使用手动解析框。",
                "Ready for Barcode / QR scan...\nTip: Scan directly with a USB HID scanner on this tab, enable UART scan, or use the manual box.");
        UiKit.PinnedOutputCard scanPinned = UiKit.makePinnedOutputCard(
                activity, DemoI18n.t("扫码解码与规格回执（置顶）", "Scanner Speed & Symbology Output (Pinned)"),
                DemoI18n.t("清空", "Clear"), 144, v -> setScanOutput(scanReady));
        scanOutView = scanPinned.outputView;
        scanOutView.setText(scanReady);

        LinearLayout scanChipRow = UiKit.makeRow(activity);
        scanChipRow.setPadding(0, 0, 0, UiKit.dp(activity, 4));
        scanStateChip = UiKit.makeStatusChip(activity, DemoI18n.t("HID 捕获中", "HID Active"), UiKit.CHIP_GREEN_BG, UiKit.CHIP_GREEN_FG);
        scanCountChip = UiKit.makeStatusChip(activity, DemoI18n.t("扫码: 0", "Scans: 0"), UiKit.CHIP_BLUE_BG, UiKit.CHIP_BLUE_FG);
        scanSpeedChip = UiKit.makeStatusChip(activity, DemoI18n.t("速度: --", "Speed: --"), UiKit.CHIP_NEUTRAL_BG, UiKit.CHIP_NEUTRAL_FG);
        UiKit.addChipsToRow(activity, scanChipRow, scanStateChip, scanCountChip, scanSpeedChip);
        scanPinned.root.addView(scanChipRow, 1);
        scanPageView.addView(scanPinned.root);

        LinearLayout scanBody = addScrollBody(scanPageView);

        LinearLayout scanActCard = UiKit.makeCard(activity);
        scanActCard.addView(UiKit.makeSectionHeader(activity,
                DemoI18n.t("1. 扫码捕获控制", "1. Scanner Capture Controls"),
                DemoI18n.t("统计传输/解码耗时(ms)、字符速率(chars/s)、间隔与吞吐；联动开门默认关闭。",
                        "Measures transfer/decode latency (ms), char rate, interval & throughput; relay unlock defaults to OFF.")));
        LinearLayout scanActRow = UiKit.makeRow(activity);
        btnHidCapture = UiKit.makeButton(activity, DemoI18n.t("暂停 HID 全局捕获", "Pause HID Capture"), UiKit.ACCENT_AMBER, 1.15f);
        btnUartScan = UiKit.makeButton(activity, DemoI18n.t("开启串口扫码", "Start UART Scan"), UiKit.BTN_NEUTRAL, 1f);
        Button btnResetStats = UiKit.makeButton(activity, DemoI18n.t("重置测速", "Reset Stats"), UiKit.BTN_NEUTRAL, 0.85f);
        scanActRow.addView(btnHidCapture);
        scanActRow.addView(btnUartScan);
        scanActRow.addView(btnResetStats);
        scanActCard.addView(scanActRow);
        scanBody.addView(scanActCard);

        LinearLayout scanCfgCard = UiKit.makeCard(activity);
        scanCfgCard.addView(UiKit.makeSectionHeader(activity,
                DemoI18n.t("2. 扫码参数与联动设置", "2. Scanner Parameters & Relay Link"),
                DemoI18n.t("配置串口节点、HID 帧间隔超时、结束符及 AIM 码制前缀解析。",
                        "Configure UART port, HID inter-key timeout, terminator, and AIM symbology prefix parsing.")));

        scanCfgCard.addView(UiKit.makeGroupLabel(activity, DemoI18n.t("串口节点 / 帧间隔超时 / 结束符", "UART Node / Gap Timeout / Terminator")));
        LinearLayout scanCfgRow = UiKit.makeRow(activity);
        uartScanSpinner = UiKit.makeStyledSpinner(activity, UART_SCAN_NODES);
        UiKit.setWeightedView(uartScanSpinner, 1f, 0);
        scanTimeoutSpinner = UiKit.makeStyledSpinner(activity, new String[]{
                DemoI18n.t("超时 80ms", "Gap 80ms"), DemoI18n.t("超时 150ms", "Gap 150ms"),
                DemoI18n.t("超时 300ms", "Gap 300ms"), DemoI18n.t("超时 500ms", "Gap 500ms")
        });
        scanTimeoutSpinner.setSelection(1);
        UiKit.setWeightedView(scanTimeoutSpinner, 1f, 6);
        terminatorSpinner = UiKit.makeStyledSpinner(activity, new String[]{
                DemoI18n.t("结束符: Enter/Tab", "End: Enter/Tab"),
                DemoI18n.t("结束符: 仅 Enter", "End: Enter Only"),
                DemoI18n.t("结束符: 超时自动提交", "End: Timeout Auto")
        });
        UiKit.setWeightedView(terminatorSpinner, 1.15f, 6);
        scanCfgRow.addView(uartScanSpinner);
        scanCfgRow.addView(scanTimeoutSpinner);
        scanCfgRow.addView(terminatorSpinner);
        scanCfgCard.addView(scanCfgRow);

        scanCfgCard.addView(UiKit.makeGroupLabel(activity, DemoI18n.t("解析与门禁联动开关", "Parser & Relay Unlock Options")));
        LinearLayout scanOptRow = UiKit.makeRow(activity);
        cbParseAim = UiKit.makeCheckBox(activity, DemoI18n.t("解析 AIM 前缀", "Parse AIM ID"), true);
        cbScanDedup = UiKit.makeCheckBox(activity, DemoI18n.t("去重 1.5s", "Dedup 1.5s"), false);
        cbScanDoorLink = UiKit.makeCheckBox(activity, DemoI18n.t("扫码联动开门(1.5s)", "Unlock Relay(1.5s)"), false);
        scanOptRow.addView(cbParseAim);
        scanOptRow.addView(cbScanDedup);
        scanOptRow.addView(cbScanDoorLink);
        scanCfgCard.addView(scanOptRow);

        scanCfgCard.addView(UiKit.makeGroupLabel(activity, DemoI18n.t("手动 / 粘贴解析测试", "Manual / Paste Symbology Test")));
        LinearLayout manualRow = UiKit.makeRow(activity);
        manualScanEdit = UiKit.makeEditText(activity,
                DemoI18n.t("输入/粘贴条码（如 ]Q1https://www.suntekai.com）", "Type/paste code (e.g. ]Q1https://www.suntekai.com)"), null);
        UiKit.setWeightedView(manualScanEdit, 1.5f, 0);
        Button btnAnalyzeManual = UiKit.makeButton(activity, DemoI18n.t("解析测试", "Analyze"), UiKit.ACCENT_TEAL, 0.7f);
        manualRow.addView(manualScanEdit);
        manualRow.addView(btnAnalyzeManual);
        scanCfgCard.addView(manualRow);
        scanBody.addView(scanCfgCard);

        LinearLayout scanHistCard = UiKit.makeCard(activity);
        scanHistCard.addView(UiKit.makeSectionHeader(activity,
                DemoI18n.t("3. 扫码近期识别记录（最近 20 条）", "3. Recent Scan Events (Last 20)"), null));
        scanHistoryView = makeMonoHistoryView();
        scanHistCard.addView(scanHistoryView);
        scanBody.addView(scanHistCard);

        pageHost.addView(nfcPageView, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        pageHost.addView(scanPageView, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        rootView.addView(pageHost);

        wireNfcEvents(btnNfcOnce, btnNfcInfo, btnBeep, btnRfReset, btnSetMode);
        wireScanEvents(btnResetStats, btnAnalyzeManual);

        // Probe native driver asynchronously on worker thread (never dlopen on UI thread)
        nfcEngine.probeDriverAsync((available, err) -> mainHandler.post(() -> {
            if (destroyed) return;
            UiKit.updateStatusChip(nfcStateChip,
                    available ? DemoI18n.t("NFC 待机", "NFC Idle") : DemoI18n.t("NFC 驱动缺失", "No NFC Driver"),
                    available ? UiKit.CHIP_NEUTRAL_BG : UiKit.CHIP_RED_BG,
                    available ? UiKit.CHIP_NEUTRAL_FG : UiKit.CHIP_RED_FG);
        }));

        selectSubTab(SUB_NFC);
    }

    private void wireNfcEvents(Button btnOnce, Button btnInfo, Button btnBeep, Button btnRfReset, Button btnSetMode) {
        nfcEngine.setListener(new NfcReaderEngine.Listener() {
            @Override public void onReaderStatus(boolean connected, String statusMessage) {
                if (destroyed) return;
                mainHandler.post(() -> {
                    UiKit.updateStatusChip(nfcStateChip,
                            connected ? DemoI18n.t("NFC 在线", "NFC Online")
                                    : (nfcEngine.isPolling() ? DemoI18n.t("NFC 重试中", "NFC Waiting") : DemoI18n.t("NFC 待机", "NFC Idle")),
                            connected ? UiKit.CHIP_GREEN_BG : (nfcEngine.isPolling() ? UiKit.CHIP_AMBER_BG : UiKit.CHIP_NEUTRAL_BG),
                            connected ? UiKit.CHIP_GREEN_FG : (nfcEngine.isPolling() ? UiKit.CHIP_AMBER_FG : UiKit.CHIP_NEUTRAL_FG));
                    appendToHistory(nfcHistoryLines, nfcHistoryView, statusMessage);
                });
            }
            @Override public void onCardDetected(NfcReaderEngine.CardReadResult res) { if (!destroyed) mainHandler.post(() -> handleNfcDetected(res)); }
            @Override public void onCardRemoved(String uid) { if (!destroyed) mainHandler.post(() -> appendToHistory(nfcHistoryLines, nfcHistoryView, DemoI18n.t("卡片移开: ", "Card removed: ") + uid)); }
            @Override public void onLog(String msg) { if (!destroyed) mainHandler.post(() -> appendToHistory(nfcHistoryLines, nfcHistoryView, msg)); }
        });

        AdapterView.OnItemSelectedListener pushCfg = new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> p, View v, int pos, long id) { nfcEngine.updateConfig(buildNfcConfig()); }
            @Override public void onNothingSelected(AdapterView<?> p) {}
        };
        transportSpinner.setOnItemSelectedListener(pushCfg);
        baudSpinner.setOnItemSelectedListener(pushCfg);
        pollIntervalSpinner.setOnItemSelectedListener(pushCfg);
        dedupSpinner.setOnItemSelectedListener(pushCfg);
        keyModeSpinner.setOnItemSelectedListener(pushCfg);
        maxSectorsSpinner.setOnItemSelectedListener(pushCfg);
        View.OnClickListener cbPush = v -> nfcEngine.updateConfig(buildNfcConfig());
        cbTypeA.setOnClickListener(cbPush);
        cbTypeB.setOnClickListener(cbPush);
        cbIso15693.setOnClickListener(cbPush);
        cbTypeF.setOnClickListener(cbPush);
        cbReadContent.setOnClickListener(cbPush);
        cbBeep.setOnClickListener(cbPush);

        btnNfcPoll.setOnClickListener(v -> {
            if (nfcEngine.isPolling()) { nfcEngine.stopPolling(); updateNfcPollButton(false); }
            else { nfcEngine.startPolling(buildNfcConfig()); updateNfcPollButton(nfcEngine.isPolling()); }
        });
        btnOnce.setOnClickListener(v -> nfcEngine.readOnce(buildNfcConfig()));
        btnInfo.setOnClickListener(v -> queryReaderInfo());
        btnBeep.setOnClickListener(v -> nfcEngine.beep(buildNfcConfig(), 80, (ok, msg) -> setNfcOutput((ok ? "✅ " : "❌ ") + msg)));
        btnRfReset.setOnClickListener(v -> nfcEngine.rfReset(buildNfcConfig(), 15, (ok, msg) -> setNfcOutput((ok ? "✅ " : "❌ ") + msg)));
        btnSetMode.setOnClickListener(v -> {
            byte mode = READER_MODES[Math.max(0, readerModeSpinner.getSelectedItemPosition())];
            nfcEngine.setReaderMode(buildNfcConfig(), mode, (ok, msg) -> setNfcOutput((ok ? "✅ " : "❌ ") + msg));
        });
    }

    private void wireScanEvents(Button btnResetStats, Button btnAnalyzeManual) {
        btnHidCapture.setOnClickListener(v -> {
            hidCaptureEnabled = !hidCaptureEnabled;
            if (!hidCaptureEnabled) clearHidBuffer();
            updateHidCaptureUi();
        });
        btnUartScan.setOnClickListener(v -> { if (uartScanning) stopUartScan(); else startUartScan(); });
        btnResetStats.setOnClickListener(v -> {
            scannerAnalyzer.resetStats();
            scanDetectCount = 0;
            updateScanChips(DemoI18n.t("速度: 已重置", "Speed: reset"));
            setScanOutput(DemoI18n.t("✅ 扫码测速统计已重置", "✅ Scanner speed stats reset"));
        });
        btnAnalyzeManual.setOnClickListener(v -> {
            String text = manualScanEdit.getText().toString();
            if (text.isEmpty()) setScanOutput(DemoI18n.t("请先输入或粘贴条码/二维码内容", "Enter or paste a barcode/QR payload first"));
            else processScanPayload(text, 0L, "MANUAL", "Manual Input Box");
        });
    }

    View getView() { return rootView; }

    void selectSubTab(int subTab) {
        activeSubTab = (subTab == SUB_SCAN) ? SUB_SCAN : SUB_NFC;
        nfcPageView.setVisibility(activeSubTab == SUB_NFC ? View.VISIBLE : View.GONE);
        scanPageView.setVisibility(activeSubTab == SUB_SCAN ? View.VISIBLE : View.GONE);
        UiKit.setTabButtonActive(btnSubNfc, activeSubTab == SUB_NFC);
        UiKit.setTabButtonActive(btnSubScan, activeSubTab == SUB_SCAN);

        if (activeSubTab == SUB_NFC) {
            clearHidBuffer();
            if (uartScanning) stopUartScan();
        } else {
            if (nfcEngine.isPolling()) { nfcEngine.stopPolling(); updateNfcPollButton(false); }
            updateHidCaptureUi();
        }
    }

    void onTabSelected(boolean selected) {
        tabSelected = selected;
        if (!selected) onPause(); else updateHidCaptureUi();
    }

    void onPause() {
        clearHidBuffer();
        if (nfcEngine.isPolling()) { nfcEngine.stopPolling(); updateNfcPollButton(false); }
        if (uartScanning) stopUartScan();
    }

    void onDestroy() {
        destroyed = true;
        clearHidBuffer();
        stopUartScan();
        nfcEngine.destroy();
        mainHandler.removeCallbacksAndMessages(null);
    }

    @SuppressWarnings("deprecation")
    boolean handleKeyEvent(KeyEvent event) {
        if (!tabSelected || activeSubTab != SUB_SCAN || !hidCaptureEnabled || destroyed || event == null) return false;
        if (activity.getCurrentFocus() instanceof EditText) return false;
        int code = event.getKeyCode();
        if (code == KeyEvent.KEYCODE_BACK || code == KeyEvent.KEYCODE_HOME || code == KeyEvent.KEYCODE_MENU
                || code == KeyEvent.KEYCODE_APP_SWITCH || code == KeyEvent.KEYCODE_POWER
                || code == KeyEvent.KEYCODE_VOLUME_UP || code == KeyEvent.KEYCODE_VOLUME_DOWN || code == KeyEvent.KEYCODE_VOLUME_MUTE) {
            return false;
        }
        if (event.getAction() == KeyEvent.ACTION_MULTIPLE) {
            String chars = event.getCharacters();
            if (chars != null && !chars.isEmpty()) {
                appendHidChars(chars, event.getDevice());
                return true;
            }
            return false;
        }
        if (event.getAction() == KeyEvent.ACTION_DOWN) {
            boolean isEnter = (code == KeyEvent.KEYCODE_ENTER || code == KeyEvent.KEYCODE_NUMPAD_ENTER);
            boolean isTab = (code == KeyEvent.KEYCODE_TAB);
            if (isEnter || (terminatorSpinner.getSelectedItemPosition() == 0 && isTab)) {
                if (hidBuffer.length() > 0) {
                    hidLastCharNanos = SystemClock.elapsedRealtimeNanos();
                    flushHidBuffer(isTab ? "TAB" : (code == KeyEvent.KEYCODE_NUMPAD_ENTER ? "NUMPAD_ENTER" : "ENTER"));
                    return true;
                }
                return false;
            }
            if (KeyEvent.isModifierKey(code)) return hidBuffer.length() > 0;
            int unicode = event.getUnicodeChar();
            if (unicode > 0 && unicode != 0xFFFD) {
                appendHidChars(String.valueOf((char) unicode), event.getDevice());
                return true;
            }
            return false;
        }
        return event.getAction() == KeyEvent.ACTION_UP && hidBuffer.length() > 0
                && (code == KeyEvent.KEYCODE_ENTER || code == KeyEvent.KEYCODE_NUMPAD_ENTER || code == KeyEvent.KEYCODE_TAB);
    }

    private void appendHidChars(String s, InputDevice dev) {
        long nowNs = SystemClock.elapsedRealtimeNanos();
        if (hidBuffer.length() == 0) {
            hidFirstCharNanos = nowNs;
            hidSourceDesc = dev == null ? "HID Wedge" : String.format(Locale.US, "%s [%04X:%04X]", dev.getName(), dev.getVendorId(), dev.getProductId());
        }
        hidLastCharNanos = nowNs;
        hidBuffer.append(s);
        mainHandler.removeCallbacks(hidTimeoutTask);
        int idx = Math.max(0, Math.min(SCAN_TIMEOUT_MS.length - 1, scanTimeoutSpinner.getSelectedItemPosition()));
        mainHandler.postDelayed(hidTimeoutTask, SCAN_TIMEOUT_MS[idx]);
    }

    private void flushHidBuffer(String terminator) {
        mainHandler.removeCallbacks(hidTimeoutTask);
        if (hidBuffer.length() == 0) return;
        String text = hidBuffer.toString();
        long durNs = Math.max(100_000L, hidLastCharNanos - hidFirstCharNanos);
        String src = hidSourceDesc;
        clearHidBuffer();
        processScanPayload(text, durNs, terminator, src);
    }

    private void clearHidBuffer() {
        mainHandler.removeCallbacks(hidTimeoutTask);
        hidBuffer.setLength(0);
        hidFirstCharNanos = 0L;
        hidLastCharNanos = 0L;
    }

    private void startUartScan() {
        if (uartScanning || destroyed) return;
        final String node = UART_SCAN_NODES[Math.max(0, uartScanSpinner.getSelectedItemPosition())];
        uartScanning = true;
        btnUartScan.setText(DemoI18n.t("停止串口扫码", "Stop UART Scan"));
        UiKit.setButtonBg(btnUartScan, UiKit.ACCENT_AMBER);
        setScanOutput(DemoI18n.t("已开启串口扫码监听: ", "UART scanner listening on: ") + node);
        uartScanThread = new Thread(() -> runUartScanLoop(node), "UartScanWorker");
        uartScanThread.setDaemon(true);
        uartScanThread.start();
    }

    private void runUartScanLoop(String node) {
        FileDescriptor fd = null;
        try {
            fd = Os.open(node, OsConstants.O_RDWR | OsConstants.O_NONBLOCK, 0);
            ByteArrayOutputStream frame = new ByteArrayOutputStream();
            byte[] buf = new byte[256];
            long firstNs = 0L, lastNs = 0L;
            while (uartScanning && !destroyed) {
                int n = 0;
                try { n = Os.read(fd, buf, 0, buf.length); }
                catch (ErrnoException e) { if (e.errno != OsConstants.EAGAIN) throw e; }
                long nowNs = SystemClock.elapsedRealtimeNanos();
                if (n > 0) {
                    if (frame.size() == 0) firstNs = nowNs;
                    lastNs = nowNs;
                    for (int i = 0; i < n; i++) {
                        byte b = buf[i];
                        if (b == '\r' || b == '\n') {
                            if (frame.size() > 0) {
                                final String raw = new String(frame.toByteArray(), StandardCharsets.UTF_8);
                                final long dur = Math.max(100_000L, lastNs - firstNs);
                                frame.reset();
                                mainHandler.post(() -> processScanPayload(raw, dur, "CRLF", "UART " + node));
                            }
                        } else frame.write(b);
                    }
                } else if (frame.size() > 0 && (nowNs - lastNs) > 120_000_000L) {
                    final String raw = new String(frame.toByteArray(), StandardCharsets.UTF_8);
                    final long dur = Math.max(100_000L, lastNs - firstNs);
                    frame.reset();
                    mainHandler.post(() -> processScanPayload(raw, dur, "UART_IDLE", "UART " + node));
                }
                Thread.sleep(20);
            }
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        } catch (Throwable th) {
            mainHandler.post(() -> {
                setScanOutput(DemoI18n.t("❌ 串口扫码失败 (", "❌ UART scan error (") + node + "): " + th.getMessage());
                stopUartScan();
            });
        } finally {
            if (fd != null) try { Os.close(fd); } catch (ErrnoException ignored) {}
        }
    }

    private void stopUartScan() {
        uartScanning = false;
        Thread t = uartScanThread;
        uartScanThread = null;
        if (t != null) t.interrupt();
        if (!destroyed) {
            mainHandler.post(() -> {
                btnUartScan.setText(DemoI18n.t("开启串口扫码", "Start UART Scan"));
                UiKit.setButtonBg(btnUartScan, UiKit.BTN_NEUTRAL);
            });
        }
    }

    private void updateNfcPollButton(boolean active) {
        btnNfcPoll.setText(active ? DemoI18n.t("停止 NFC 轮询", "Stop NFC Poll") : DemoI18n.t("开启 NFC 轮询", "Start NFC Poll"));
        UiKit.setButtonBg(btnNfcPoll, active ? UiKit.ACCENT_AMBER : UiKit.ACCENT_BLUE);
    }

    private void queryReaderInfo() {
        nfcEngine.queryReaderInfo(buildNfcConfig(), info -> mainHandler.post(() -> {
            if (!info.connected) { setNfcOutput(DemoI18n.t("❌ 读卡器未连接: ", "❌ Reader not connected: ") + info.error); return; }
            setNfcOutput(String.format(Locale.US, "=== %s ===\n%s: %s\n%s: %s\n%s: %s",
                    DemoI18n.t("NFC 读卡器设备信息", "NFC Reader Info"),
                    DemoI18n.t("固件版本", "Firmware"), info.version,
                    DemoI18n.t("设备序列号", "Device SN"), info.serialNo,
                    DemoI18n.t("当前工作模式", "Reader Mode"), info.readerModeLabel));
            appendToHistory(nfcHistoryLines, nfcHistoryView, "Info: " + info.version + " | Mode=" + info.readerModeLabel);
        }));
    }

    private NfcReaderEngine.NfcConfig buildNfcConfig() {
        NfcReaderEngine.NfcConfig cfg = new NfcReaderEngine.NfcConfig();
        int trIdx = Math.max(0, Math.min(TRANSPORT_TTY.length - 1, transportSpinner.getSelectedItemPosition()));
        cfg.transportPort = TRANSPORT_TTY[trIdx] == null ? NfcReaderEngine.TRANSPORT_USB : NfcReaderEngine.TRANSPORT_UART;
        if (TRANSPORT_TTY[trIdx] != null) cfg.uartDevice = TRANSPORT_TTY[trIdx];
        cfg.uartBaud = BAUD_VALUES[Math.max(0, Math.min(BAUD_VALUES.length - 1, baudSpinner.getSelectedItemPosition()))];
        cfg.enableTypeA = cbTypeA.isChecked();
        cfg.enableTypeB = cbTypeB.isChecked();
        cfg.enableIso15693 = cbIso15693.isChecked();
        cfg.enableTypeF = cbTypeF.isChecked();
        cfg.pollIntervalMs = POLL_MS[Math.max(0, Math.min(POLL_MS.length - 1, pollIntervalSpinner.getSelectedItemPosition()))];
        cfg.dedupCooldownMs = DEDUP_MS[Math.max(0, Math.min(DEDUP_MS.length - 1, dedupSpinner.getSelectedItemPosition()))];
        cfg.keyMode = keyModeSpinner.getSelectedItemPosition() == 1 ? NfcReaderEngine.KEY_MODE_B : NfcReaderEngine.KEY_MODE_A;
        cfg.mifareKeyHex = keyHexEdit.getText().toString().trim();
        cfg.maxSectors = MAX_SECTORS[Math.max(0, Math.min(MAX_SECTORS.length - 1, maxSectorsSpinner.getSelectedItemPosition()))];
        cfg.readContent = cbReadContent.isChecked();
        cfg.beepOnRead = cbBeep.isChecked();
        return cfg;
    }

    private void handleNfcDetected(NfcReaderEngine.CardReadResult res) {
        nfcDetectCount++;
        UiKit.updateStatusChip(nfcCountChip, DemoI18n.t("读卡: ", "Cards: ") + nfcDetectCount, UiKit.CHIP_BLUE_BG, UiKit.CHIP_BLUE_FG);
        UiKit.updateStatusChip(nfcSpeedChip, String.format(Locale.US, DemoI18n.t("耗时: %d ms", "Time: %d ms"), res.elapsedMs),
                UiKit.CHIP_GREEN_BG, UiKit.CHIP_GREEN_FG);
        setNfcOutput(String.format(Locale.US,
                "%s (%d ms)\n%s%s | %s\nUID (%dB): %s  [%s]\nRev-UID: %s | Dec4(BE): %s | Dec4(LE): %s\n%s%s\n%s%s\n%s%s",
                DemoI18n.t("【NFC 读卡成功】", "[NFC Card Detected]"), res.elapsedMs,
                DemoI18n.t("协议 / 卡型: ", "Protocol / Type: "), res.protocol, res.cardType,
                res.uidBytes, res.uidHex, res.uidColonHex,
                res.uidReverseHex, res.dec4Be, res.dec4Le,
                DemoI18n.t("射频参数: ", "RF Params: "), res.rfParams,
                DemoI18n.t("卡内数据:\n", "Card Content:\n"), res.content,
                DemoI18n.t("底层诊断: ", "Trace: "), res.trace));
        appendToHistory(nfcHistoryLines, nfcHistoryView, String.format(Locale.US, "[%dms] %s | UID=%s | %s",
                res.elapsedMs, res.cardType, res.uidHex, firstLine(res.content)));
        if (cbNfcDoorLink.isChecked()) triggerRelayUnlock(true, "NFC:" + res.uidHex);
    }

    private void updateHidCaptureUi() {
        btnHidCapture.setText(hidCaptureEnabled ? DemoI18n.t("暂停 HID 全局捕获", "Pause HID Capture") : DemoI18n.t("开启 HID 全局捕获", "Enable HID Capture"));
        UiKit.setButtonBg(btnHidCapture, hidCaptureEnabled ? UiKit.ACCENT_AMBER : UiKit.ACCENT_BLUE);
        UiKit.updateStatusChip(scanStateChip,
                hidCaptureEnabled ? DemoI18n.t("HID 捕获中", "HID Active") : DemoI18n.t("HID 已暂停", "HID Paused"),
                hidCaptureEnabled ? UiKit.CHIP_GREEN_BG : UiKit.CHIP_NEUTRAL_BG,
                hidCaptureEnabled ? UiKit.CHIP_GREEN_FG : UiKit.CHIP_NEUTRAL_FG);
    }

    private void processScanPayload(String rawText, long durationNanos, String terminator, String sourceDevice) {
        String trimmed = rawText != null ? rawText.trim() : "";
        if (trimmed.isEmpty()) return;
        long nowMs = SystemClock.elapsedRealtime();
        if (cbScanDedup.isChecked() && trimmed.equals(lastScanText) && (nowMs - lastScanAtMs) < 1500L) {
            appendToHistory(scanHistoryLines, scanHistoryView, DemoI18n.t("1.5s 重复扫码忽略: ", "1.5s duplicate ignored: ") + trimmed);
            return;
        }
        lastScanText = trimmed;
        lastScanAtMs = nowMs;

        BarcodeScannerAnalyzer.ScanAnalysis a = scannerAnalyzer.analyze(trimmed, cbParseAim.isChecked(), durationNanos, nowMs, terminator, sourceDevice);
        scanDetectCount = a.totalScans;
        updateScanChips(a.transferMs > 0 ? String.format(Locale.US, "%.1f ms (%.0f c/s)", a.transferMs, a.charsPerSec) : DemoI18n.t("手动解析", "Manual"));

        String speedLine = a.transferMs > 0
                ? String.format(Locale.US, "%.2f ms | %.1f chars/s | 间隔 %d ms", a.transferMs, a.charsPerSec, a.intervalFromPrevMs)
                : DemoI18n.t("手工输入 (无硬件传输计时)", "Manual input (no HW timing)");
        setScanOutput(String.format(Locale.US,
                "%s%d】\n%s%s  [%s]\n%s%s\n"
                        + DemoI18n.t("累计统计: 平均 %.2f ms (最小 %.2f / 最大 %.2f ms) | 吞吐 %.1f 次/分\n", "Stats: avg %.2f ms (min %.2f / max %.2f ms) | %.1f scans/min\n")
                        + DemoI18n.t("内容类型: %s | 编码: %s | 长度: %d 字符 (%d 字节)\n", "Payload Kind: %s | Charset: %s | Length: %d chars (%d bytes)\n")
                        + DemoI18n.t("输入源: %s | 结束符: %s%s\n", "Source: %s | Terminator: %s%s\n")
                        + "%s%s",
                DemoI18n.t("【扫码解析成功 #", "[Scan Decoded #"), a.totalScans,
                DemoI18n.t("码型规格: ", "Symbology: "), a.symbology, a.specDetail,
                DemoI18n.t("解码/传输速度: ", "Decode/Xfer Speed: "), speedLine,
                a.avgMs, a.minMs, a.maxMs, a.scansPerMin,
                a.payloadKind, a.charset, a.charLength, a.utf8ByteLength,
                a.sourceDevice, a.terminator, a.aimId.isEmpty() ? "" : (" | AIM=" + a.aimId),
                DemoI18n.t("扫码内容: ", "Payload: "), a.payload));
        appendToHistory(scanHistoryLines, scanHistoryView, String.format(Locale.US, "[#%d %.1fms] %s | %s",
                a.totalScans, a.transferMs, a.symbology, firstLine(a.payload)));
        if (cbScanDoorLink.isChecked()) triggerRelayUnlock(false, "SCAN:" + a.payload);
    }

    private void triggerRelayUnlock(final boolean toNfcLog, final String tag) {
        final Deque<String> q = toNfcLog ? nfcHistoryLines : scanHistoryLines;
        final TextView v = toNfcLog ? nfcHistoryView : scanHistoryView;
        if (!SuntekFaceDevice.isAvailable()) {
            appendToHistory(q, v, "[RELAY] ❌ " + DemoI18n.t("suntek 服务不可用", "suntek service unavailable"));
            return;
        }
        SuntekFaceDevice.getInstance().pulseRelayAsync(1500L, new Callbacks.RelayPulseCallback() {
            @Override public void onSuccess() {
                mainHandler.post(() -> appendToHistory(q, v, "[RELAY] ✅ " + DemoI18n.t("1500ms 开门脉冲完成并复位 LOW: ", "1500ms unlock done (LOW restored): ") + firstLine(tag)));
            }
            @Override public void onError(Throwable error) {
                mainHandler.post(() -> appendToHistory(q, v, "[RELAY] ❌ " + DemoI18n.t("联动开门失败: ", "Unlock failed: ") + (error != null ? error.getMessage() : "unknown")));
            }
        });
    }

    private LinearLayout addScrollBody(LinearLayout page) {
        ScrollView sv = new ScrollView(activity);
        sv.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1.0f));
        LinearLayout body = new LinearLayout(activity);
        body.setOrientation(LinearLayout.VERTICAL);
        sv.addView(body);
        page.addView(sv);
        return body;
    }

    private TextView makeMonoHistoryView() {
        TextView tv = new TextView(activity);
        tv.setTypeface(Typeface.MONOSPACE);
        tv.setTextColor(UiKit.TEXT_MONO);
        tv.setTextSize(11f);
        tv.setTextIsSelectable(true);
        tv.setText(DemoI18n.t("(暂无识别记录)", "(No events yet)"));
        return tv;
    }

    private void updateScanChips(String speedText) {
        UiKit.updateStatusChip(scanCountChip, DemoI18n.t("扫码: ", "Scans: ") + scanDetectCount, UiKit.CHIP_BLUE_BG, UiKit.CHIP_BLUE_FG);
        UiKit.updateStatusChip(scanSpeedChip, speedText, UiKit.CHIP_GREEN_BG, UiKit.CHIP_GREEN_FG);
    }

    private void setNfcOutput(String text) { if (!destroyed) mainHandler.post(() -> { if (!destroyed) nfcOutView.setText(text); }); }
    private void setScanOutput(String text) { if (!destroyed) mainHandler.post(() -> { if (!destroyed) scanOutView.setText(text); }); }

    private static void appendToHistory(Deque<String> queue, TextView view, String line) {
        queue.addFirst("[" + DateFormat.getTimeInstance().format(new Date()) + "] " + line);
        while (queue.size() > 20) queue.removeLast();
        StringBuilder sb = new StringBuilder();
        for (String item : queue) sb.append(item).append('\n');
        view.setText(sb.toString().trim());
    }

    private static String firstLine(String s) {
        if (s == null) return "";
        String clean = s.replace('\n', ' ').replace('\r', ' ').trim();
        return clean.length() <= 72 ? clean : clean.substring(0, 72) + "...";
    }
}
