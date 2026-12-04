package com.suntek.face.demo;

import android.app.Activity;
import android.os.RemoteException;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

import com.suntek.face.sdk.Callbacks;
import com.suntek.face.sdk.GpioPin;
import com.suntek.face.sdk.GpioState;
import com.suntek.face.sdk.LightType;
import com.suntek.face.sdk.SuntekFaceDevice;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Module 4: Door relay RELAY(20) and 4-channel indicator / PWM fill LEDs control panel.
 */
final class RelayLightPanel {
    private final Activity activity;
    private final LinearLayout rootView;
    private final TextView outView;
    private final SeekBar whiteBar;
    private final SeekBar irBar;
    private final TextView whiteTxt;
    private final TextView irTxt;

    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "RelayLightWorker");
        t.setDaemon(true);
        return t;
    });
    private final AtomicInteger pendingWhite = new AtomicInteger(-1);
    private final AtomicInteger pendingIr = new AtomicInteger(-1);
    private volatile boolean destroyed = false;

    RelayLightPanel(Activity activity) {
        this.activity = activity;

        rootView = new LinearLayout(activity);
        rootView.setOrientation(LinearLayout.VERTICAL);

        final String readyText = DemoI18n.t("等待门禁或灯光操作...", "Ready for relay & LED control...");
        UiKit.PinnedOutputCard pinnedOut = UiKit.makePinnedOutputCard(
                activity,
                DemoI18n.t("门禁与灯控回执（置顶）", "Relay & LED Output (Pinned)"),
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

        // Card 1: Relay control
        LinearLayout relayCard = UiKit.makeCard(activity);
        relayCard.addView(UiKit.makeSectionHeader(
                activity,
                DemoI18n.t("门禁继电器控制 RELAY(20)", "Door Relay Control RELAY(20)"),
                DemoI18n.t(
                        "控制主板干接点继电器开关门动作。推荐业务侧使用 pulseRelayAsync(ms, callback) 异步点动，不阻塞主线程并自动延时复位。",
                        "Controls the dry-contact door relay. Prefer pulseRelayAsync(ms, callback) in apps for non-blocking auto-reset door unlocking.")));

        LinearLayout rRow1 = UiKit.makeRow(activity);
        Button btnPulse = UiKit.makeButton(activity, DemoI18n.t("异步点动 1s", "Async Pulse 1s"), UiKit.ACCENT_BLUE, 1.2f);
        Button btnReadRelay = UiKit.makeButton(activity, DemoI18n.t("读取继电器电平", "Read Relay State"), UiKit.ACCENT_TEAL, 1f);
        rRow1.addView(btnPulse);
        rRow1.addView(btnReadRelay);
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
        ledCard.addView(UiKit.makeSectionHeader(
                activity,
                DemoI18n.t("四路指示灯与补光灯控制", "4-Ch Indicator & Fill LEDs"),
                DemoI18n.t(
                        "红灯(pin 15)/绿灯(pin 16)为 GPIO 开关回读(0/255)；白光(pin 18)/红外(pin 19)支持 PWM 0~255 亮度调节，滑条采用合并防抖下发。",
                        "Red(pin 15)/Green(pin 16) are binary indicator LEDs (0/255); White(pin 18)/IR(pin 19) support 0~255 PWM with coalesced SeekBar updates.")));

        LinearLayout lRow = UiKit.makeRow(activity);
        Button btnRed = UiKit.makeButton(activity, DemoI18n.t("红灯切换", "Toggle Red"), UiKit.BTN_NEUTRAL, 1f);
        Button btnGreen = UiKit.makeButton(activity, DemoI18n.t("绿灯切换", "Toggle Green"), UiKit.BTN_NEUTRAL, 1f);
        Button btnAllOff = UiKit.makeButton(activity, DemoI18n.t("全灯熄灭", "All Off"), UiKit.BTN_NEUTRAL, 1f);
        lRow.addView(btnRed);
        lRow.addView(btnGreen);
        lRow.addView(btnAllOff);
        ledCard.addView(lRow);

        whiteTxt = UiKit.makeInfoText(activity, DemoI18n.t("白光补光 PWM (pin=18): 0", "White Fill PWM (pin=18): 0"));
        whiteBar = makeLightBar(LightType.WHITE, whiteTxt,
                DemoI18n.t("白光补光 PWM (pin=18): ", "White Fill PWM (pin=18): "));
        irTxt = UiKit.makeInfoText(activity, DemoI18n.t("红外补光 PWM (pin=19): 0", "IR Fill PWM (pin=19): 0"));
        irBar = makeLightBar(LightType.INFRARED, irTxt,
                DemoI18n.t("红外补光 PWM (pin=19): ", "IR Fill PWM (pin=19): "));
        ledCard.addView(whiteTxt);
        ledCard.addView(whiteBar);
        ledCard.addView(irTxt);
        ledCard.addView(irBar);
        body.addView(ledCard);

        btnPulse.setOnClickListener(v -> {
            setOutput(DemoI18n.t("正在异步点动继电器 1 秒...", "Async relay pulse (1s) running..."));
            SuntekFaceDevice.getInstance().pulseRelayAsync(1000L, new Callbacks.RelayPulseCallback() {
                @Override
                public void onSuccess() {
                    runBg(() -> setOutput(DemoI18n.t("✅ 异步点动 1s 完成并复位，RELAY=",
                            "✅ Async 1s pulse done & restored, RELAY=")
                            + SuntekFaceDevice.getInstance().readGpio(GpioPin.RELAY)));
                }

                @Override
                public void onError(Throwable error) {
                    setOutput(DemoI18n.t("❌ 异步点动失败: ", "❌ Async pulse failed: ") + error.getMessage());
                }
            });
        });
        btnReadRelay.setOnClickListener(v -> runBg(() ->
                setOutput(DemoI18n.t("当前 RELAY(20) 电平=", "Current RELAY(20) state=")
                        + SuntekFaceDevice.getInstance().readGpio(GpioPin.RELAY))));
        btnHigh.setOnClickListener(v -> runBg(() -> {
            boolean ok = SuntekFaceDevice.getInstance().writeGpio(GpioPin.RELAY, GpioState.HIGH);
            setOutput(DemoI18n.t("继电器置 HIGH: ", "Relay HIGH: ") + ok
                    + DemoI18n.t(" (读回=", " (read=")
                    + SuntekFaceDevice.getInstance().readGpio(GpioPin.RELAY) + ")");
        }));
        btnLow.setOnClickListener(v -> runBg(() -> {
            boolean ok = SuntekFaceDevice.getInstance().writeGpio(GpioPin.RELAY, GpioState.LOW);
            setOutput(DemoI18n.t("继电器置 LOW: ", "Relay LOW: ") + ok
                    + DemoI18n.t(" (读回=", " (read=")
                    + SuntekFaceDevice.getInstance().readGpio(GpioPin.RELAY) + ")");
        }));

        btnRed.setOnClickListener(v -> runBg(() -> {
            SuntekFaceDevice dev = SuntekFaceDevice.getInstance();
            int cur = dev.getLightBrightness(LightType.RED);
            int target = (cur > 0) ? 0 : 255;
            dev.setLightBrightness(LightType.RED, target);
            setOutput(DemoI18n.t("红灯(pin=15) -> 读回=", "Red LED(pin=15) -> readback=")
                    + dev.getLightBrightness(LightType.RED));
        }));
        btnGreen.setOnClickListener(v -> runBg(() -> {
            SuntekFaceDevice dev = SuntekFaceDevice.getInstance();
            int cur = dev.getLightBrightness(LightType.GREEN);
            int target = (cur > 0) ? 0 : 255;
            dev.setLightBrightness(LightType.GREEN, target);
            setOutput(DemoI18n.t("绿灯(pin=16) -> 读回=", "Green LED(pin=16) -> readback=")
                    + dev.getLightBrightness(LightType.GREEN));
        }));
        btnAllOff.setOnClickListener(v -> runBg(() -> {
            SuntekFaceDevice dev = SuntekFaceDevice.getInstance();
            for (LightType lt : LightType.values()) {
                if (dev.isLightSupported(lt)) {
                    dev.setLightBrightness(lt, 0);
                }
            }
            activity.runOnUiThread(() -> {
                if (!destroyed) {
                    whiteBar.setProgress(0);
                    irBar.setProgress(0);
                    whiteTxt.setText(DemoI18n.t("白光补光 PWM (pin=18): 0", "White Fill PWM (pin=18): 0"));
                    irTxt.setText(DemoI18n.t("红外补光 PWM (pin=19): 0", "IR Fill PWM (pin=19): 0"));
                }
            });
            setOutput(DemoI18n.t("✅ 已关闭全部支持灯光通道", "✅ All supported LED channels turned off"));
        }));

        refreshFillLights();
    }

    View getView() {
        return rootView;
    }

    void onDestroy() {
        destroyed = true;
        worker.shutdownNow();
    }

    void refreshFillLights() {
        runBg(() -> {
            if (!SuntekFaceDevice.isAvailable()) return;
            SuntekFaceDevice dev = SuntekFaceDevice.getInstance();
            final int w = dev.isLightSupported(LightType.WHITE) ? dev.getLightBrightness(LightType.WHITE) : 0;
            final int ir = dev.isLightSupported(LightType.INFRARED) ? dev.getLightBrightness(LightType.INFRARED) : 0;
            activity.runOnUiThread(() -> {
                if (!destroyed) {
                    whiteBar.setProgress(Math.max(0, Math.min(255, w)));
                    irBar.setProgress(Math.max(0, Math.min(255, ir)));
                    whiteTxt.setText(DemoI18n.t("白光补光 PWM (pin=18): ", "White Fill PWM (pin=18): ") + w);
                    irTxt.setText(DemoI18n.t("红外补光 PWM (pin=19): ", "IR Fill PWM (pin=19): ") + ir);
                }
            });
        });
    }

    private SeekBar makeLightBar(final LightType light, final TextView label, final String prefix) {
        SeekBar bar = new SeekBar(activity);
        bar.setMax(255);
        bar.setPadding(UiKit.dp(activity, 6), UiKit.dp(activity, 6), UiKit.dp(activity, 6), UiKit.dp(activity, 10));
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                label.setText(prefix + progress);
                if (fromUser) {
                    scheduleLightCoalesced(light, progress);
                }
            }

            @Override public void onStartTrackingTouch(SeekBar seekBar) {}

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
                scheduleLightCoalesced(light, seekBar.getProgress());
            }
        });
        return bar;
    }

    private void scheduleLightCoalesced(final LightType light, int brightness) {
        if (destroyed) {
            return;
        }
        final AtomicInteger slot = (light == LightType.WHITE) ? pendingWhite : pendingIr;
        slot.set(brightness);
        runBg(() -> {
            int val = slot.getAndSet(-1);
            if (val >= 0 && !destroyed) {
                SuntekFaceDevice.getInstance().setLightBrightness(light, val);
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
