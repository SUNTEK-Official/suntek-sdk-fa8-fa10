package com.suntek.face.demo;

import android.app.Activity;
import android.os.RemoteException;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.Spinner;

import com.suntek.face.sdk.Callbacks;
import com.suntek.face.sdk.GpioMode;
import com.suntek.face.sdk.GpioPin;
import com.suntek.face.sdk.GpioState;
import com.suntek.face.sdk.SuntekFaceDevice;
import com.suntek.face.sdk.WiegandFormat;
import com.suntek.face.sdk.WiegandMode;

import java.util.Locale;

/**
 * Module 5: GPIO read/write + multiplexed {@link Callbacks.GpioListener} and single-slot Wiegand reader/transmitter.
 *
 * <p>Customer SDK integration guide:
 * <ul>
 *   <li>Unregister per-page listeners in {@code onDestroy()} ({@link SuntekFaceDevice#unregisterGpioListener}
 *       and {@link SuntekFaceDevice#stopWiegandReader()}); SDK multiplexes callbacks to avoid firmware leaks.</li>
 *   <li>Use {@link SuntekFaceDevice#startWiegandReader} rather than polling {@code readWiegandBlocking} on UI.</li>
 * </ul>
 */
final class GpioWiegandPanel extends SdkPanelBase {
    private static final int[] PIN_VALUES = {
            GpioPin.GPIO_1, GpioPin.GPIO_2, GpioPin.GPIO_3, GpioPin.GPIO_4, GpioPin.GPIO_5,
            GpioPin.RELAY, GpioPin.BELL, GpioPin.CASHBOX_0, GpioPin.LIGHT_RED
    };

    private final Spinner pinSpinner;
    private final Button btnGpioListen, btnWgLoop;
    private final Object listenerLock = new Object();
    private volatile Callbacks.GpioListener activeGpioListener;
    private volatile int listenedPin = -1;

    GpioWiegandPanel(Activity activity) {
        super(activity,
                DemoI18n.t("GPIO / 韦根实时回执（置顶）", "GPIO / Wiegand Output (Pinned)"),
                DemoI18n.t("等待 GPIO 或韦根操作...", "Ready for GPIO & Wiegand checks..."));

        // Card 1: GPIO
        LinearLayout gpioCard = UiKit.makeCard(activity);
        gpioCard.addView(UiKit.makeSectionHeader(activity,
                DemoI18n.t("GPIO 引脚读写 & 电平监听", "GPIO Read/Write & Edge Listener"),
                DemoI18n.t("读写引脚电平/方向模式，或开启 SDK 多路复用 GpioListener 监听外部电平变化。",
                        "Read/write pin level/direction mode, or attach a multiplexed GpioListener for edge-change callbacks.")));

        pinSpinner = UiKit.makeStyledSpinner(activity, new String[]{
                "GPIO_1 (0)", "GPIO_2 (1)", "GPIO_3 (2)", "GPIO_4 (3)", "GPIO_5 (4)",
                DemoI18n.t("RELAY (20) 门禁继电器", "RELAY (20) Door Relay"),
                DemoI18n.t("BELL (21) 门铃", "BELL (21) Doorbell"),
                DemoI18n.t("CASHBOX_0 (22) 钱箱", "CASHBOX_0 (22) Cashbox"),
                DemoI18n.t("LIGHT_RED (15) 红灯", "LIGHT_RED (15) Red LED")
        });
        gpioCard.addView(pinSpinner);

        LinearLayout gRow1 = UiKit.makeRow(activity);
        Button btnRead = UiKit.makeButton(activity, DemoI18n.t("读电平/模式", "Read Pin/Mode"), UiKit.BTN_NEUTRAL, 1f);
        Button btnHigh = UiKit.makeButton(activity, DemoI18n.t("写 HIGH", "Write HIGH"), UiKit.BTN_NEUTRAL, 1f);
        gRow1.addView(btnRead);
        gRow1.addView(btnHigh);
        gpioCard.addView(gRow1);

        LinearLayout gRow2 = UiKit.makeRow(activity);
        Button btnLow = UiKit.makeButton(activity, DemoI18n.t("写 LOW", "Write LOW"), UiKit.BTN_NEUTRAL, 1f);
        btnGpioListen = UiKit.makeButton(activity, DemoI18n.t("开启引脚监听", "Start Listener"), UiKit.ACCENT_TEAL, 1.2f);
        gRow2.addView(btnLow);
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
        wgCard.addView(UiKit.makeSectionHeader(activity,
                DemoI18n.t("韦根 (Wiegand) 读卡与发卡", "Wiegand Card Reader & Transmitter"),
                DemoI18n.t("通过 startWiegandReader() 持续监听门禁卡号（自动退避重连），或发送 WG26/WG34 帧。",
                        "Starts single-slot continuous Wiegand polling via startWiegandReader() or sends WG26/WG34 frames.")));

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

        btnRead.setOnClickListener(v -> {
            final int pin = selectedPin();
            runBg(() -> {
                SuntekFaceDevice dev = SuntekFaceDevice.getInstance();
                boolean sup = dev.isGpioSupport(pin);
                setOutput(String.format(Locale.US,
                        DemoI18n.t("引脚 %d (%s): support=%s, mode=%s, value=%d", "Pin %d (%s): support=%s, mode=%s, value=%d"),
                        pin, sup ? dev.getGpioName(pin) : "-", sup, sup ? dev.getGpioMode(pin) : null, sup ? dev.readGpio(pin) : -1));
            });
        });
        btnHigh.setOnClickListener(v -> writeSelectedPin(GpioState.HIGH));
        btnLow.setOnClickListener(v -> writeSelectedPin(GpioState.LOW));
        btnGpioListen.setOnClickListener(v -> { final int pin = selectedPin(); runBg(() -> toggleGpioListener(pin)); });
        btnModeIn.setOnClickListener(v -> setSelectedPinMode(GpioMode.INPUT));
        btnModeOut.setOnClickListener(v -> setSelectedPinMode(GpioMode.OUTPUT));

        btnWgLoop.setOnClickListener(v -> runBg(this::toggleWiegandLoop));
        btnWg26.setOnClickListener(v -> sendWiegand(WiegandFormat.WIEGAND_26, 654321L, "WG26 (654321)"));
        btnWg34.setOnClickListener(v -> sendWiegand(WiegandFormat.WIEGAND_34, 12345678L, "WG34 (12345678)"));
        btnWgMode.setOnClickListener(v -> runBg(() -> setOutput(
                DemoI18n.t("当前韦根模式=", "Current Wiegand mode=") + SuntekFaceDevice.getInstance().readWiegandMode())));
        btnWgSetReader.setOnClickListener(v -> setWgMode(WiegandMode.READER));
        btnWgSetWriter.setOnClickListener(v -> setWgMode(WiegandMode.WRITER));
    }

    @Override
    void onDestroy() {
        Callbacks.GpioListener toRemove;
        int pinToRemove;
        synchronized (listenerLock) {
            super.onDestroy();
            toRemove = activeGpioListener;
            pinToRemove = listenedPin;
            activeGpioListener = null;
            listenedPin = -1;
        }
        try { SuntekFaceDevice.getInstance().stopWiegandReader(); } catch (Throwable ignored) {}
        if (toRemove != null && pinToRemove >= 0) {
            try { SuntekFaceDevice.getInstance().unregisterGpioListener(pinToRemove, toRemove); } catch (Throwable ignored) {}
        }
    }

    private void writeSelectedPin(final GpioState state) {
        final int pin = selectedPin();
        runBg(() -> setOutput(DemoI18n.t("写引脚 ", "Write pin ") + pin + " " + state + " -> "
                + SuntekFaceDevice.getInstance().writeGpio(pin, state)));
    }

    private void setSelectedPinMode(final GpioMode mode) {
        final int pin = selectedPin();
        runBg(() -> {
            SuntekFaceDevice dev = SuntekFaceDevice.getInstance();
            boolean ok = dev.setGpioMode(pin, mode);
            String warn = (pin == GpioPin.RELAY && mode == GpioMode.INPUT)
                    ? DemoI18n.t("\n⚠️ 注意：门禁继电器设为 INPUT 后将无法吸合，请点「设输出 OUTPUT」恢复",
                            "\n⚠️ Warning: RELAY in INPUT mode cannot energize; click 'Set OUTPUT' to restore") : "";
            setOutput(DemoI18n.t("设置引脚 ", "Set pin ") + pin + " " + mode + " -> " + ok
                    + DemoI18n.t(" | 当前模式=", " | current mode=") + dev.getGpioMode(pin) + warn);
        });
    }

    private void sendWiegand(final WiegandFormat fmt, final long cardNo, final String label) {
        runBg(() -> setOutput(DemoI18n.t("发送 ", "Send ") + label + " -> "
                + SuntekFaceDevice.getInstance().writeWiegand(fmt, cardNo)));
    }

    private void setWgMode(final WiegandMode mode) {
        runBg(() -> {
            SuntekFaceDevice dev = SuntekFaceDevice.getInstance();
            boolean ok = dev.setWiegandMode(mode);
            setOutput(DemoI18n.t("设置韦根 ", "Set Wiegand ") + mode + " -> " + ok
                    + DemoI18n.t(" | 读回=", " | readback=") + dev.readWiegandMode());
        });
    }

    private void toggleGpioListener(int pin) throws RemoteException {
        SuntekFaceDevice dev = SuntekFaceDevice.getInstance();
        Callbacks.GpioListener existing;
        int prevPin;
        synchronized (listenerLock) {
            if (destroyed) return;
            existing = activeGpioListener;
            prevPin = listenedPin;
            if (existing != null) { activeGpioListener = null; listenedPin = -1; }
        }
        if (existing != null) {
            dev.unregisterGpioListener(prevPin, existing);
            postUi(() -> {
                btnGpioListen.setText(DemoI18n.t("开启引脚监听", "Start Listener"));
                UiKit.setButtonBg(btnGpioListen, UiKit.ACCENT_TEAL);
            });
            setOutput(DemoI18n.t("已注销引脚 " + prevPin + " 监听", "Unregistered pin " + prevPin + " listener"));
        } else {
            Callbacks.GpioListener listener = (p, oldV, newV) -> setOutput(String.format(Locale.US,
                    DemoI18n.t("⚡ GPIO 变化回调：pin=%d (%d -> %d)", "⚡ GPIO edge: pin=%d (%d -> %d)"), p, oldV, newV));
            dev.registerGpioListener(pin, listener);
            boolean keep;
            synchronized (listenerLock) {
                keep = !destroyed;
                if (keep) { activeGpioListener = listener; listenedPin = pin; }
            }
            if (!keep) { dev.unregisterGpioListener(pin, listener); return; }
            postUi(() -> {
                btnGpioListen.setText(DemoI18n.t("停止引脚监听", "Stop Listener"));
                UiKit.setButtonBg(btnGpioListen, UiKit.ACCENT_AMBER);
            });
            setOutput(DemoI18n.t("✅ 已开启引脚 " + pin + " 电平变化监听", "✅ Listening for edge changes on pin " + pin));
        }
    }

    private void toggleWiegandLoop() throws RemoteException {
        if (destroyed) return;
        final SuntekFaceDevice dev = SuntekFaceDevice.getInstance();
        if (dev.isWiegandReaderRunning()) {
            dev.stopWiegandReader();
            postUi(() -> {
                btnWgLoop.setText(DemoI18n.t("开启持续读韦根", "Start Wiegand Reader"));
                UiKit.setButtonBg(btnWgLoop, UiKit.ACCENT_BLUE);
            });
            setOutput(DemoI18n.t("已停止持续读韦根", "Stopped Wiegand reader"));
        } else {
            dev.startWiegandReader(new Callbacks.WiegandCallback() {
                @Override public void onCardRead(long cardNo) { setOutput(DemoI18n.t("✅ 收到韦根刷卡卡号=", "✅ Wiegand card read=") + cardNo); }
                @Override public void onError() {
                    if (!dev.isWiegandReaderRunning() && !destroyed) {
                        postUi(() -> {
                            btnWgLoop.setText(DemoI18n.t("开启持续读韦根", "Start Wiegand Reader"));
                            UiKit.setButtonBg(btnWgLoop, UiKit.ACCENT_BLUE);
                        });
                        setOutput(DemoI18n.t("❌ 韦根连续读取失败达上限，已自动停止", "❌ Wiegand reader hit max consecutive errors and stopped"));
                    } else {
                        setOutput(DemoI18n.t("⚠️ 韦根读卡返回 onError（SDK 已退避重连中）", "⚠️ Wiegand onError (SDK backing off/retrying)"));
                    }
                }
            });
            if (destroyed) { dev.stopWiegandReader(); return; }
            postUi(() -> {
                btnWgLoop.setText(DemoI18n.t("停止读韦根", "Stop Wiegand Reader"));
                UiKit.setButtonBg(btnWgLoop, UiKit.BTN_DANGER);
            });
            setOutput(DemoI18n.t("✅ 已开启持续读韦根，可刷卡触发回调...", "✅ Continuous Wiegand reader started; swipe card..."));
        }
    }

    private int selectedPin() {
        int pos = pinSpinner.getSelectedItemPosition();
        return (pos >= 0 && pos < PIN_VALUES.length) ? PIN_VALUES[pos] : GpioPin.RELAY;
    }
}
