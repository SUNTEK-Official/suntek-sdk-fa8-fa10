package com.suntek.face.demo;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.SurfaceTexture;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CaptureRequest;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.RemoteException;
import android.os.SystemClock;
import android.util.Log;
import android.util.Size;
import android.view.Gravity;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

import com.suntek.face.sdk.LightType;
import com.suntek.face.sdk.SuntekFaceDevice;

import java.util.Collections;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Module 2: Concurrent RGB + IR dual-camera preview, rotation/mirror matrix calibration,
 * and coalesced fill-light adjustment panel.
 */
final class DualCameraPanel {
    private static final String TAG = "FACE_CAM_DEMO";

    private static final int[][] RES_PRESETS = {
            {1920, 1080},
            {1280, 960},
            {1280, 720},
            {640, 480}
    };

    private final Activity activity;
    private final Runnable cameraPermissionRequester;
    private final ScrollView scrollRoot;
    private final CameraSlot rgbSlot;
    private final CameraSlot irSlot;
    private final Button[] resButtons = new Button[RES_PRESETS.length];
    private final Handler uiHandler = new Handler(Looper.getMainLooper());
    private Runnable pendingResRestart;
    private volatile int targetWidth = 1920;
    private volatile int targetHeight = 1080;
    private final Object bgLock = new Object();
    private volatile HandlerThread bgThread;
    private volatile Handler bgHandler;
    private SeekBar seekWhite;
    private SeekBar seekIr;
    private TextView whiteValLabel;
    private TextView irValLabel;

    private final ExecutorService lightExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "CamLightWorker");
        t.setDaemon(true);
        return t;
    });
    private final AtomicInteger pendingWhite = new AtomicInteger(-1);
    private final AtomicInteger pendingIr = new AtomicInteger(-1);
    private volatile boolean destroyed = false;

    DualCameraPanel(Activity activity, Runnable cameraPermissionRequester) {
        this.activity = activity;
        this.cameraPermissionRequester = cameraPermissionRequester;
        scrollRoot = new ScrollView(activity);

        LinearLayout body = new LinearLayout(activity);
        body.setOrientation(LinearLayout.VERTICAL);
        scrollRoot.addView(body);

        SuntekFaceDevice sdkDev = SuntekFaceDevice.getInstance();
        int defaultRot = normalizeRotation(sdkDev.getCameraAiRotation());
        boolean defaultMirror = sdkDev.isCameraMirrorEnabled();

        LinearLayout topCard = UiKit.makeCard(activity);
        topCard.addView(UiKit.makeSectionHeader(
                activity,
                DemoI18n.t("双摄同步预览与分辨率切换", "Dual-Camera Preview & Resolution"),
                DemoI18n.t(
                        "支持 RGB(Cam 0) + 红外(Cam 1) 同步 1920×1080（竖屏旋转后即 1080×1920）满分辨率输出与实时帧率统计，支持一键切换传感器分辨率并安全重建会话。",
                        "Concurrent RGB(Cam 0) + IR(Cam 1) preview up to 1920×1080 (1080×1920 rotated portrait) with live FPS readout and 1-tap safe session resolution switching.")));
        topCard.addView(UiKit.makeInfoText(activity, String.format(Locale.US,
                DemoI18n.t(
                        "系统提示属性：camera_ai_rotation=%d° | camera_mirror=%s（可在下方独立微调验证）",
                        "System hint props: camera_ai_rotation=%d° | camera_mirror=%s (adjust independently below)"),
                defaultRot, defaultMirror)));

        LinearLayout resRow = UiKit.makeRow(activity);
        for (int i = 0; i < RES_PRESETS.length; i++) {
            final int w = RES_PRESETS[i][0];
            final int h = RES_PRESETS[i][1];
            Button rb = UiKit.makeButton(activity, w + "×" + h, UiKit.BTN_NEUTRAL, 1.0f);
            rb.setTextSize(11.5f);
            rb.setSingleLine(true);
            rb.setOnClickListener(v -> switchResolution(w, h));
            resButtons[i] = rb;
            resRow.addView(rb);
        }
        updateResolutionHighlights();
        topCard.addView(resRow);

        LinearLayout topRow = UiKit.makeRow(activity);
        Button btnStartAll = UiKit.makeButton(activity, DemoI18n.t("同时开启双摄", "Start Both"), UiKit.ACCENT_BLUE, 1.0f);
        Button btnStopAll = UiKit.makeButton(activity, DemoI18n.t("全部停止", "Stop Both"), UiKit.BTN_NEUTRAL, 1.0f);
        Button btnSyncPreset = UiKit.makeButton(activity, DemoI18n.t("应用默认角度", "Apply Preset"), UiKit.ACCENT_TEAL, 1.0f);
        topRow.addView(btnStartAll);
        topRow.addView(btnStopAll);
        topRow.addView(btnSyncPreset);
        topCard.addView(topRow);
        body.addView(topCard);

        LinearLayout previewRow = new LinearLayout(activity);
        previewRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams prLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        prLp.bottomMargin = UiKit.dp(activity, 10);
        previewRow.setLayoutParams(prLp);

        rgbSlot = new CameraSlot(
                "0",
                DemoI18n.t("RGB 彩色主摄 (Cam 0)", "RGB Main Camera (Cam 0)"),
                DemoI18n.t("人脸识别可见光主视野采集", "Visible-light face capture channel"),
                defaultRot, defaultMirror);
        irSlot = new CameraSlot(
                "1",
                DemoI18n.t("红外活体双目 (Cam 1)", "IR Liveness Camera (Cam 1)"),
                DemoI18n.t("近红外防伪活体检测通道", "Near-IR liveness verification channel"),
                defaultRot, defaultMirror);

        previewRow.addView(rgbSlot.cardView);
        previewRow.addView(irSlot.cardView);
        body.addView(previewRow);

        LinearLayout lightCard = UiKit.makeCard(activity);
        lightCard.addView(UiKit.makeSectionHeader(
                activity,
                DemoI18n.t("视觉补光灯联动调节 (0~255)", "Vision Fill-Light Control (0~255)"),
                DemoI18n.t(
                        "调用 SDK setLightBrightness(LightType, value) 调节白光 (pin=18) 与红外 (pin=19) 亮度，采用合并节流调度避免拖动 SeekBar 阻塞 Binder。",
                        "Controls White (pin=18) and IR (pin=19) LEDs via setLightBrightness(LightType, value) with coalesced worker throttling to prevent Binder blocking.")));

        whiteValLabel = UiKit.makeInfoText(activity, DemoI18n.t("白光补光 (pin=18): 0", "White LED (pin=18): 0"));
        lightCard.addView(whiteValLabel);
        seekWhite = makeLightSeekBar(LightType.WHITE, whiteValLabel,
                DemoI18n.t("白光补光 (pin=18): ", "White LED (pin=18): "));
        lightCard.addView(seekWhite);

        irValLabel = UiKit.makeInfoText(activity, DemoI18n.t("红外补光 (pin=19): 0", "Infrared LED (pin=19): 0"));
        lightCard.addView(irValLabel);
        seekIr = makeLightSeekBar(LightType.INFRARED, irValLabel,
                DemoI18n.t("红外补光 (pin=19): ", "Infrared LED (pin=19): "));
        lightCard.addView(seekIr);

        LinearLayout lightRow = UiKit.makeRow(activity);
        Button btnLightsOff = UiKit.makeButton(activity, DemoI18n.t("全部熄灭", "All Off"), UiKit.BTN_NEUTRAL, 1.0f);
        Button btnLightsMid = UiKit.makeButton(activity, DemoI18n.t("双灯 50% (128)", "Both 50% (128)"), UiKit.ACCENT_GREEN, 1.0f);
        lightRow.addView(btnLightsOff);
        lightRow.addView(btnLightsMid);
        lightCard.addView(lightRow);
        body.addView(lightCard);

        btnStartAll.setOnClickListener(v -> startBoth());
        btnStopAll.setOnClickListener(v -> stopBoth());
        btnSyncPreset.setOnClickListener(v -> {
            rgbSlot.setTransform(defaultRot, defaultMirror, false);
            irSlot.setTransform(defaultRot, defaultMirror, false);
        });
        btnLightsOff.setOnClickListener(v -> setBothLights(0, 0));
        btnLightsMid.setOnClickListener(v -> setBothLights(128, 128));

        refreshFillLightState();
    }

    View getView() {
        return scrollRoot;
    }

    void startBoth() {
        if (destroyed) {
            return;
        }
        if (!hasCameraPermission()) {
            String permMsg = DemoI18n.t("等待授予相机权限...", "Waiting for CAMERA permission...");
            rgbSlot.setStatus(permMsg);
            irSlot.setStatus(permMsg);
            if (cameraPermissionRequester != null) {
                cameraPermissionRequester.run();
            }
            return;
        }
        ensureBgThread();
        rgbSlot.start();
        irSlot.start();
    }

    void stopBoth() {
        rgbSlot.stop();
        irSlot.stop();
    }

    void onDestroy() {
        destroyed = true;
        if (pendingResRestart != null) {
            uiHandler.removeCallbacks(pendingResRestart);
            pendingResRestart = null;
        }
        stopBoth();
        lightExecutor.shutdownNow();
        // Give any late in-flight onOpened callback up to 250ms to fire and immediately close before quitting Looper
        long waitEnd = System.currentTimeMillis() + 250L;
        while (hasOpeningInFlight() && System.currentTimeMillis() < waitEnd) {
            try {
                Thread.sleep(20);
            } catch (InterruptedException ignored) {
                break;
            }
        }
        HandlerThread toQuit;
        synchronized (bgLock) {
            toQuit = bgThread;
            bgThread = null;
            bgHandler = null;
        }
        if (toQuit != null) {
            toQuit.quitSafely();
            try {
                toQuit.join(400);
            } catch (InterruptedException ignored) {
            }
        }
    }

    private boolean hasOpeningInFlight() {
        synchronized (rgbSlot.slotLock) {
            if (rgbSlot.pendingCallbacks > 0) {
                return true;
            }
        }
        synchronized (irSlot.slotLock) {
            return irSlot.pendingCallbacks > 0;
        }
    }

    private boolean hasCameraPermission() {
        return activity.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED;
    }

    private void ensureBgThread() {
        synchronized (bgLock) {
            if (bgThread == null && !destroyed) {
                bgThread = new HandlerThread("DualCamBg");
                bgThread.start();
                bgHandler = new Handler(bgThread.getLooper());
            }
        }
    }

    private SeekBar makeLightSeekBar(final LightType light, final TextView label, final String prefix) {
        SeekBar bar = new SeekBar(activity);
        bar.setMax(255);
        bar.setPadding(UiKit.dp(activity, 6), UiKit.dp(activity, 8), UiKit.dp(activity, 6), UiKit.dp(activity, 10));
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                label.setText(prefix + progress);
                if (fromUser) {
                    scheduleCoalescedLight(light, progress);
                }
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
                scheduleCoalescedLight(light, seekBar.getProgress());
            }
        });
        return bar;
    }

    private void setBothLights(int white, int ir) {
        seekWhite.setProgress(white);
        seekIr.setProgress(ir);
        whiteValLabel.setText(DemoI18n.t("白光补光 (pin=18): ", "White LED (pin=18): ") + white);
        irValLabel.setText(DemoI18n.t("红外补光 (pin=19): ", "Infrared LED (pin=19): ") + ir);
        scheduleCoalescedLight(LightType.WHITE, white);
        scheduleCoalescedLight(LightType.INFRARED, ir);
    }

    private void scheduleCoalescedLight(final LightType light, final int value) {
        if (destroyed) {
            return;
        }
        final AtomicInteger slot = (light == LightType.WHITE) ? pendingWhite : pendingIr;
        slot.set(value);
        try {
            lightExecutor.execute(() -> {
                int target = slot.getAndSet(-1);
                if (target < 0 || destroyed) {
                    return;
                }
                try {
                    SuntekFaceDevice.getInstance().setLightBrightness(light, target);
                } catch (RemoteException | RuntimeException e) {
                    Log.w(TAG, "setLightBrightness failed " + light + "=" + target + ": " + e.getMessage());
                }
            });
        } catch (RuntimeException ignored) {
        }
    }

    void refreshFillLightState() {
        try {
            lightExecutor.execute(() -> {
                if (destroyed || !SuntekFaceDevice.isAvailable()) {
                    return;
                }
                try {
                    SuntekFaceDevice dev = SuntekFaceDevice.getInstance();
                    final int w = dev.isLightSupported(LightType.WHITE) ? dev.getLightBrightness(LightType.WHITE) : 0;
                    final int ir = dev.isLightSupported(LightType.INFRARED) ? dev.getLightBrightness(LightType.INFRARED) : 0;
                    activity.runOnUiThread(() -> {
                        if (!destroyed) {
                            seekWhite.setProgress(Math.max(0, Math.min(255, w)));
                            seekIr.setProgress(Math.max(0, Math.min(255, ir)));
                            whiteValLabel.setText(DemoI18n.t("白光补光 (pin=18): ", "White LED (pin=18): ") + w);
                            irValLabel.setText(DemoI18n.t("红外补光 (pin=19): ", "Infrared LED (pin=19): ") + ir);
                        }
                    });
                } catch (RemoteException ignored) {
                }
            });
        } catch (RuntimeException ignored) {
        }
    }

    private void updateResolutionHighlights() {
        for (int i = 0; i < RES_PRESETS.length; i++) {
            boolean active = RES_PRESETS[i][0] == targetWidth && RES_PRESETS[i][1] == targetHeight;
            UiKit.setButtonBg(resButtons[i], active ? UiKit.ACCENT_BLUE : UiKit.BTN_NEUTRAL);
        }
    }

    private void switchResolution(int width, int height) {
        if (destroyed) {
            return;
        }
        if (targetWidth == width && targetHeight == height) {
            return;
        }
        targetWidth = width;
        targetHeight = height;
        updateResolutionHighlights();

        if (pendingResRestart != null) {
            uiHandler.removeCallbacks(pendingResRestart);
            pendingResRestart = null;
        }
        final boolean restartRgb = rgbSlot.isActiveNow();
        final boolean restartIr = irSlot.isActiveNow();
        if (restartRgb) rgbSlot.stop();
        if (restartIr) irSlot.stop();
        if (restartRgb || restartIr) {
            pendingResRestart = () -> {
                if (destroyed) return;
                ensureBgThread();
                if (restartRgb) rgbSlot.start();
                if (restartIr) irSlot.start();
            };
            uiHandler.postDelayed(pendingResRestart, 120L);
        }
    }

    private static int normalizeRotation(int r) {
        return (r == 90 || r == 180 || r == 270) ? r : 0;
    }

    /**
     * Thread-safe Camera2 controller + rotation/mirror transform widget for one sensor channel.
     */
    private final class CameraSlot implements TextureView.SurfaceTextureListener {
        final String cameraId;
        final LinearLayout cardView;
        final TextureView textureView;
        final TextView infoView;
        final TextView transformView;
        final Button r0;
        final Button r90;
        final Button r180;
        final Button r270;
        final Button btnMirror;
        final Button btnFlip;
        final Button btnToggle;

        final Object slotLock = new Object();
        long openGen = 0L;
        boolean wantOpen = false;
        boolean pendingSurfaceOpen = false;
        boolean openingInFlight = false;
        int pendingCallbacks = 0;
        CameraDevice cameraDevice;
        CameraCaptureSession captureSession;
        Surface previewSurface;

        int rotationDeg;
        boolean mirrorH;
        boolean flipV;
        volatile Size previewSize = new Size(1920, 1080);
        int fpsFrames = 0;
        long fpsWindowStartMs = 0L;
        volatile double lastFps = -1.0;

        CameraSlot(String cameraId, String title, String desc, int initialRot, boolean initialMirror) {
            this.cameraId = cameraId;
            this.rotationDeg = initialRot;
            this.mirrorH = initialMirror;
            this.flipV = false;

            cardView = UiKit.makeCard(activity);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.0f);
            lp.leftMargin = UiKit.dp(activity, 3);
            lp.rightMargin = UiKit.dp(activity, 3);
            cardView.setLayoutParams(lp);
            int pad = UiKit.dp(activity, 10);
            cardView.setPadding(pad, pad, pad, pad);

            cardView.addView(UiKit.makeSectionHeader(activity, title, desc));

            textureView = new TextureView(activity);
            textureView.setSurfaceTextureListener(this);
            LinearLayout.LayoutParams tvLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, UiKit.dp(activity, 340));
            tvLp.topMargin = UiKit.dp(activity, 4);
            tvLp.bottomMargin = UiKit.dp(activity, 6);
            textureView.setLayoutParams(tvLp);
            cardView.addView(textureView);

            infoView = UiKit.makeInfoText(activity, DemoI18n.t("未开启", "Stopped"));
            infoView.setTextSize(11.5f);
            cardView.addView(infoView);

            transformView = UiKit.makeInfoText(activity, "");
            transformView.setTextSize(11.5f);
            transformView.setTextColor(UiKit.ACCENT_BLUE);
            cardView.addView(transformView);

            LinearLayout rotRow1 = UiKit.makeRow(activity);
            rotRow1.setGravity(Gravity.CENTER);
            Button btnStep90 = UiKit.makeButton(activity, DemoI18n.t("旋转 +90°", "Rot +90°"), UiKit.ACCENT_TEAL, 1.2f);
            r0 = UiKit.makeButton(activity, "0°", UiKit.BTN_NEUTRAL, 1f);
            r90 = UiKit.makeButton(activity, "90°", UiKit.BTN_NEUTRAL, 1f);
            rotRow1.addView(btnStep90);
            rotRow1.addView(r0);
            rotRow1.addView(r90);
            cardView.addView(rotRow1);

            LinearLayout rotRow2 = UiKit.makeRow(activity);
            rotRow2.setGravity(Gravity.CENTER);
            r180 = UiKit.makeButton(activity, "180°", UiKit.BTN_NEUTRAL, 1f);
            r270 = UiKit.makeButton(activity, "270°", UiKit.BTN_NEUTRAL, 1f);
            rotRow2.addView(r180);
            rotRow2.addView(r270);
            cardView.addView(rotRow2);

            LinearLayout actRow = UiKit.makeRow(activity);
            btnMirror = UiKit.makeButton(activity, DemoI18n.t("镜像", "Mirror"), UiKit.BTN_NEUTRAL, 1f);
            btnFlip = UiKit.makeButton(activity, DemoI18n.t("翻转", "Flip"), UiKit.BTN_NEUTRAL, 1f);
            btnToggle = UiKit.makeButton(activity, DemoI18n.t("开启", "Start"), UiKit.ACCENT_GREEN, 1f);
            actRow.addView(btnMirror);
            actRow.addView(btnFlip);
            actRow.addView(btnToggle);
            cardView.addView(actRow);

            btnStep90.setOnClickListener(v -> setTransform((rotationDeg + 90) % 360, mirrorH, flipV));
            r0.setOnClickListener(v -> setTransform(0, mirrorH, flipV));
            r90.setOnClickListener(v -> setTransform(90, mirrorH, flipV));
            r180.setOnClickListener(v -> setTransform(180, mirrorH, flipV));
            r270.setOnClickListener(v -> setTransform(270, mirrorH, flipV));
            btnMirror.setOnClickListener(v -> setTransform(rotationDeg, !mirrorH, flipV));
            btnFlip.setOnClickListener(v -> setTransform(rotationDeg, mirrorH, !flipV));
            btnToggle.setOnClickListener(v -> {
                boolean active;
                synchronized (slotLock) {
                    active = wantOpen || openingInFlight || cameraDevice != null;
                }
                if (active) {
                    stop();
                } else {
                    start();
                }
            });

            updateTransformLabel();
            updateControlHighlights(false);
        }

        void setTransform(int rot, boolean mirror, boolean flip) {
            this.rotationDeg = rot;
            this.mirrorH = mirror;
            this.flipV = flip;
            updateTransformLabel();
            updateControlHighlights(isActiveNow());
            if (isActiveNow()) {
                infoView.setText(formatLiveStatus(lastFps));
            }
            applyMatrix();
        }

        private String formatLiveStatus(double fps) {
            Size s = previewSize;
            int sw = s.getWidth();
            int sh = s.getHeight();
            String outDims = (rotationDeg % 180 == 90) ? (sh + "×" + sw) : (sw + "×" + sh);
            if (fps >= 0.0) {
                return String.format(Locale.US,
                        DemoI18n.t("✅ %d×%d (输出 %s) | %.1f fps", "✅ %d×%d (Out %s) | %.1f fps"),
                        sw, sh, outDims, fps);
            }
            return String.format(Locale.US,
                    DemoI18n.t("✅ 预览中 %d×%d (输出 %s)", "✅ Live %d×%d (Out %s)"),
                    sw, sh, outDims);
        }

        boolean isActiveNow() {
            synchronized (slotLock) {
                return wantOpen || openingInFlight || cameraDevice != null;
            }
        }

        private void updateTransformLabel() {
            transformView.setText(String.format(Locale.US,
                    DemoI18n.t("旋转=%d° | 水平镜像=%s | 垂直翻转=%s", "Rot=%d° | Mirror=%s | Flip=%s"),
                    rotationDeg, mirrorH, flipV));
        }

        private void updateControlHighlights(final boolean active) {
            if (destroyed) return;
            activity.runOnUiThread(() -> {
                if (destroyed) return;
                UiKit.setButtonBg(r0, rotationDeg == 0 ? UiKit.ACCENT_BLUE : UiKit.BTN_NEUTRAL);
                UiKit.setButtonBg(r90, rotationDeg == 90 ? UiKit.ACCENT_BLUE : UiKit.BTN_NEUTRAL);
                UiKit.setButtonBg(r180, rotationDeg == 180 ? UiKit.ACCENT_BLUE : UiKit.BTN_NEUTRAL);
                UiKit.setButtonBg(r270, rotationDeg == 270 ? UiKit.ACCENT_BLUE : UiKit.BTN_NEUTRAL);
                UiKit.setButtonBg(btnMirror, mirrorH ? UiKit.ACCENT_AMBER : UiKit.BTN_NEUTRAL);
                UiKit.setButtonBg(btnFlip, flipV ? UiKit.ACCENT_AMBER : UiKit.BTN_NEUTRAL);
                btnToggle.setText(active ? DemoI18n.t("停止", "Stop") : DemoI18n.t("开启", "Start"));
                UiKit.setButtonBg(btnToggle, active ? UiKit.BTN_DANGER : UiKit.ACCENT_GREEN);
            });
        }

        void start() {
            if (destroyed) {
                return;
            }
            if (!hasCameraPermission()) {
                setStatus(DemoI18n.t("请先授予相机权限后再点开启", "Grant CAMERA permission first"));
                if (cameraPermissionRequester != null) {
                    cameraPermissionRequester.run();
                }
                return;
            }
            ensureBgThread();
            long myGen = -1L;
            synchronized (slotLock) {
                if (wantOpen && (cameraDevice != null || openingInFlight || pendingSurfaceOpen)) {
                    return;
                }
                fpsFrames = 0;
                fpsWindowStartMs = 0L;
                lastFps = -1.0;
                wantOpen = true;
                if (!textureView.isAvailable()) {
                    pendingSurfaceOpen = true;
                    updateControlHighlights(true);
                    setStatus(DemoI18n.t("等待预览 Surface 就绪...", "Waiting for preview Surface..."));
                    return;
                }
                pendingSurfaceOpen = false;
                openingInFlight = true;
                myGen = ++openGen;
            }
            updateControlHighlights(true);
            openCameraInternal(myGen);
        }

        void stop() {
            CameraCaptureSession sess;
            CameraDevice cam;
            Surface surf;
            synchronized (slotLock) {
                openGen++;
                wantOpen = false;
                pendingSurfaceOpen = false;
                openingInFlight = false;
                sess = captureSession;
                captureSession = null;
                cam = cameraDevice;
                cameraDevice = null;
                surf = previewSurface;
                previewSurface = null;
            }
            closeQuietly(sess, cam, surf);
            fpsFrames = 0;
            fpsWindowStartMs = 0L;
            lastFps = -1.0;
            updateControlHighlights(false);
            setStatus(DemoI18n.t("已停止", "Stopped"));
        }

        private void openCameraInternal(final long myGen) {
            Handler handler = bgHandler;
            if (destroyed || handler == null) {
                abortGen(myGen);
                return;
            }
            CameraManager cm = (CameraManager) activity.getSystemService(Context.CAMERA_SERVICE);
            if (cm == null) {
                abortGen(myGen);
                setStatus(DemoI18n.t("CameraManager 为 null", "CameraManager is null"));
                return;
            }
            try {
                CameraCharacteristics cc = cm.getCameraCharacteristics(cameraId);
                Integer facing = cc.get(CameraCharacteristics.LENS_FACING);
                Integer sensorOrient = cc.get(CameraCharacteristics.SENSOR_ORIENTATION);
                StreamConfigurationMap map = cc.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
                previewSize = choosePreviewSize(map);

                final String charInfo = String.format(Locale.US, "%s | sensor=%d° | %dx%d",
                        UiKit.cameraFacingLabel(facing),
                        sensorOrient != null ? sensorOrient : 0,
                        previewSize.getWidth(), previewSize.getHeight());
                setStatus(DemoI18n.t("打开中: ", "Opening: ") + charInfo);

                synchronized (slotLock) {
                    pendingCallbacks++;
                }
                cm.openCamera(cameraId, new CameraDevice.StateCallback() {
                    @Override
                    public void onOpened(CameraDevice camera) {
                        boolean stale;
                        synchronized (slotLock) {
                            if (pendingCallbacks > 0) pendingCallbacks--;
                            openingInFlight = false;
                            stale = destroyed || !wantOpen || openGen != myGen;
                            if (!stale) {
                                cameraDevice = camera;
                            }
                        }
                        if (stale) {
                            closeQuietly(null, camera, null);
                            return;
                        }
                        createSession(camera, myGen, charInfo);
                    }

                    @Override
                    public void onDisconnected(CameraDevice camera) {
                        synchronized (slotLock) {
                            if (pendingCallbacks > 0) pendingCallbacks--;
                        }
                        releaseMatchingCamera(camera, myGen,
                                DemoI18n.t("Camera " + cameraId + " 已断开", "Camera " + cameraId + " disconnected"));
                    }

                    @Override
                    public void onError(CameraDevice camera, int error) {
                        synchronized (slotLock) {
                            if (pendingCallbacks > 0) pendingCallbacks--;
                        }
                        Log.e(TAG, "Camera " + cameraId + " onError=" + error);
                        releaseMatchingCamera(camera, myGen,
                                DemoI18n.t("❌ Camera " + cameraId + " 错误 code=" + error,
                                        "❌ Camera " + cameraId + " error code=" + error));
                    }
                }, handler);
            } catch (CameraAccessException | SecurityException | IllegalArgumentException e) {
                synchronized (slotLock) {
                    if (pendingCallbacks > 0) pendingCallbacks--;
                }
                Log.e(TAG, "Failed opening Camera " + cameraId, e);
                abortGen(myGen);
                setStatus(DemoI18n.t("❌ 打开失败: ", "❌ Open failed: ") + e.getMessage());
            }
        }

        private void abortGen(long myGen) {
            synchronized (slotLock) {
                if (openGen == myGen) {
                    openingInFlight = false;
                    wantOpen = false;
                    pendingSurfaceOpen = false;
                }
            }
            updateControlHighlights(isActiveNow());
        }

        private void releaseMatchingCamera(CameraDevice camera, long myGen, String msg) {
            CameraCaptureSession sess = null;
            Surface surf = null;
            boolean closedTracked = false;
            synchronized (slotLock) {
                if (openGen == myGen || cameraDevice == camera) {
                    openingInFlight = false;
                    wantOpen = false;
                    sess = captureSession;
                    captureSession = null;
                    if (cameraDevice == camera) {
                        cameraDevice = null;
                    }
                    surf = previewSurface;
                    previewSurface = null;
                    closedTracked = true;
                }
            }
            closeQuietly(sess, camera, surf);
            if (closedTracked) {
                updateControlHighlights(false);
                setStatus(msg);
            }
        }

        @SuppressWarnings("deprecation")
        private void createSession(final CameraDevice camera, final long myGen, final String charInfo) {
            Handler handler = bgHandler;
            SurfaceTexture st = textureView.getSurfaceTexture();
            if (st == null || handler == null || destroyed) {
                releaseMatchingCamera(camera, myGen,
                        DemoI18n.t("预览 Surface 不可用", "Preview Surface unavailable"));
                return;
            }
            Surface surface = null;
            try {
                st.setDefaultBufferSize(previewSize.getWidth(), previewSize.getHeight());
                surface = new Surface(st);
                final CaptureRequest.Builder req = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
                req.addTarget(surface);
                req.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE);

                final Surface ownedSurface = surface;
                synchronized (slotLock) {
                    if (destroyed || !wantOpen || openGen != myGen || cameraDevice != camera) {
                        ownedSurface.release();
                        return;
                    }
                    if (previewSurface != null) {
                        try {
                            previewSurface.release();
                        } catch (RuntimeException ignored) {
                        }
                    }
                    previewSurface = ownedSurface;
                }

                camera.createCaptureSession(Collections.singletonList(ownedSurface),
                        new CameraCaptureSession.StateCallback() {
                            @Override
                            public void onConfigured(CameraCaptureSession session) {
                                boolean stale;
                                synchronized (slotLock) {
                                    stale = destroyed || !wantOpen || openGen != myGen || cameraDevice != camera;
                                    if (!stale) {
                                        captureSession = session;
                                    }
                                }
                                if (stale) {
                                    closeQuietly(session, null, null);
                                    return;
                                }
                                try {
                                    Handler h = bgHandler;
                                    if (h == null || destroyed) {
                                        return;
                                    }
                                    session.setRepeatingRequest(req.build(), null, h);
                                    Log.i(TAG, "Camera " + cameraId + " session configured: " + charInfo);
                                    fpsFrames = 0;
                                    fpsWindowStartMs = SystemClock.uptimeMillis();
                                    lastFps = -1.0;
                                    updateControlHighlights(true);
                                    setStatus(formatLiveStatus(-1.0));
                                    activity.runOnUiThread(() -> applyMatrix());
                                } catch (CameraAccessException | IllegalStateException | IllegalArgumentException e) {
                                    releaseMatchingCamera(camera, myGen,
                                            DemoI18n.t("❌ 预览请求失败: ", "❌ Preview failed: ") + e.getMessage());
                                }
                            }

                            @Override
                            public void onConfigureFailed(CameraCaptureSession session) {
                                Log.e(TAG, "Camera " + cameraId + " onConfigureFailed");
                                closeQuietly(session, null, null);
                                releaseMatchingCamera(camera, myGen,
                                        DemoI18n.t("❌ Camera " + cameraId + " 会话配置失败",
                                                "❌ Camera " + cameraId + " session configure failed"));
                            }
                        }, handler);
            } catch (CameraAccessException | IllegalStateException | IllegalArgumentException
                     | Surface.OutOfResourcesException e) {
                if (surface != null) {
                    try {
                        surface.release();
                    } catch (RuntimeException ignored) {
                    }
                }
                releaseMatchingCamera(camera, myGen,
                        DemoI18n.t("❌ 创建会话异常: ", "❌ Session error: ") + e.getMessage());
            }
        }

        private void closeQuietly(CameraCaptureSession sess, CameraDevice cam, Surface surf) {
            if (sess != null) {
                try {
                    sess.close();
                } catch (Throwable ignored) {
                }
            }
            if (cam != null) {
                try {
                    cam.close();
                } catch (Throwable ignored) {
                }
            }
            if (surf != null) {
                try {
                    surf.release();
                } catch (Throwable ignored) {
                }
            }
        }

        private void applyMatrix() {
            int vw = textureView.getWidth();
            int vh = textureView.getHeight();
            if (vw <= 0 || vh <= 0) {
                return;
            }
            float bufW = previewSize.getWidth();
            float bufH = previewSize.getHeight();
            float cx = vw / 2f;
            float cy = vh / 2f;

            Matrix matrix = new Matrix();
            matrix.postScale(bufW / vw, bufH / vh, cx, cy);
            matrix.postRotate(rotationDeg, cx, cy);
            float rotW = (rotationDeg % 180 == 90) ? bufH : bufW;
            float rotH = (rotationDeg % 180 == 90) ? bufW : bufH;
            float fitScale = Math.min(vw / rotW, vh / rotH);
            matrix.postScale(
                    fitScale * (mirrorH ? -1f : 1f),
                    fitScale * (flipV ? -1f : 1f),
                    cx, cy);
            textureView.setTransform(matrix);
        }

        private Size choosePreviewSize(StreamConfigurationMap map) {
            int reqW = targetWidth;
            int reqH = targetHeight;
            if (map == null) {
                return new Size(reqW, reqH);
            }
            Size[] sizes = map.getOutputSizes(SurfaceTexture.class);
            if (sizes == null || sizes.length == 0) {
                return new Size(reqW, reqH);
            }
            for (Size s : sizes) {
                if (s.getWidth() == reqW && s.getHeight() == reqH) {
                    return s;
                }
            }
            Size best = sizes[0];
            long targetArea = (long) reqW * reqH;
            long bestDiff = Long.MAX_VALUE;
            for (Size s : sizes) {
                long diff = Math.abs((long) s.getWidth() * s.getHeight() - targetArea);
                if (diff < bestDiff) {
                    best = s;
                    bestDiff = diff;
                }
            }
            return best;
        }

        private void setStatus(final String text) {
            if (destroyed) {
                return;
            }
            activity.runOnUiThread(() -> {
                if (!destroyed) {
                    infoView.setText(text);
                }
            });
        }

        @Override
        public void onSurfaceTextureAvailable(SurfaceTexture surface, int width, int height) {
            applyMatrix();
            long myGen = -1L;
            synchronized (slotLock) {
                if (!destroyed && wantOpen && pendingSurfaceOpen && cameraDevice == null && !openingInFlight) {
                    pendingSurfaceOpen = false;
                    openingInFlight = true;
                    myGen = ++openGen;
                }
            }
            if (myGen > 0L) {
                openCameraInternal(myGen);
            }
        }

        @Override
        public void onSurfaceTextureSizeChanged(SurfaceTexture surface, int width, int height) {
            applyMatrix();
        }

        @Override
        public boolean onSurfaceTextureDestroyed(SurfaceTexture surface) {
            stop();
            return true;
        }

        @Override
        public void onSurfaceTextureUpdated(SurfaceTexture surface) {
            if (destroyed || !isActiveNow()) {
                return;
            }
            fpsFrames++;
            long now = SystemClock.uptimeMillis();
            if (fpsWindowStartMs == 0L) {
                fpsWindowStartMs = now;
                return;
            }
            long elapsed = now - fpsWindowStartMs;
            if (elapsed >= 2000L) {
                double fps = (fpsFrames * 1000.0) / elapsed;
                lastFps = fps;
                fpsFrames = 0;
                fpsWindowStartMs = now;
                infoView.setText(formatLiveStatus(fps));
            }
        }
    }
}
