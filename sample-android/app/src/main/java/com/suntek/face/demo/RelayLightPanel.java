package com.suntek.face.demo;

import android.app.Activity;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

import com.suntek.face.sdk.Callbacks;
import com.suntek.face.sdk.GpioPin;
import com.suntek.face.sdk.GpioState;
import com.suntek.face.sdk.LightType;
import com.suntek.face.sdk.SuntekFaceDevice;

import java.util.concurrent.atomic.AtomicInteger;

/**
 * Module 4: Door relay ({@link GpioPin#RELAY}) and 4-channel LED reference panel.
 *
 * <p>Customer SDK integration guide:
 * <ul>
 *   <li>Prefer {@link SuntekFaceDevice#pulseRelayAsync(long, Callbacks.RelayPulseCallback)} for UI-safe
 *       non-blocking door unlock with automatic {@code OUTPUT} restoration and {@code LOW} reset.</li>
 *   <li>Use {@link SuntekFaceDevice#setLightBrightness(LightType, int)} for LEDs; coalesce rapid
 *       {@link SeekBar} updates onto a background worker so Binder IPC never stalls the UI thread.</li>
 * </ul>
 */
final class RelayLightPanel extends SdkPanelBase {
    private final SeekBar whiteBar, irBar;
    private final TextView whiteTxt, irTxt;
    private final AtomicInteger pendingWhite = new AtomicInteger(-1);
    private final AtomicInteger pendingIr = new AtomicInteger(-1);

    RelayLightPanel(Activity activity) {
        super(activity,
                DemoI18n.t("门禁与灯控回执（置顶）", "Relay & LED Output (Pinned)"),
                DemoI18n.t("等待门禁或灯光操作...", "Ready for relay & LED control..."));

        // Card 1: Relay control
        LinearLayout relayCard = UiKit.makeCard(activity);
        relayCard.addView(UiKit.makeSectionHeader(activity,
                DemoI18n.t("门禁继电器控制 RELAY(20)", "Door Relay Control RELAY(20)"),
                DemoI18n.t("推荐使用 pulseRelayAsync(ms, callback) 异步点动，不阻塞主线程并自动延时复位。",
                        "Prefer pulseRelayAsync(ms, callback) for non-blocking auto-reset door unlocking.")));

        LinearLayout rRow1 = UiKit.makeRow(activity);
        Button btnPulse = UiKit.makeButton(activity, DemoI18n.t("异步点动 1s", "Async Pulse 1s"), UiKit.ACCENT_BLUE, 1.2f);
        Button btnRead = UiKit.makeButton(activity, DemoI18n.t("读取继电器电平", "Read Relay State"), UiKit.ACCENT_TEAL, 1f);
        rRow1.addView(btnPulse);
        rRow1.addView(btnRead);
        relayCard.addView(rRow1);

        LinearLayout rRow2 = UiKit.makeRow(activity);
        Button btnHigh = UiKit.makeButton(activity, DemoI18n.t("吸合 HIGH", "Set HIGH"), UiKit.BTN_NEUTRAL, 1f);
        Button btnLow = UiKit.makeButton(activity, DemoI18n.t("断开 LOW", "Set LOW"), UiKit.BTN_NEUTRAL, 1f);
        rRow2.addView(btnHigh);
        rRow2.addView(btnLow);
        relayCard.addView(rRow2);
        body.addView(relayCard);

        // Card 2: 4-channel LEDs
        LinearLayout ledCard = UiKit.makeCard(activity);
        ledCard.addView(UiKit.makeSectionHeader(activity,
                DemoI18n.t("四路指示灯与补光灯控制", "4-Ch Indicator & Fill LEDs"),
                DemoI18n.t("红灯(15)/绿灯(16)为开关回读(0/255)；白光(18)/红外(19)支持 0~255 PWM 合并防抖下发。",
                        "Red(15)/Green(16) are binary (0/255); White(18)/IR(19) support 0~255 PWM with coalesced SeekBar updates.")));

        LinearLayout lRow = UiKit.makeRow(activity);
        Button btnRed = UiKit.makeButton(activity, DemoI18n.t("红灯切换", "Toggle Red"), UiKit.BTN_NEUTRAL, 1f);
        Button btnGreen = UiKit.makeButton(activity, DemoI18n.t("绿灯切换", "Toggle Green"), UiKit.BTN_NEUTRAL, 1f);
        Button btnAllOff = UiKit.makeButton(activity, DemoI18n.t("全灯熄灭", "All Off"), UiKit.BTN_NEUTRAL, 1f);
        lRow.addView(btnRed);
        lRow.addView(btnGreen);
        lRow.addView(btnAllOff);
        ledCard.addView(lRow);

        String wPrefix = DemoI18n.t("白光补光 PWM (pin=18): ", "White Fill PWM (pin=18): ");
        String irPrefix = DemoI18n.t("红外补光 PWM (pin=19): ", "IR Fill PWM (pin=19): ");
        whiteTxt = UiKit.makeInfoText(activity, wPrefix + "0");
        whiteBar = UiKit.makeCoalescedLightBar(activity, LightType.WHITE, whiteTxt, wPrefix, pendingWhite, SHARED_IO, null);
        irTxt = UiKit.makeInfoText(activity, irPrefix + "0");
        irBar = UiKit.makeCoalescedLightBar(activity, LightType.INFRARED, irTxt, irPrefix, pendingIr, SHARED_IO, null);
        ledCard.addView(whiteTxt);
        ledCard.addView(whiteBar);
        ledCard.addView(irTxt);
        ledCard.addView(irBar);
        body.addView(ledCard);

        btnPulse.setOnClickListener(v -> {
            setOutput(DemoI18n.t("正在异步点动继电器 1 秒...", "Async relay pulse (1s) running..."));
            SuntekFaceDevice.getInstance().pulseRelayAsync(1000L, new Callbacks.RelayPulseCallback() {
                @Override public void onSuccess() {
                    runBg(() -> setOutput(DemoI18n.t("✅ 异步点动 1s 完成并复位，RELAY=", "✅ Async 1s pulse done & restored, RELAY=")
                            + SuntekFaceDevice.getInstance().readGpio(GpioPin.RELAY)));
                }
                @Override public void onError(Throwable e) {
                    setOutput(DemoI18n.t("❌ 异步点动失败: ", "❌ Async pulse failed: ") + e.getMessage());
                }
            });
        });
        btnRead.setOnClickListener(v -> runBg(() -> setOutput(
                DemoI18n.t("当前 RELAY(20) 电平=", "Current RELAY(20) state=") + SuntekFaceDevice.getInstance().readGpio(GpioPin.RELAY))));
        btnHigh.setOnClickListener(v -> setRelayState(GpioState.HIGH));
        btnLow.setOnClickListener(v -> setRelayState(GpioState.LOW));
        btnRed.setOnClickListener(v -> toggleBinaryLed(LightType.RED, DemoI18n.t("红灯(pin=15)", "Red LED(pin=15)")));
        btnGreen.setOnClickListener(v -> toggleBinaryLed(LightType.GREEN, DemoI18n.t("绿灯(pin=16)", "Green LED(pin=16)")));
        btnAllOff.setOnClickListener(v -> runBg(() -> {
            SuntekFaceDevice dev = SuntekFaceDevice.getInstance();
            for (LightType lt : LightType.values()) if (dev.isLightSupported(lt)) dev.setLightBrightness(lt, 0);
            postUi(() -> {
                whiteBar.setProgress(0);
                irBar.setProgress(0);
                whiteTxt.setText(wPrefix + "0");
                irTxt.setText(irPrefix + "0");
            });
            setOutput(DemoI18n.t("✅ 已关闭全部支持灯光通道", "✅ All supported LED channels turned off"));
        }));

        refreshFillLights();
    }

    private void setRelayState(final GpioState state) {
        runBg(() -> {
            SuntekFaceDevice dev = SuntekFaceDevice.getInstance();
            boolean ok = dev.writeGpio(GpioPin.RELAY, state);
            setOutput(DemoI18n.t("继电器置 ", "Relay ") + state + ": " + ok
                    + DemoI18n.t(" (读回=", " (read=") + dev.readGpio(GpioPin.RELAY) + ")");
        });
    }

    private void toggleBinaryLed(final LightType light, final String label) {
        runBg(() -> {
            SuntekFaceDevice dev = SuntekFaceDevice.getInstance();
            int next = (dev.getLightBrightness(light) > 0) ? 0 : 255;
            dev.setLightBrightness(light, next);
            setOutput(label + DemoI18n.t(" -> 读回=", " -> readback=") + dev.getLightBrightness(light));
        });
    }

    void refreshFillLights() {
        runBg(() -> {
            if (!SuntekFaceDevice.isAvailable()) return;
            SuntekFaceDevice dev = SuntekFaceDevice.getInstance();
            final int w = dev.isLightSupported(LightType.WHITE) ? dev.getLightBrightness(LightType.WHITE) : 0;
            final int ir = dev.isLightSupported(LightType.INFRARED) ? dev.getLightBrightness(LightType.INFRARED) : 0;
            postUi(() -> {
                whiteBar.setProgress(Math.max(0, Math.min(255, w)));
                irBar.setProgress(Math.max(0, Math.min(255, ir)));
                whiteTxt.setText(DemoI18n.t("白光补光 PWM (pin=18): ", "White Fill PWM (pin=18): ") + w);
                irTxt.setText(DemoI18n.t("红外补光 PWM (pin=19): ", "IR Fill PWM (pin=19): ") + ir);
            });
        });
    }
}
