package com.suntek.face.demo;

import android.app.Activity;
import android.content.Context;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbManager;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import android.view.InputDevice;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;

import com.suntek.face.sdk.Callbacks;
import com.suntek.face.sdk.SuntekFaceDevice;

import java.io.File;
import java.io.FileDescriptor;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Module 6: Serial/RS485 non-blocking UART probe and USB HID/scanner + SDK KeyEvent listener panel.
 */
final class SerialUsbPanel {
    private static final String[] TTY_NODES = {
            "/dev/ttyS0", "/dev/ttyS1", "/dev/ttyS3", "/dev/ttyS6", "/dev/ttyS7"
    };

    private final Activity activity;
    private final LinearLayout rootView;
    private final TextView outView;
    private final Spinner ttySpinner;
    private final EditText ttyTxEdit;
    private final Button btnKeyListen;

    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "SerialUsbWorker");
        t.setDaemon(true);
        return t;
    });
    private final Object listenerStateLock = new Object();
    private volatile boolean destroyed = false;
    private volatile Callbacks.KeyEventListener keyListener;

    SerialUsbPanel(Activity activity) {
        this.activity = activity;

        rootView = new LinearLayout(activity);
        rootView.setOrientation(LinearLayout.VERTICAL);

        final String readyText = DemoI18n.t("等待串口或 USB 检测...", "Ready for UART & USB checks...");
        UiKit.PinnedOutputCard pinnedOut = UiKit.makePinnedOutputCard(
                activity,
                DemoI18n.t("串口 / USB 输出（置顶）", "UART / USB Output (Pinned)"),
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

        // Card 1: UART / RS485
        LinearLayout ttyCard = UiKit.makeCard(activity);
        ttyCard.addView(UiKit.makeSectionHeader(
                activity,
                DemoI18n.t("串口 / RS485 非阻塞连通探测与收发", "UART / RS485 Non-Blocking Probe & I/O"),
                DemoI18n.t(
                        "使用 Os.open(O_RDWR | O_NONBLOCK) 验证 /dev/ttyS* 节点权限并试发数据；正式高波特率通讯请配合 JNI termios 设置波特率与 RAW 模式。",
                        "Probes /dev/ttyS* permissions and TX/RX via Os.open(O_RDWR | O_NONBLOCK); production apps add JNI termios for baud rate & RAW mode.")));

        ttySpinner = UiKit.makeStyledSpinner(activity, TTY_NODES);
        ttyCard.addView(ttySpinner);

        ttyTxEdit = UiKit.makeEditText(activity, DemoI18n.t("输入串口测试载荷", "TX payload"), "AT\\r\\n");
        LinearLayout.LayoutParams txLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        txLp.topMargin = UiKit.dp(activity, 6);
        ttyTxEdit.setLayoutParams(txLp);
        ttyCard.addView(ttyTxEdit);

        LinearLayout ttyRow = UiKit.makeRow(activity);
        Button btnTtyProbe = UiKit.makeButton(activity, DemoI18n.t("探测全串口节点", "Probe All TTYs"), UiKit.ACCENT_TEAL, 1f);
        Button btnTtySend = UiKit.makeButton(activity, DemoI18n.t("发送并非阻塞读回", "Send & NonBlock Read"), UiKit.ACCENT_BLUE, 1.2f);
        ttyRow.addView(btnTtyProbe);
        ttyRow.addView(btnTtySend);
        ttyCard.addView(ttyRow);
        body.addView(ttyCard);

        // Card 2: USB HID & KeyEventListener
        LinearLayout hidCard = UiKit.makeCard(activity);
        hidCard.addView(UiKit.makeSectionHeader(
                activity,
                DemoI18n.t("USB HID 扫码/读卡枚举 & 按键监听", "USB HID / Scanner & Key Listener"),
                DemoI18n.t(
                        "列举 USB 外设、/dev/hidraw* 及输入设备；聚焦输入框可直接接收 USB HID 扫码枪键盘模拟输入，或开启 SDK 按键监听捕获物理按键。",
                        "Enumerates USB devices, /dev/hidraw*, and InputDevices; focus input accepts HID keyboard-wedge scans, or use SDK KeyEventListener.")));

        EditText hidInputEdit = UiKit.makeEditText(
                activity,
                DemoI18n.t("点击聚焦后可直接用 USB 扫码枪/IC 读卡器刷码测试", "Focus here to test USB HID barcode/IC keyboard wedge"),
                null);
        hidCard.addView(hidInputEdit);

        LinearLayout hidRow = UiKit.makeRow(activity);
        Button btnEnumUsb = UiKit.makeButton(activity, DemoI18n.t("枚举 USB / hidraw", "Enumerate USB/HID"), UiKit.ACCENT_TEAL, 1f);
        btnKeyListen = UiKit.makeButton(activity, DemoI18n.t("开启 SDK 按键监听", "Start Key Listener"), UiKit.BTN_NEUTRAL, 1f);
        hidRow.addView(btnEnumUsb);
        hidRow.addView(btnKeyListen);
        hidCard.addView(hidRow);
        body.addView(hidCard);

        btnTtyProbe.setOnClickListener(v -> runBg(this::probeAllTty));
        btnTtySend.setOnClickListener(v -> {
            final String node = ttySpinner.getSelectedItem() != null
                    ? String.valueOf(ttySpinner.getSelectedItem())
                    : TTY_NODES[0];
            final String raw = ttyTxEdit.getText().toString();
            runBg(() -> sendAndReadTty(node, raw));
        });
        btnEnumUsb.setOnClickListener(v -> runBg(this::enumerateUsbAndHid));
        btnKeyListen.setOnClickListener(v -> runBg(this::toggleKeyListener));
    }

    View getView() {
        return rootView;
    }

    void onDestroy() {
        Callbacks.KeyEventListener toUnreg;
        synchronized (listenerStateLock) {
            destroyed = true;
            toUnreg = keyListener;
            keyListener = null;
        }
        if (toUnreg != null) {
            try {
                SuntekFaceDevice.getInstance().unregisterKeyEventListener(toUnreg);
            } catch (Throwable ignored) {
            }
        }
        worker.shutdownNow();
    }

    private void probeAllTty() {
        StringBuilder sb = new StringBuilder(DemoI18n.t("串口节点 O_RDWR|O_NONBLOCK 探测:\n",
                "UART O_RDWR|O_NONBLOCK probe:\n"));
        for (String p : TTY_NODES) {
            File f = new File(p);
            if (!f.exists()) {
                sb.append("  ").append(p).append(": ").append(DemoI18n.t("不存在", "missing")).append('\n');
            } else {
                String err = AutoCheckPanel.probeNonBlockingOpen(p);
                sb.append("  ").append(p).append(": ")
                        .append(err == null ? DemoI18n.t("✅ 可直接读写", "✅ RW accessible") : "❌ " + err)
                        .append('\n');
            }
        }
        setOutput(sb.toString().trim());
    }

    private void sendAndReadTty(String node, String rawInput) {
        String payload = rawInput.replace("\\r", "\r").replace("\\n", "\n");
        byte[] tx = payload.getBytes(StandardCharsets.UTF_8);
        FileDescriptor fd = null;
        try {
            fd = Os.open(node, OsConstants.O_RDWR | OsConstants.O_NONBLOCK, 0);
            int written = 0;
            try {
                written = Os.write(fd, tx, 0, tx.length);
            } catch (ErrnoException we) {
                if (we.errno != OsConstants.EAGAIN) {
                    throw we;
                }
            }
            Thread.sleep(150);
            byte[] rx = new byte[512];
            int totalRead = 0;
            try {
                int n = Os.read(fd, rx, 0, rx.length);
                if (n > 0) {
                    totalRead = n;
                }
            } catch (ErrnoException e) {
                if (e.errno != OsConstants.EAGAIN) {
                    throw e;
                }
            }
            String rxPreview = totalRead > 0
                    ? new String(rx, 0, totalRead, StandardCharsets.UTF_8)
                    : DemoI18n.t("(无对端回包/未短接TX-RX)", "(no peer echo / TX-RX open)");
            setOutput(String.format(Locale.US,
                    DemoI18n.t("✅ %s 写入 %d/%d 字节，非阻塞读取 %d 字节：%s",
                            "✅ %s wrote %d/%d bytes, non-block read %d bytes: %s"),
                    node, written, tx.length, totalRead, rxPreview));
        } catch (Throwable th) {
            setOutput(DemoI18n.t("❌ 串口读写失败 (", "❌ UART I/O failed (") + node + "): " + th.getMessage());
        } finally {
            if (fd != null) {
                try {
                    Os.close(fd);
                } catch (ErrnoException ignored) {
                }
            }
        }
    }

    private void enumerateUsbAndHid() {
        UsbManager um = (UsbManager) activity.getSystemService(Context.USB_SERVICE);
        List<String> usb = new ArrayList<>();
        if (um != null) {
            for (UsbDevice d : um.getDeviceList().values()) {
                String pname = d.getProductName() != null ? d.getProductName().trim() : "";
                usb.add(String.format(Locale.US, "%04x:%04x(%s)", d.getVendorId(), d.getProductId(), pname));
            }
        }
        List<String> hidraw = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            String p = "/dev/hidraw" + i;
            if (new File(p).exists()) {
                String err = AutoCheckPanel.probeNonBlockingOpen(p);
                hidraw.add(p + "(" + (err == null ? "RW" : err) + ")");
            }
        }
        List<String> inputs = new ArrayList<>();
        for (int id : InputDevice.getDeviceIds()) {
            InputDevice d = InputDevice.getDevice(id);
            if (d != null && !d.isVirtual()) {
                inputs.add(d.getName());
            }
        }
        setOutput(String.format(Locale.US,
                DemoI18n.t("USB设备(%d): %s\nhidraw节点: %s\n物理InputDevice: %s",
                        "USB devices(%d): %s\nhidraw nodes: %s\nPhysical Inputs: %s"),
                usb.size(), usb, hidraw, inputs));
    }

    private void toggleKeyListener() throws Exception {
        SuntekFaceDevice dev = SuntekFaceDevice.getInstance();
        Callbacks.KeyEventListener existing;
        synchronized (listenerStateLock) {
            if (destroyed) {
                return;
            }
            existing = keyListener;
            if (existing != null) {
                keyListener = null;
            }
        }
        if (existing != null) {
            dev.unregisterKeyEventListener(existing);
            if (!destroyed) {
                activity.runOnUiThread(() -> {
                    btnKeyListen.setText(DemoI18n.t("开启 SDK 按键监听", "Start Key Listener"));
                    UiKit.setButtonBg(btnKeyListen, UiKit.BTN_NEUTRAL);
                });
                setOutput(DemoI18n.t("已注销 SDK KeyEventListener", "Unregistered SDK KeyEventListener"));
            }
        } else {
            Callbacks.KeyEventListener listener = event -> {
                setOutput("⌨️ SDK KeyEvent: keyCode=" + event.getKeyCode() + " action=" + event.getAction());
                return false;
            };
            dev.registerKeyEventListener(listener);
            boolean keep;
            synchronized (listenerStateLock) {
                keep = !destroyed;
                if (keep) {
                    keyListener = listener;
                }
            }
            if (!keep) {
                dev.unregisterKeyEventListener(listener);
                return;
            }
            activity.runOnUiThread(() -> {
                btnKeyListen.setText(DemoI18n.t("停止 SDK 按键监听", "Stop Key Listener"));
                UiKit.setButtonBg(btnKeyListen, UiKit.ACCENT_AMBER);
            });
            setOutput(DemoI18n.t("✅ 已开启 SDK KeyEventListener（多路复用安全代理）",
                    "✅ SDK KeyEventListener started (multiplexed safe proxy)"));
        }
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
