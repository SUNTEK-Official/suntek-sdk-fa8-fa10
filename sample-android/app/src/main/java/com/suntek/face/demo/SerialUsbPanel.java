package com.suntek.face.demo;

import android.app.Activity;
import android.content.Context;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbManager;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import android.view.InputDevice;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Spinner;

import com.suntek.face.sdk.Callbacks;
import com.suntek.face.sdk.SuntekFaceDevice;

import java.io.File;
import java.io.FileDescriptor;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Module 7: Serial/RS232 non-blocking UART probe and USB HID + SDK {@link Callbacks.KeyEventListener} panel.
 *
 * <p>Customer SDK integration guide:
 * <ul>
 *   <li>UART ports ({@code /dev/ttyS6} external RS232, plus internal {@code /dev/ttyS0,1,3,7}) are accessed directly with standard Linux {@code O_NONBLOCK}
 *       or JNI {@code termios}; no proprietary SDK wrapper is required.</li>
 *   <li>SDK {@link SuntekFaceDevice#registerKeyEventListener} uses a process-wide multiplex proxy; always
 *       pair with {@link SuntekFaceDevice#unregisterKeyEventListener} in {@code onDestroy()}.</li>
 * </ul>
 */
final class SerialUsbPanel extends SdkPanelBase {
    private static final String[] TTY_NODES = {"/dev/ttyS6", "/dev/ttyS0", "/dev/ttyS1", "/dev/ttyS3", "/dev/ttyS7"};

    private final Spinner ttySpinner;
    private final EditText ttyTxEdit;
    private final Button btnKeyListen;
    private final Object listenerLock = new Object();
    private volatile Callbacks.KeyEventListener keyListener;

    SerialUsbPanel(Activity activity) {
        super(activity,
                DemoI18n.t("串口 / USB 输出（置顶）", "UART / USB Output (Pinned)"),
                DemoI18n.t("等待串口或 USB 检测...", "Ready for UART & USB checks..."));

        LinearLayout ttyCard = UiKit.makeCard(activity);
        ttyCard.addView(UiKit.makeSectionHeader(activity,
                DemoI18n.t("串口 / RS232 非阻塞连通探测与收发", "UART / RS232 Non-Blocking Probe & I/O"),
                DemoI18n.t("标配外部 RS232 对应 /dev/ttyS6；使用 Os.open(O_RDWR | O_NONBLOCK) 探测权限并试发数据，正式通讯请配合 JNI termios。",
                        "Standard external RS232 maps to /dev/ttyS6; probes /dev/ttyS* via Os.open(O_RDWR | O_NONBLOCK). Production apps add JNI termios.")));

        ttySpinner = UiKit.makeStyledSpinner(activity, TTY_NODES);
        ttyCard.addView(ttySpinner);

        ttyTxEdit = UiKit.makeEditText(activity, DemoI18n.t("输入串口测试载荷", "TX payload"), "AT\\r\\n");
        LinearLayout.LayoutParams txLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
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

        LinearLayout hidCard = UiKit.makeCard(activity);
        hidCard.addView(UiKit.makeSectionHeader(activity,
                DemoI18n.t("USB HID 枚举 & SDK 按键监听", "USB HID Enumeration & SDK Key Listener"),
                DemoI18n.t("列举 USB 外设、/dev/hidraw* 及 InputDevice；或开启 SDK KeyEventListener 捕获全局按键事件。",
                        "Enumerates USB devices, /dev/hidraw*, and InputDevices, or starts SDK KeyEventListener.")));

        EditText hidInputEdit = UiKit.makeEditText(activity,
                DemoI18n.t("点击聚焦后可用 USB 键盘模拟设备输入测试", "Focus here for USB HID keyboard-wedge input"), null);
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
            final String node = ttySpinner.getSelectedItem() != null ? String.valueOf(ttySpinner.getSelectedItem()) : TTY_NODES[0];
            final String raw = ttyTxEdit.getText().toString();
            runBg(() -> sendAndReadTty(node, raw));
        });
        btnEnumUsb.setOnClickListener(v -> runBg(this::enumerateUsbAndHid));
        btnKeyListen.setOnClickListener(v -> runBg(this::toggleKeyListener));
    }

    @Override
    void onDestroy() {
        Callbacks.KeyEventListener toUnreg;
        synchronized (listenerLock) {
            super.onDestroy();
            toUnreg = keyListener;
            keyListener = null;
        }
        if (toUnreg != null) {
            try { SuntekFaceDevice.getInstance().unregisterKeyEventListener(toUnreg); } catch (Throwable ignored) {}
        }
    }

    private void probeAllTty() {
        StringBuilder sb = new StringBuilder(DemoI18n.t("串口节点 O_RDWR|O_NONBLOCK 探测:\n", "UART O_RDWR|O_NONBLOCK probe:\n"));
        for (String p : TTY_NODES) {
            if (!new File(p).exists()) {
                sb.append("  ").append(p).append(": ").append(DemoI18n.t("不存在", "missing")).append('\n');
            } else {
                String err = AutoCheckPanel.probeNonBlockingOpen(p);
                sb.append("  ").append(p).append(": ").append(err == null ? DemoI18n.t("✅ 可直接读写", "✅ RW accessible") : "❌ " + err).append('\n');
            }
        }
        setOutput(sb.toString().trim());
    }

    private void sendAndReadTty(String node, String rawInput) {
        byte[] tx = rawInput.replace("\\r", "\r").replace("\\n", "\n").getBytes(StandardCharsets.UTF_8);
        FileDescriptor fd = null;
        try {
            fd = Os.open(node, OsConstants.O_RDWR | OsConstants.O_NONBLOCK, 0);
            int written = 0;
            try { written = Os.write(fd, tx, 0, tx.length); }
            catch (ErrnoException we) { if (we.errno != OsConstants.EAGAIN) throw we; }
            Thread.sleep(150);
            byte[] rx = new byte[512];
            int totalRead = 0;
            try { int n = Os.read(fd, rx, 0, rx.length); if (n > 0) totalRead = n; }
            catch (ErrnoException e) { if (e.errno != OsConstants.EAGAIN) throw e; }
            String rxPreview = totalRead > 0 ? new String(rx, 0, totalRead, StandardCharsets.UTF_8)
                    : DemoI18n.t("(无对端回包/未短接TX-RX)", "(no peer echo / TX-RX open)");
            setOutput(String.format(Locale.US,
                    DemoI18n.t("✅ %s 写入 %d/%d 字节，非阻塞读取 %d 字节：%s", "✅ %s wrote %d/%d bytes, non-block read %d bytes: %s"),
                    node, written, tx.length, totalRead, rxPreview));
        } catch (Throwable th) {
            setOutput(DemoI18n.t("❌ 串口读写失败 (", "❌ UART I/O failed (") + node + "): " + th.getMessage());
        } finally {
            if (fd != null) try { Os.close(fd); } catch (ErrnoException ignored) {}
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
            if (d != null && !d.isVirtual()) inputs.add(d.getName());
        }
        setOutput(String.format(Locale.US,
                DemoI18n.t("USB设备(%d): %s\nhidraw节点: %s\n物理InputDevice: %s", "USB devices(%d): %s\nhidraw nodes: %s\nPhysical Inputs: %s"),
                usb.size(), usb, hidraw, inputs));
    }

    private void toggleKeyListener() throws Exception {
        SuntekFaceDevice dev = SuntekFaceDevice.getInstance();
        Callbacks.KeyEventListener existing;
        synchronized (listenerLock) {
            if (destroyed) return;
            existing = keyListener;
            if (existing != null) keyListener = null;
        }
        if (existing != null) {
            dev.unregisterKeyEventListener(existing);
            postUi(() -> {
                btnKeyListen.setText(DemoI18n.t("开启 SDK 按键监听", "Start Key Listener"));
                UiKit.setButtonBg(btnKeyListen, UiKit.BTN_NEUTRAL);
            });
            setOutput(DemoI18n.t("已注销 SDK KeyEventListener", "Unregistered SDK KeyEventListener"));
        } else {
            Callbacks.KeyEventListener listener = event -> {
                setOutput("⌨️ SDK KeyEvent: keyCode=" + event.getKeyCode() + " action=" + event.getAction());
                return false;
            };
            dev.registerKeyEventListener(listener);
            boolean keep;
            synchronized (listenerLock) { keep = !destroyed; if (keep) keyListener = listener; }
            if (!keep) { dev.unregisterKeyEventListener(listener); return; }
            postUi(() -> {
                btnKeyListen.setText(DemoI18n.t("停止 SDK 按键监听", "Stop Key Listener"));
                UiKit.setButtonBg(btnKeyListen, UiKit.ACCENT_AMBER);
            });
            setOutput(DemoI18n.t("✅ 已开启 SDK KeyEventListener（多路复用安全代理）", "✅ SDK KeyEventListener started (multiplexed safe proxy)"));
        }
    }
}
