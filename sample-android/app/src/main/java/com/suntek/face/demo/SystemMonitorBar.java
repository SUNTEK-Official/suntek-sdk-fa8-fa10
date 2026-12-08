package com.suntek.face.demo;

import android.app.Activity;
import android.app.ActivityManager;
import android.content.Context;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.File;
import java.io.FileInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Floating bottom real-time hardware telemetry bar displaying CPU %, NPU % + MHz,
 * RAM usage, and SoC/CPU/NPU/GPU temperatures across all Demo tabs.
 */
final class SystemMonitorBar {
    private static final long POLL_INTERVAL_MS = 2500L;
    private static final File PROC_STAT_FILE = new File("/proc/stat");
    private static final File RKNPU_LOAD_FILE = new File("/sys/kernel/debug/rknpu/load");
    private static final Pattern RKNPU_CORE_PAT = Pattern.compile("Core\\d+:\\s*(\\d+)%");
    private static final Pattern DEVFREQ_LOAD_PAT = Pattern.compile("(\\d+)@");

    private final Activity activity;
    private final ActivityManager activityManager;
    private final ActivityManager.MemoryInfo memoryInfo = new ActivityManager.MemoryInfo();
    private final byte[] ioBuf = new byte[512];
    private final LinearLayout cardView;
    private final TextView line1View;
    private final TextView line2View;
    private final Button btnToggle;
    private final Runnable onCollapseChanged;

    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "SysMonWorker");
        t.setDaemon(true);
        return t;
    });
    private ScheduledFuture<?> pollTask;
    private volatile boolean destroyed = false;
    private volatile boolean collapsed = false;

    private boolean thermalScanned = false;
    private File socTempFile;
    private final List<File> cpuTempFiles = new ArrayList<>();
    private File npuTempFile;
    private File gpuTempFile;

    private boolean devfreqScanned = false;
    private File npuCurFreqFile;
    private File npuDevfreqLoadFile;

    private long prevCpuTotal = -1L;
    private long prevCpuIdle = -1L;

    private volatile int lastCpuPct = -1;
    private volatile int lastNpuPct = -1;
    private volatile long lastNpuMhz = -1L;
    private volatile int lastMemPct = -1;
    private volatile double lastMemUsedGb = -1.0;
    private volatile double lastMemTotalGb = -1.0;
    private volatile double lastSocC = Double.NaN;
    private volatile double lastCpuC = Double.NaN;
    private volatile double lastNpuC = Double.NaN;
    private volatile double lastGpuC = Double.NaN;

    SystemMonitorBar(Activity activity, Runnable onCollapseChanged) {
        this.activity = activity;
        this.activityManager = (ActivityManager) activity.getSystemService(Context.ACTIVITY_SERVICE);
        this.onCollapseChanged = onCollapseChanged;

        cardView = new LinearLayout(activity);
        cardView.setOrientation(LinearLayout.HORIZONTAL);
        cardView.setGravity(Gravity.CENTER_VERTICAL);
        cardView.setBackground(UiKit.makeRoundRect(activity, UiKit.BG_CARD, 12, UiKit.BORDER_INPUT, 1));
        cardView.setElevation(UiKit.dp(activity, 6));
        int hPad = UiKit.dp(activity, 12);
        int vPad = UiKit.dp(activity, 8);
        cardView.setPadding(hPad, vPad, UiKit.dp(activity, 8), vPad);

        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM);
        int m = UiKit.dp(activity, 10);
        lp.leftMargin = m;
        lp.rightMargin = m;
        lp.bottomMargin = m;
        cardView.setLayoutParams(lp);

        LinearLayout textCol = new LinearLayout(activity);
        textCol.setOrientation(LinearLayout.VERTICAL);
        textCol.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        line1View = new TextView(activity);
        line1View.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        line1View.setTextColor(UiKit.TEXT_PRIMARY);
        line1View.setTextSize(11.5f);
        line1View.setSingleLine(true);
        textCol.addView(line1View);

        line2View = new TextView(activity);
        line2View.setTypeface(Typeface.MONOSPACE);
        line2View.setTextColor(UiKit.TEXT_SECONDARY);
        line2View.setTextSize(11f);
        line2View.setSingleLine(true);
        LinearLayout.LayoutParams l2Lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        l2Lp.topMargin = UiKit.dp(activity, 2);
        line2View.setLayoutParams(l2Lp);
        textCol.addView(line2View);

        cardView.addView(textCol);

        btnToggle = new Button(activity);
        btnToggle.setText("−");
        btnToggle.setAllCaps(false);
        btnToggle.setTextSize(14f);
        btnToggle.setTypeface(Typeface.DEFAULT_BOLD);
        btnToggle.setGravity(Gravity.CENTER);
        UiKit.setButtonBg(btnToggle, UiKit.BTN_NEUTRAL);
        int bSize = UiKit.dp(activity, 34);
        btnToggle.setPadding(0, 0, 0, 0);
        btnToggle.setMinWidth(bSize);
        btnToggle.setMinimumWidth(bSize);
        btnToggle.setMinHeight(bSize);
        btnToggle.setMinimumHeight(bSize);
        LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(bSize, bSize);
        bLp.leftMargin = UiKit.dp(activity, 8);
        btnToggle.setLayoutParams(bLp);
        btnToggle.setOnClickListener(v -> toggleCollapsed());
        cardView.addView(btnToggle);

        renderSnapshot();
    }

    View getView() {
        return cardView;
    }

    boolean isCollapsed() {
        return collapsed;
    }

    synchronized void onResume() {
        if (destroyed) return;
        if (pollTask == null || pollTask.isCancelled() || pollTask.isDone()) {
            pollTask = scheduler.scheduleAtFixedRate(
                    this::sampleAndRender, 200L, POLL_INTERVAL_MS, TimeUnit.MILLISECONDS);
        }
    }

    synchronized void onPause() {
        if (pollTask != null) {
            pollTask.cancel(false);
            pollTask = null;
        }
    }

    synchronized void onDestroy() {
        destroyed = true;
        if (pollTask != null) {
            pollTask.cancel(false);
            pollTask = null;
        }
        scheduler.shutdownNow();
    }

    private void toggleCollapsed() {
        collapsed = !collapsed;
        btnToggle.setText(collapsed ? "+" : "−");
        renderSnapshot();
        if (onCollapseChanged != null) {
            onCollapseChanged.run();
        }
    }

    private void sampleAndRender() {
        if (destroyed) return;
        try {
            scanNodesOnce();
            lastCpuPct = readCpuPercent();
            lastNpuPct = readNpuPercent();
            readMemoryInfo();
            lastSocC = readTempC(socTempFile);
            if (!collapsed) {
                lastNpuMhz = readNpuMhz();
                lastCpuC = readMaxTempC(cpuTempFiles);
                lastNpuC = readTempC(npuTempFile);
                lastGpuC = readTempC(gpuTempFile);
            }
            if (!destroyed) {
                activity.runOnUiThread(() -> {
                    if (!destroyed) {
                        renderSnapshot();
                    }
                });
            }
        } catch (Throwable ignored) {
        }
    }

    private void renderSnapshot() {
        String cpuStr = lastCpuPct >= 0 ? (lastCpuPct + "%") : "--";
        String npuStr = lastNpuPct >= 0
                ? (lastNpuMhz > 0 ? String.format(Locale.US, "%d%%(%dM)", lastNpuPct, lastNpuMhz) : (lastNpuPct + "%"))
                : "--";
        String memStr = lastMemPct >= 0
                ? String.format(Locale.US, "%d%%(%.1f/%.1fG)", lastMemPct, lastMemUsedGb, lastMemTotalGb)
                : "--";

        if (collapsed) {
            String socBrief = Double.isNaN(lastSocC) ? "--" : String.format(Locale.US, "%.1f°C", lastSocC);
            line1View.setText(String.format(Locale.US,
                    "CPU %s · NPU %s · MEM %s · %s",
                    cpuStr, lastNpuPct >= 0 ? (lastNpuPct + "%") : "--",
                    lastMemPct >= 0 ? (lastMemPct + "%") : "--", socBrief));
            line2View.setVisibility(View.GONE);
        } else {
            line1View.setText(String.format(Locale.US,
                    "CPU %s | NPU %s | MEM %s", cpuStr, npuStr, memStr));
            String tempPrefix = DemoI18n.t("温度", "Temp");
            line2View.setText(String.format(Locale.US,
                    "%s SoC %s · CPU %s · NPU %s · GPU %s",
                    tempPrefix, fmtTemp(lastSocC), fmtTemp(lastCpuC), fmtTemp(lastNpuC), fmtTemp(lastGpuC)));
            line2View.setVisibility(View.VISIBLE);
        }
    }

    private static String fmtTemp(double c) {
        return Double.isNaN(c) ? "--" : String.format(Locale.US, "%.1f°C", c);
    }

    private void scanNodesOnce() {
        if (!thermalScanned) {
            thermalScanned = true;
            File dir = new File("/sys/class/thermal");
            File[] zones = dir.listFiles();
            if (zones != null) {
                for (File z : zones) {
                    if (!z.getName().startsWith("thermal_zone")) continue;
                    String type = readFirstLine(new File(z, "type"));
                    File tempFile = new File(z, "temp");
                    if (type == null || !tempFile.canRead()) continue;
                    String low = type.toLowerCase(Locale.US);
                    if (low.contains("soc")) {
                        socTempFile = tempFile;
                    } else if (low.contains("bigcore") || low.contains("little-core") || low.contains("cpu")) {
                        cpuTempFiles.add(tempFile);
                    } else if (low.contains("npu")) {
                        npuTempFile = tempFile;
                    } else if (low.contains("gpu")) {
                        gpuTempFile = tempFile;
                    }
                }
            }
        }
        if (!devfreqScanned) {
            devfreqScanned = true;
            File dfDir = new File("/sys/class/devfreq");
            File[] entries = dfDir.listFiles();
            if (entries != null) {
                for (File d : entries) {
                    if (d.getName().toLowerCase(Locale.US).contains("npu")) {
                        File cf = new File(d, "cur_freq");
                        if (cf.canRead()) npuCurFreqFile = cf;
                        File lf = new File(d, "load");
                        if (lf.canRead()) npuDevfreqLoadFile = lf;
                        break;
                    }
                }
            }
        }
    }

    private int readCpuPercent() {
        String line = readFirstLine(PROC_STAT_FILE);
        if (line == null || !line.startsWith("cpu ")) {
            return -1;
        }
        String[] parts = line.trim().split("\\s+");
        if (parts.length < 5) {
            return -1;
        }
        try {
            long user = Long.parseLong(parts[1]);
            long nice = Long.parseLong(parts[2]);
            long sys = Long.parseLong(parts[3]);
            long idle = Long.parseLong(parts[4]);
            long iowait = parts.length > 5 ? Long.parseLong(parts[5]) : 0L;
            long irq = parts.length > 6 ? Long.parseLong(parts[6]) : 0L;
            long softirq = parts.length > 7 ? Long.parseLong(parts[7]) : 0L;
            long steal = parts.length > 8 ? Long.parseLong(parts[8]) : 0L;

            long idleAll = idle + iowait;
            long total = user + nice + sys + idleAll + irq + softirq + steal;

            if (prevCpuTotal < 0L) {
                prevCpuTotal = total;
                prevCpuIdle = idleAll;
                return -1;
            }
            long dTotal = total - prevCpuTotal;
            long dIdle = idleAll - prevCpuIdle;
            prevCpuTotal = total;
            prevCpuIdle = idleAll;
            if (dTotal <= 0L) {
                return lastCpuPct;
            }
            int pct = (int) Math.round((dTotal - dIdle) * 100.0 / dTotal);
            return Math.max(0, Math.min(100, pct));
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private int readNpuPercent() {
        String rknpu = readFirstLine(RKNPU_LOAD_FILE);
        if (rknpu != null) {
            Matcher m = RKNPU_CORE_PAT.matcher(rknpu);
            int maxPct = -1;
            while (m.find()) {
                try {
                    int val = Integer.parseInt(m.group(1));
                    if (val > maxPct) maxPct = val;
                } catch (NumberFormatException ignored) {
                }
            }
            if (maxPct >= 0) {
                return Math.max(0, Math.min(100, maxPct));
            }
        }
        if (npuDevfreqLoadFile != null) {
            String dfLoad = readFirstLine(npuDevfreqLoadFile);
            if (dfLoad != null) {
                Matcher m = DEVFREQ_LOAD_PAT.matcher(dfLoad);
                if (m.find()) {
                    try {
                        int val = Integer.parseInt(m.group(1));
                        return Math.max(0, Math.min(100, val));
                    } catch (NumberFormatException ignored) {
                    }
                }
            }
        }
        return -1;
    }

    private long readNpuMhz() {
        if (npuCurFreqFile == null) {
            return -1L;
        }
        String raw = readFirstLine(npuCurFreqFile);
        if (raw == null) {
            return -1L;
        }
        try {
            long hz = Long.parseLong(raw.trim());
            return hz > 0L ? (hz / 1_000_000L) : -1L;
        } catch (NumberFormatException e) {
            return -1L;
        }
    }

    private void readMemoryInfo() {
        if (activityManager == null) {
            return;
        }
        activityManager.getMemoryInfo(memoryInfo);
        if (memoryInfo.totalMem <= 0L) {
            return;
        }
        long used = Math.max(0L, memoryInfo.totalMem - memoryInfo.availMem);
        lastMemPct = (int) Math.max(0, Math.min(100, Math.round(used * 100.0 / memoryInfo.totalMem)));
        lastMemUsedGb = used / (1024.0 * 1024.0 * 1024.0);
        lastMemTotalGb = memoryInfo.totalMem / (1024.0 * 1024.0 * 1024.0);
    }

    private double readTempC(File file) {
        if (file == null) {
            return Double.NaN;
        }
        String raw = readFirstLine(file);
        if (raw == null) {
            return Double.NaN;
        }
        try {
            double v = Double.parseDouble(raw.trim());
            return v > 1000.0 ? (v / 1000.0) : v;
        } catch (NumberFormatException e) {
            return Double.NaN;
        }
    }

    private double readMaxTempC(List<File> files) {
        double max = Double.NaN;
        for (File f : files) {
            double v = readTempC(f);
            if (!Double.isNaN(v) && (Double.isNaN(max) || v > max)) {
                max = v;
            }
        }
        return max;
    }

    private String readFirstLine(File file) {
        if (file == null || !file.canRead()) {
            return null;
        }
        try (FileInputStream fis = new FileInputStream(file)) {
            int n = fis.read(ioBuf);
            if (n <= 0) {
                return null;
            }
            int end = 0;
            while (end < n && ioBuf[end] != '\n' && ioBuf[end] != '\r') {
                end++;
            }
            return new String(ioBuf, 0, end, StandardCharsets.US_ASCII).trim();
        } catch (Throwable ignored) {
            return null;
        }
    }
}
