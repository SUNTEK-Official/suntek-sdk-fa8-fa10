package com.suntek.face.demo;

import android.app.Activity;
import android.os.RemoteException;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;

import com.suntek.face.sdk.Callbacks;
import com.suntek.face.sdk.GpioMode;
import com.suntek.face.sdk.GpioPin;
import com.suntek.face.sdk.GpioState;
import com.suntek.face.sdk.SuntekFaceDevice;
import com.suntek.face.sdk.WiegandFormat;
import com.suntek.face.sdk.WiegandMode;

import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Module 5: GPIO read/write + multiplexed IGpioListener and Wiegand reader/transmitter panel.
 */
final class GpioWiegandPanel {
    private static final int[] PIN_VALUES = {
            GpioPin.GPIO_1, GpioPin.GPIO_2, GpioPin.GPIO_3, GpioPin.GPIO_4, GpioPin.GPIO_5,
            GpioPin.RELAY, GpioPin.BELL, GpioPin.CASHBOX_0, GpioPin.LIGHT_RED
    };

    private final Activity activity;
    private final LinearLayout rootView;
    private final TextView outView;
    private final Spinner pinSpinner;
    private final Button btnGpioListen;
    private final Button btnWgLoop;

    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "GpioWiegandWorker");
        t.setDaemon(true);
        return t;
    });
    private final Object listenerStateLock = new Object();
    private volatile boolean destroyed = false;
    private volatile Callbacks.GpioListener activeGpioListener;
    private volatile int listenedPin = -1;

    GpioWiegandPanel(Activity activity) {
        this.activity = activity;

        rootView = new LinearLayout(activity);
        rootView.setOrientation(LinearLayout.VERTICAL);

        final String readyText = DemoI18n.t("等待 GPIO 或韦根操作...", "Ready for GPIO & Wiegand checks...");
        UiKit.PinnedOutputCard pinnedOut = UiKit.makePinnedOutputCard(
                activity,
                DemoI18n.t("GPIO / 韦根实时回执（置顶）", "GPIO / Wiegand Output (Pinned)"),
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

        // Card 1: GPIO
        LinearLayout gpioCard = UiKit.makeCard(activity);
        gpioCard.addView(UiKit.makeSectionHeader(
                activity,
                DemoI18n.t("GPIO 引脚读写 & 电平监听", "GPIO Read/Write & Edge Listener"),
                DemoI18n.t(
                        "选择引脚后可读取当前电平与方向模式(INPUT/OUTPUT)、写入 HIGH/LOW，或开启 SDK 多路复用 IGpioListener 监听外部触发电平变化。",
                        "Select a pin to read level/direction mode, write HIGH/LOW, or attach a multiplexed SDK IGpioListener for edge-change callbacks.")));

        String[] pinLabels = {
                "GPIO_1 (0)", "GPIO_2 (1)", "GPIO_3 (2)", "GPIO_4 (3)", "GPIO_5 (4)",
                DemoI18n.t("RELAY (20) 门禁继电器", "RELAY (20) Door Relay"),
                DemoI18n.t("BELL (21) 门铃", "BELL (21) Doorbell"),
                DemoI18n.t("CASHBOX_0 (22) 钱箱", "CASHBOX_0 (22) Cashbox"),
                DemoI18n.t("LIGHT_RED (15) 红灯", "LIGHT_RED (15) Red LED")
        };
        pinSpinner = UiKit.makeStyledSpinner(activity, pinLabels);
        gpioCard.addView(pinSpinner);

        LinearLayout gRow1 = UiKit.makeRow(activity);
        Button btnGpioRead = UiKit.makeButton(activity, DemoI18n.t("读电平/模式", "Read Pin/Mode"), UiKit.BTN_NEUTRAL, 1f);
        Button btnGpioHigh = UiKit.makeButton(activity, DemoI18n.t("写 HIGH", "Write HIGH"), UiKit.BTN_NEUTRAL, 1f);
        gRow1.addView(btnGpioRead);
        gRow1.addView(btnGpioHigh);
        gpioCard.addView(gRow1);

        LinearLayout gRow2 = UiKit.makeRow(activity);
        Button btnGpioLow = UiKit.makeButton(activity, DemoI18n.t("写 LOW", "Write LOW"), UiKit.BTN_NEUTRAL, 1f);
        btnGpioListen = UiKit.makeButton(activity, DemoI18n.t("开启引脚监听", "Start Listener"), UiKit.ACCENT_TEAL, 1.2f);
        gRow2.addView(btnGpioLow);
        gRow2.addView(btnGpioListen);
        gpioCard.addView(gRow2);

        LinearLayout gRow3 = UiKit.makeRow(activity);
        Button btnModeIn = UiKit.makeButton(activity, DemoI18n.t("设输入 INPUT", "Set INPUT"), UiKit.BTN_NEUTRAL, 1f);
        Button btnModeOut = UiKit.makeButton(activity, DemoI18n.t("设输出 OUTPUT", "Set OUTPUT"), UiKit.BTN_NEUTRAL, 1f);
        gRow3.addView(btnModeIn);
        gRow3.addView(btnModeOut);
        gpioCard.addView(gRow3);
        body.addView(gpioCard);

        // Card 2: Wiegand
        LinearLayout wgCard = UiKit.makeCard(activity);
        wgCard.addView(UiKit.makeSectionHeader(
                activity,
                DemoI18n.t("韦根 (Wiegand) 读卡与发卡", "Wiegand Card Reader & Transmitter"),
                DemoI18n.t(
                        "通过 SDK 单槽位读卡管理 startWiegandReader() 持续监听门禁卡号（自动退避防固件线程泄漏），或主动下发 WG26/WG34 协议卡号。",
                        "Starts single-slot continuous Wiegand polling via startWiegandReader() (with backoff safety) or sends WG26/WG34 frames via writeWiegand().")));

        LinearLayout wRow1 = UiKit.makeRow(activity);
        btnWgLoop = UiKit.makeButton(activity, DemoI18n.t("开启持续读韦根", "Start Wiegand Reader"), UiKit.ACCENT_BLUE, 1.4f);
        Button btnWgMode = UiKit.makeButton(activity, DemoI18n.t("查询当前模式", "Read Mode"), UiKit.BTN_NEUTRAL, 1f);
        wRow1.addView(btnWgLoop);
        wRow1.addView(btnWgMode);
        wgCard.addView(wRow1);

        LinearLayout wRow2 = UiKit.makeRow(activity);
        Button btnWg26 = UiKit.makeButton(activity, DemoI18n.t("发送 WG26 (654321)", "Send WG26"), UiKit.BTN_NEUTRAL, 1f);
        Button btnWg34 = UiKit.makeButton(activity, DemoI18n.t("发送 WG34 (12345678)", "Send WG34"), UiKit.BTN_NEUTRAL, 1f);
        wRow2.addView(btnWg26);
        wRow2.addView(btnWg34);
        wgCard.addView(wRow2);

        LinearLayout wRow3 = UiKit.makeRow(activity);
        Button btnWgSetReader = UiKit.makeButton(activity, DemoI18n.t("切读卡模式 (READER)", "Set READER"), UiKit.BTN_NEUTRAL, 1f);
        Button btnWgSetWriter = UiKit.makeButton(activity, DemoI18n.t("切发卡模式 (WRITER)", "Set WRITER"), UiKit.BTN_NEUTRAL, 1f);
        wRow3.addView(btnWgSetReader);
        wRow3.addView(btnWgSetWriter);
        wgCard.addView(wRow3);
        body.addView(wgCard);

        btnGpioRead.setOnClickListener(v -> {
            final int pin = selectedPin();
            runBg(() -> {
                SuntekFaceDevice dev = SuntekFaceDevice.getInstance();
                boolean sup = dev.isGpioSupport(pin);
                GpioMode mode = sup ? dev.getGpioMode(pin) : null;
                int val = sup ? dev.readGpio(pin) : -1;
                setOutput(String.format(Locale.US,
                        DemoI18n.t("引脚 %d (%s): support=%s, mode=%s, value=%d",
                                "Pin %d (%s): support=%s, mode=%s, value=%d"),
                        pin, sup ? dev.getGpioName(pin) : "-", sup, mode, val));
            });
        });
        btnGpioHigh.setOnClickListener(v -> {
            final int pin = selectedPin();
            runBg(() -> {
                boolean ok = SuntekFaceDevice.getInstance().writeGpio(pin, GpioState.HIGH);
                setOutput(DemoI18n.t("写引脚 ", "Write pin ") + pin + " HIGH -> " + ok);
            });
        });
        btnGpioLow.setOnClickListener(v -> {
            final int pin = selectedPin();
            runBg(() -> {
                boolean ok = SuntekFaceDevice.getInstance().writeGpio(pin, GpioState.LOW);
                setOutput(DemoI18n.t("写引脚 ", "Write pin ") + pin + " LOW -> " + ok);
            });
        });
        btnGpioListen.setOnClickListener(v -> {
            final int pin = selectedPin();
            runBg(() -> toggleGpioListener(pin));
        });
        btnModeIn.setOnClickListener(v -> {
            final int pin = selectedPin();
            runBg(() -> {
                SuntekFaceDevice dev = SuntekFaceDevice.getInstance();
                boolean ok = dev.setGpioMode(pin, GpioMode.INPUT);
                GpioMode rb = dev.getGpioMode(pin);
                String warn = (pin == GpioPin.RELAY)
                        ? DemoI18n.t("\n⚠️ 注意：门禁继电器设为 INPUT 后将无法吸合，请点「设输出 OUTPUT」恢复",
                                "\n⚠️ Warning: RELAY in INPUT mode cannot energize; click 'Set OUTPUT' to restore")
                        : "";
                setOutput(DemoI18n.t("设置引脚 ", "Set pin ") + pin + " INPUT -> " + ok
                        + DemoI18n.t(" | 当前模式=", " | current mode=") + rb + warn);
            });
        });
        btnModeOut.setOnClickListener(v -> {
            final int pin = selectedPin();
            runBg(() -> {
                SuntekFaceDevice dev = SuntekFaceDevice.getInstance();
                boolean ok = dev.setGpioMode(pin, GpioMode.OUTPUT);
                GpioMode rb = dev.getGpioMode(pin);
                setOutput(DemoI18n.t("设置引脚 ", "Set pin ") + pin + " OUTPUT -> " + ok
                        + DemoI18n.t(" | 当前模式=", " | current mode=") + rb);
            });
        });

        btnWgLoop.setOnClickListener(v -> runBg(this::toggleWiegandLoop));
        btnWg26.setOnClickListener(v -> runBg(() -> {
            boolean ok = SuntekFaceDevice.getInstance().writeWiegand(WiegandFormat.WIEGAND_26, 654321L);
            setOutput(DemoI18n.t("发送 WG26 (654321) -> ", "Send WG26 (654321) -> ") + ok);
        }));
        btnWg34.setOnClickListener(v -> runBg(() -> {
            boolean ok = SuntekFaceDevice.getInstance().writeWiegand(WiegandFormat.WIEGAND_34, 12345678L);
            setOutput(DemoI18n.t("发送 WG34 (12345678) -> ", "Send WG34 (12345678) -> ") + ok);
        }));
        btnWgMode.setOnClickListener(v -> runBg(() -> {
            WiegandMode m = SuntekFaceDevice.getInstance().readWiegandMode();
            setOutput(DemoI18n.t("当前韦根模式=", "Current Wiegand mode=") + m);
        }));
        btnWgSetReader.setOnClickListener(v -> runBg(() -> {
            SuntekFaceDevice dev = SuntekFaceDevice.getInstance();
            boolean ok = dev.setWiegandMode(WiegandMode.READER);
            setOutput(DemoI18n.t("设置韦根 READER -> ", "Set Wiegand READER -> ") + ok
                    + DemoI18n.t(" | 读回=", " | readback=") + dev.readWiegandMode());
        }));
        btnWgSetWriter.setOnClickListener(v -> runBg(() -> {
            SuntekFaceDevice dev = SuntekFaceDevice.getInstance();
            boolean ok = dev.setWiegandMode(WiegandMode.WRITER);
            setOutput(DemoI18n.t("设置韦根 WRITER -> ", "Set Wiegand WRITER -> ") + ok
                    + DemoI18n.t(" | 读回=", " | readback=") + dev.readWiegandMode());
        }));
    }

    View getView() {
        return rootView;
    }

    void onDestroy() {
        Callbacks.GpioListener toRemove;
        int pinToRemove;
        synchronized (listenerStateLock) {
            destroyed = true;
            toRemove = activeGpioListener;
            pinToRemove = listenedPin;
            activeGpioListener = null;
            listenedPin = -1;
        }
        try {
            SuntekFaceDevice.getInstance().stopWiegandReader();
        } catch (Throwable ignored) {
        }
        if (toRemove != null && pinToRemove >= 0) {
            try {
                SuntekFaceDevice.getInstance().unregisterGpioListener(pinToRemove, toRemove);
            } catch (Throwable ignored) {
            }
        }
        worker.shutdownNow();
    }

    private void toggleGpioListener(int pin) throws RemoteException {
        SuntekFaceDevice dev = SuntekFaceDevice.getInstance();
        Callbacks.GpioListener existing;
        int prevPin;
        synchronized (listenerStateLock) {
            if (destroyed) {
                return;
            }
            existing = activeGpioListener;
            prevPin = listenedPin;
            if (existing != null) {
                activeGpioListener = null;
                listenedPin = -1;
            }
        }
        if (existing != null) {
            dev.unregisterGpioListener(prevPin, existing);
            if (!destroyed) {
                activity.runOnUiThread(() -> {
                    btnGpioListen.setText(DemoI18n.t("开启引脚监听", "Start Listener"));
                    UiKit.setButtonBg(btnGpioListen, UiKit.ACCENT_TEAL);
                });
                setOutput(DemoI18n.t("已注销引脚 " + prevPin + " 监听", "Unregistered pin " + prevPin + " listener"));
            }
        } else {
            Callbacks.GpioListener listener = (p, oldV, newV) ->
                    setOutput(String.format(Locale.US,
                            DemoI18n.t("⚡ GPIO 变化回调：pin=%d (%d -> %d)", "⚡ GPIO edge: pin=%d (%d -> %d)"),
                            p, oldV, newV));
            dev.registerGpioListener(pin, listener);
            boolean keep;
            synchronized (listenerStateLock) {
                keep = !destroyed;
                if (keep) {
                    activeGpioListener = listener;
                    listenedPin = pin;
                }
            }
            if (!keep) {
                dev.unregisterGpioListener(pin, listener);
                return;
            }
            activity.runOnUiThread(() -> {
                btnGpioListen.setText(DemoI18n.t("停止引脚监听", "Stop Listener"));
                UiKit.setButtonBg(btnGpioListen, UiKit.ACCENT_AMBER);
            });
            setOutput(DemoI18n.t("✅ 已开启引脚 " + pin + " 电平变化监听",
                    "✅ Listening for edge changes on pin " + pin));
        }
    }

    private void toggleWiegandLoop() throws RemoteException {
        if (destroyed) {
            return;
        }
        final SuntekFaceDevice dev = SuntekFaceDevice.getInstance();
        if (dev.isWiegandReaderRunning()) {
            dev.stopWiegandReader();
            if (!destroyed) {
                activity.runOnUiThread(() -> {
                    btnWgLoop.setText(DemoI18n.t("开启持续读韦根", "Start Wiegand Reader"));
                    UiKit.setButtonBg(btnWgLoop, UiKit.ACCENT_BLUE);
                });
                setOutput(DemoI18n.t("已停止持续读韦根", "Stopped Wiegand reader"));
            }
        } else {
            dev.startWiegandReader(new Callbacks.WiegandCallback() {
                @Override
                public void onCardRead(long cardNo) {
                    setOutput(DemoI18n.t("✅ 收到韦根刷卡卡号=", "✅ Wiegand card read=") + cardNo);
                }

                @Override
                public void onError() {
                    boolean stillRunning = dev.isWiegandReaderRunning();
                    if (!stillRunning && !destroyed) {
                        activity.runOnUiThread(() -> {
                            btnWgLoop.setText(DemoI18n.t("开启持续读韦根", "Start Wiegand Reader"));
                            UiKit.setButtonBg(btnWgLoop, UiKit.ACCENT_BLUE);
                        });
                        setOutput(DemoI18n.t("❌ 韦根连续读取失败达上限，已自动停止",
                                "❌ Wiegand reader hit max consecutive errors and stopped"));
                    } else {
                        setOutput(DemoI18n.t("⚠️ 韦根读卡返回 onError（SDK 已退避重连中）",
                                "⚠️ Wiegand onError (SDK backing off/retrying)"));
                    }
                }
            });
            if (destroyed) {
                dev.stopWiegandReader();
                return;
            }
            activity.runOnUiThread(() -> {
                btnWgLoop.setText(DemoI18n.t("停止读韦根", "Stop Wiegand Reader"));
                UiKit.setButtonBg(btnWgLoop, UiKit.BTN_DANGER);
            });
            setOutput(DemoI18n.t("✅ 已开启持续读韦根，可刷卡触发回调...",
                    "✅ Continuous Wiegand reader started; swipe card to trigger callback..."));
        }
    }

    private int selectedPin() {
        int pos = pinSpinner.getSelectedItemPosition();
        if (pos < 0 || pos >= PIN_VALUES.length) {
            return GpioPin.RELAY;
        }
        return PIN_VALUES[pos];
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
