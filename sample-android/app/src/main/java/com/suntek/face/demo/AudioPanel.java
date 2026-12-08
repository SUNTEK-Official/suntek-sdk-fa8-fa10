package com.suntek.face.demo;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.pm.PackageManager;
import android.media.AudioAttributes;
import android.media.AudioDeviceInfo;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioRecord;
import android.media.AudioTrack;
import android.media.MediaRecorder;
import android.media.audiofx.AcousticEchoCanceler;
import android.media.audiofx.NoiseSuppressor;
import android.os.Build;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Module 3: Audio & intercom test panel (pinned status output, off-UI-thread routing/probe,
 * volume sliders, AEC/NS probe, MODE_STREAM 1kHz tone, 3s record-playback, live loopback).
 */
final class AudioPanel {
    private static final int SAMPLE_RATE = 16000;

    private final Activity activity;
    private final Runnable recordPermissionRequester;
    private final AudioManager audioManager;
    private final LinearLayout rootView;
    private final TextView statusView;
    private final Button btnModeNormal;
    private final Button btnModeComm;
    private final Button btnSpeaker;
    private final Button btnLoopback;
    private final List<SliderBinding> sliderBindings = new ArrayList<>();

    private final ExecutorService routeExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "AudioRouteWorker");
        t.setDaemon(true);
        return t;
    });

    private final AtomicBoolean workerBusy = new AtomicBoolean(false);
    private final AtomicBoolean cancelTask = new AtomicBoolean(false);
    private final AtomicBoolean loopbackRunning = new AtomicBoolean(false);
    private volatile Thread activeAudioThread;
    private volatile boolean aecAvailable = false;
    private volatile boolean nsAvailable = false;
    private volatile boolean destroyed = false;

    private boolean routeSaved = false;
    private int savedMode = AudioManager.MODE_NORMAL;
    private boolean savedSpeakerLegacy = false;

    private static final class SliderBinding {
        final int streamType;
        final String title;
        final TextView label;
        final SeekBar bar;
        volatile int max = 1;

        SliderBinding(int streamType, String title, TextView label, SeekBar bar) {
            this.streamType = streamType;
            this.title = title;
            this.label = label;
            this.bar = bar;
        }
    }

    AudioPanel(Activity activity, Runnable recordPermissionRequester) {
        this.activity = activity;
        this.recordPermissionRequester = recordPermissionRequester;
        this.audioManager = (AudioManager) activity.getSystemService(Context.AUDIO_SERVICE);

        rootView = new LinearLayout(activity);
        rootView.setOrientation(LinearLayout.VERTICAL);

        UiKit.PinnedOutputCard pinnedOut = UiKit.makePinnedOutputCard(
                activity,
                DemoI18n.t("音频 / 对讲状态与遥测（置顶）", "Audio & Intercom Telemetry (Pinned)"),
                DemoI18n.t("重置", "Reset"),
                v -> runRouteTask(() -> setStatus(formatHardwareStatus(aecAvailable, nsAvailable))));
        statusView = pinnedOut.outputView;
        statusView.setText(DemoI18n.t("正在检测音频硬件能力...", "Probing audio hardware capabilities..."));
        rootView.addView(pinnedOut.root);

        ScrollView scrollRoot = new ScrollView(activity);
        scrollRoot.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1.0f));
        LinearLayout body = new LinearLayout(activity);
        body.setOrientation(LinearLayout.VERTICAL);
        scrollRoot.addView(body);
        rootView.addView(scrollRoot);

        LinearLayout capCard = UiKit.makeCard(activity);
        capCard.addView(UiKit.makeSectionHeader(
                activity,
                DemoI18n.t("声学能力与通话路由切换", "Acoustics & Audio Route Control"),
                DemoI18n.t(
                        "在后台线程切换普通媒体 / 通话对讲音频路由（API 31+ 自动适配 setCommunicationDevice），避免阻塞 UI 主线程；切出页签或离开页面自动还原系统基线。",
                        "Switches media vs. communication routing off the UI thread (API 31+ setCommunicationDevice), automatically restoring baseline when leaving tab or page.")));

        LinearLayout modeRow = UiKit.makeRow(activity);
        btnModeNormal = UiKit.makeButton(activity, DemoI18n.t("媒体模式", "Media Mode"), UiKit.BTN_NEUTRAL, 1f);
        btnModeComm = UiKit.makeButton(activity, DemoI18n.t("对讲模式", "Intercom Mode"), UiKit.ACCENT_TEAL, 1.1f);
        btnSpeaker = UiKit.makeButton(activity, DemoI18n.t("切换扬声器", "Toggle Speaker"), UiKit.BTN_NEUTRAL, 1f);
        modeRow.addView(btnModeNormal);
        modeRow.addView(btnModeComm);
        modeRow.addView(btnSpeaker);
        capCard.addView(modeRow);
        body.addView(capCard);

        LinearLayout volCard = UiKit.makeCard(activity);
        volCard.addView(UiKit.makeSectionHeader(
                activity,
                DemoI18n.t("各通道音量实时调节 (AudioManager)", "Stream Volume Controls (AudioManager)"),
                DemoI18n.t(
                        "通过 Android 原生 AudioManager 调节媒体、通话对讲和提示音量；若系统处于勿扰模式会自动捕获 SecurityException。",
                        "Adjusts media, voice call, and alarm volumes via native AudioManager with Do-Not-Disturb SecurityException guards.")));
        addStreamSlider(volCard, AudioManager.STREAM_MUSIC, DemoI18n.t("媒体音量 (STREAM_MUSIC)", "Media (STREAM_MUSIC)"));
        addStreamSlider(volCard, AudioManager.STREAM_VOICE_CALL, DemoI18n.t("对讲音量 (STREAM_VOICE_CALL)", "Voice (STREAM_VOICE_CALL)"));
        addStreamSlider(volCard, AudioManager.STREAM_ALARM, DemoI18n.t("提示音量 (STREAM_ALARM)", "Alarm (STREAM_ALARM)"));
        body.addView(volCard);

        LinearLayout actionCard = UiKit.makeCard(activity);
        actionCard.addView(UiKit.makeSectionHeader(
                activity,
                DemoI18n.t("扬声器与麦克风闭环测试", "Speaker & Mic Loopback Tests"),
                DemoI18n.t(
                        "采用 AudioTrack MODE_STREAM 稳定流式输出：1kHz 正弦音测扬声器；3秒录音自动回放测拾音与峰值 dBFS；实时环回实时刷新音量电平与转发字节。",
                        "Uses AudioTrack MODE_STREAM: 1kHz tone verifies speaker; 3s record & playback reports peak dBFS; live loopback shows real-time dBFS & forwarded KB.")));

        LinearLayout row1 = UiKit.makeRow(activity);
        Button btnTone = UiKit.makeButton(activity, DemoI18n.t("播放 1kHz 测试音", "Play 1kHz Tone"), UiKit.ACCENT_BLUE, 1f);
        Button btnRecPlay = UiKit.makeButton(activity, DemoI18n.t("录音 3秒并回放", "Record 3s & Play"), UiKit.ACCENT_GREEN, 1f);
        row1.addView(btnTone);
        row1.addView(btnRecPlay);
        actionCard.addView(row1);

        LinearLayout row2 = UiKit.makeRow(activity);
        btnLoopback = UiKit.makeButton(activity,
                DemoI18n.t("开启实时麦克风 -> 扬声器环回", "Start Live Mic -> Speaker Loopback"), UiKit.ACCENT_TEAL, 1f);
        row2.addView(btnLoopback);
        actionCard.addView(row2);
        body.addView(actionCard);

        runRouteTask(() -> {
            aecAvailable = AcousticEchoCanceler.isAvailable();
            nsAvailable = NoiseSuppressor.isAvailable();
            final String hwStatus = formatHardwareStatus(aecAvailable, nsAvailable);
            final int[] maxes = new int[sliderBindings.size()];
            final int[] curs = new int[sliderBindings.size()];
            if (audioManager != null) {
                for (int i = 0; i < sliderBindings.size(); i++) {
                    int st = sliderBindings.get(i).streamType;
                    maxes[i] = Math.max(1, audioManager.getStreamMaxVolume(st));
                    curs[i] = Math.max(0, Math.min(maxes[i], audioManager.getStreamVolume(st)));
                }
            }
            updateRouteHighlights();
            activity.runOnUiThread(() -> {
                if (destroyed) return;
                statusView.setText(hwStatus);
                for (int i = 0; i < sliderBindings.size(); i++) {
                    SliderBinding b = sliderBindings.get(i);
                    b.max = maxes[i];
                    b.bar.setMax(maxes[i]);
                    b.bar.setProgress(curs[i]);
                    b.bar.setEnabled(true);
                    b.label.setText(b.title + ": " + curs[i] + " / " + maxes[i]);
                }
            });
        });

        btnModeNormal.setOnClickListener(v -> runRouteTask(() -> {
            if (audioManager == null) return;
            captureRouteBaselineOnce();
            audioManager.setMode(AudioManager.MODE_NORMAL);
            setSpeakerActive(false);
            updateRouteHighlights();
            setStatus(DemoI18n.t("已切为 MODE_NORMAL | 扬声器=", "Switched to MODE_NORMAL | speaker=")
                    + isSpeakerActive());
        }));
        btnModeComm.setOnClickListener(v -> runRouteTask(() -> {
            if (audioManager == null) return;
            captureRouteBaselineOnce();
            audioManager.setMode(AudioManager.MODE_IN_COMMUNICATION);
            boolean routed = setSpeakerActive(true);
            updateRouteHighlights();
            setStatus(DemoI18n.t("已切为 MODE_IN_COMMUNICATION | 扬声器=", "Switched to MODE_IN_COMMUNICATION | speaker=")
                    + (routed && isSpeakerActive()));
        }));
        btnSpeaker.setOnClickListener(v -> runRouteTask(() -> {
            if (audioManager == null) return;
            captureRouteBaselineOnce();
            boolean next = !isSpeakerActive();
            boolean ok = setSpeakerActive(next);
            boolean actual = isSpeakerActive();
            updateRouteHighlights();
            if (!next && actual) {
                setStatus(DemoI18n.t(
                        "ℹ️ 当前设备仅内置单一外放喇叭（无听筒/未连接耳机），系统保持外放 | 模式=",
                        "ℹ️ Device has a single built-in speaker (no earpiece/headset); output remains on Speaker | mode=")
                        + audioModeName());
            } else {
                setStatus(DemoI18n.t("扬声器切换=", "Speaker toggle=") + ok
                        + DemoI18n.t(" -> 开启=", " -> active=") + actual
                        + DemoI18n.t(" | 模式=", " | mode=") + audioModeName());
            }
        }));
        btnTone.setOnClickListener(v -> playTestTone());
        btnRecPlay.setOnClickListener(v -> recordAndPlayback());
        btnLoopback.setOnClickListener(v -> toggleLoopback());
    }

    View getView() {
        return rootView;
    }

    void onPause() {
        cancelAllAudioWork();
        runRouteTask(() -> {
            restoreRouteBaseline();
            updateRouteHighlights();
        });
    }

    void onDestroy() {
        destroyed = true;
        cancelAllAudioWork();
        restoreRouteBaseline();
        routeExecutor.shutdownNow();
    }

    private String formatHardwareStatus(boolean aec, boolean ns) {
        return String.format(Locale.US,
                DemoI18n.t("硬件 AEC=%s | 硬件 NS=%s | 当前模式=%s", "Hardware AEC=%s | NS=%s | Mode=%s"),
                aec, ns, audioModeName());
    }

    private void runRouteTask(final Runnable task) {
        if (destroyed) {
            return;
        }
        try {
            routeExecutor.execute(() -> {
                if (destroyed) {
                    return;
                }
                try {
                    task.run();
                } catch (Throwable th) {
                    setStatus(DemoI18n.t("❌ 路由切换异常: ", "❌ Audio route error: ") + th.getMessage());
                }
            });
        } catch (RuntimeException ignored) {
        }
    }

    private void updateRouteHighlights() {
        if (destroyed || audioManager == null) return;
        final int mode = audioManager.getMode();
        final boolean inComm = mode == AudioManager.MODE_IN_COMMUNICATION;
        final boolean spk = isSpeakerActive();
        activity.runOnUiThread(() -> {
            if (destroyed) return;
            UiKit.setButtonBg(btnModeNormal, !inComm ? UiKit.ACCENT_BLUE : UiKit.BTN_NEUTRAL);
            UiKit.setButtonBg(btnModeComm, inComm ? UiKit.ACCENT_BLUE : UiKit.BTN_NEUTRAL);
            UiKit.setButtonBg(btnSpeaker, spk ? UiKit.ACCENT_GREEN : UiKit.BTN_NEUTRAL);
        });
    }

    private void cancelAllAudioWork() {
        cancelTask.set(true);
        loopbackRunning.set(false);
        Thread prev = activeAudioThread;
        if (prev != null && prev.isAlive()) {
            try {
                prev.join(350);
            } catch (InterruptedException ignored) {
            }
        }
    }

    @SuppressWarnings("deprecation")
    private synchronized void captureRouteBaselineOnce() {
        if (!routeSaved && audioManager != null) {
            savedMode = audioManager.getMode();
            if (Build.VERSION.SDK_INT >= 31) {
                AudioDeviceInfo dev = audioManager.getCommunicationDevice();
                savedSpeakerLegacy = (dev != null && dev.getType() == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER);
            } else {
                savedSpeakerLegacy = audioManager.isSpeakerphoneOn();
            }
            routeSaved = true;
        }
    }

    @SuppressWarnings("deprecation")
    private synchronized void restoreRouteBaseline() {
        if (routeSaved && audioManager != null) {
            try {
                if (Build.VERSION.SDK_INT >= 31) {
                    audioManager.clearCommunicationDevice();
                } else {
                    audioManager.setSpeakerphoneOn(savedSpeakerLegacy);
                }
                audioManager.setMode(savedMode);
            } catch (RuntimeException ignored) {
            }
            routeSaved = false;
        }
    }

    @SuppressWarnings("deprecation")
    private boolean isSpeakerActive() {
        if (audioManager == null) {
            return false;
        }
        if (Build.VERSION.SDK_INT >= 31) {
            AudioDeviceInfo dev = audioManager.getCommunicationDevice();
            return dev != null && dev.getType() == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER;
        }
        return audioManager.isSpeakerphoneOn();
    }

    @SuppressWarnings("deprecation")
    private boolean setSpeakerActive(boolean enable) {
        if (audioManager == null) {
            return false;
        }
        if (Build.VERSION.SDK_INT >= 31) {
            if (!enable) {
                audioManager.clearCommunicationDevice();
                return true;
            }
            for (AudioDeviceInfo info : audioManager.getAvailableCommunicationDevices()) {
                if (info.getType() == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER) {
                    return audioManager.setCommunicationDevice(info);
                }
            }
            return false;
        } else {
            audioManager.setSpeakerphoneOn(enable);
            return true;
        }
    }

    private void addStreamSlider(LinearLayout parent, final int streamType, final String title) {
        if (audioManager == null) {
            return;
        }
        final TextView label = UiKit.makeInfoText(activity, title + ": -- / --");
        SeekBar bar = new SeekBar(activity);
        bar.setEnabled(false);
        bar.setPadding(UiKit.dp(activity, 6), UiKit.dp(activity, 6), UiKit.dp(activity, 6), UiKit.dp(activity, 10));
        final SliderBinding binding = new SliderBinding(streamType, title, label, bar);
        sliderBindings.add(binding);
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                label.setText(title + ": " + progress + " / " + binding.max);
                if (fromUser) {
                    try {
                        audioManager.setStreamVolume(streamType, progress, 0);
                    } catch (SecurityException e) {
                        setStatus(DemoI18n.t("⚠️ 无法调节音量（可能开启了勿扰模式）: ",
                                "⚠️ Cannot set volume (DND active?): ") + e.getMessage());
                    }
                }
            }

            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {}
        });
        parent.addView(label);
        parent.addView(bar);
    }

    private boolean playPcm16(byte[] pcm, int validBytes, int contentType,
                              String initErrMsg, String writeErrPrefix, String cancelledMsg) throws InterruptedException {
        int minOut = AudioTrack.getMinBufferSize(SAMPLE_RATE,
                AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT);
        AudioTrack track = null;
        try {
            track = new AudioTrack.Builder()
                    .setAudioAttributes(new AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(contentType)
                            .build())
                    .setAudioFormat(new AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(SAMPLE_RATE)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build())
                    .setBufferSizeInBytes(Math.max(minOut > 0 ? minOut : 4096, 4096))
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build();
            if (track.getState() != AudioTrack.STATE_INITIALIZED) {
                setStatus(initErrMsg);
                return false;
            }
            track.play();
            int offset = 0;
            while (offset < validBytes && !cancelTask.get() && !destroyed) {
                int len = Math.min(4096, validBytes - offset);
                int written = track.write(pcm, offset, len);
                if (written < 0) {
                    setStatus(writeErrPrefix + written);
                    return false;
                }
                offset += written;
            }
            if (cancelTask.get() || destroyed) {
                setStatus(cancelledMsg);
                return false;
            }
            track.stop();
            int totalFrames = validBytes / 2;
            long drainEnd = System.currentTimeMillis() + 1200L;
            while (!cancelTask.get() && !destroyed
                    && System.currentTimeMillis() < drainEnd
                    && track.getPlaybackHeadPosition() < totalFrames) {
                Thread.sleep(40);
            }
            return !cancelTask.get() && !destroyed;
        } finally {
            if (track != null) {
                try { track.stop(); } catch (Throwable ignored) {}
                track.release();
            }
        }
    }

    private void playTestTone() {
        if (destroyed) {
            return;
        }
        if (!workerBusy.compareAndSet(false, true)) {
            setStatus(DemoI18n.t("请先停止实时环回或等待当前音频任务结束",
                    "Stop live loopback or wait for the current audio task first"));
            return;
        }
        cancelTask.set(false);
        Thread t = new Thread(() -> {
            try {
                setStatus(DemoI18n.t("正在播放 1kHz 正弦波测试音 (1.5秒)...", "Playing 1kHz sine tone (1.5s)..."));
                int totalSamples = (int) (SAMPLE_RATE * 1.5);
                byte[] pcm = new byte[totalSamples * 2];
                for (int i = 0; i < totalSamples; i++) {
                    short s = (short) (Math.sin(2.0 * Math.PI * 1000.0 * i / SAMPLE_RATE) * 12000);
                    pcm[2 * i] = (byte) (s & 0xFF);
                    pcm[2 * i + 1] = (byte) ((s >>> 8) & 0xFF);
                }
                if (playPcm16(pcm, pcm.length, AudioAttributes.CONTENT_TYPE_SONIFICATION,
                        DemoI18n.t("❌ AudioTrack 初始化失败", "❌ AudioTrack init failed"),
                        DemoI18n.t("❌ AudioTrack 写入错误 code=", "❌ AudioTrack write error code="),
                        DemoI18n.t("1kHz 测试音已中断", "1kHz test tone cancelled"))) {
                    setStatus(DemoI18n.t("✅ 1kHz 测试音播放完毕", "✅ 1kHz test tone completed"));
                }
            } catch (Throwable th) {
                setStatus(DemoI18n.t("❌ 播放测试音异常: ", "❌ Tone playback error: ") + th.getMessage());
            } finally {
                activeAudioThread = null;
                workerBusy.set(false);
            }
        }, "AudioTone");
        activeAudioThread = t;
        t.setDaemon(true);
        t.start();
    }

    private void recordAndPlayback() {
        if (destroyed || !hasRecordPermission()) {
            return;
        }
        if (!workerBusy.compareAndSet(false, true)) {
            setStatus(DemoI18n.t("请先停止实时环回或等待当前音频任务结束",
                    "Stop live loopback or wait for the current audio task first"));
            return;
        }
        cancelTask.set(false);
        Thread t = new Thread(() -> {
            AudioRecord rec = null;
            try {
                int minRec = AudioRecord.getMinBufferSize(SAMPLE_RATE,
                        AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
                if (minRec <= 0) {
                    minRec = 4096;
                }
                int bufBytes = Math.max(minRec, 4096);
                rec = new AudioRecord.Builder()
                        .setAudioSource(MediaRecorder.AudioSource.VOICE_COMMUNICATION)
                        .setAudioFormat(new AudioFormat.Builder()
                                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                                .setSampleRate(SAMPLE_RATE)
                                .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                                .build())
                        .setBufferSizeInBytes(bufBytes)
                        .build();
                if (rec.getState() != AudioRecord.STATE_INITIALIZED) {
                    setStatus(DemoI18n.t("❌ AudioRecord 初始化失败", "❌ AudioRecord init failed"));
                    return;
                }
                setStatus(DemoI18n.t("🎙️ 正在录音 3 秒，请对着设备说话...", "🎙️ Recording for 3s, speak into mic..."));
                rec.startRecording();
                ByteArrayOutputStream raw = new ByteArrayOutputStream();
                byte[] chunk = new byte[1024];
                int peak = 0;
                long end = System.currentTimeMillis() + 3000L;
                while (!cancelTask.get() && !destroyed && System.currentTimeMillis() < end) {
                    int n = rec.read(chunk, 0, chunk.length);
                    if (n < 0) {
                        setStatus(DemoI18n.t("❌ 录音读取错误 code=", "❌ AudioRecord read error code=") + n);
                        return;
                    }
                    if (n > 0) {
                        raw.write(chunk, 0, n);
                        for (int i = 0; i + 1 < n; i += 2) {
                            short s = (short) ((chunk[i] & 0xFF) | (chunk[i + 1] << 8));
                            int abs = Math.abs((int) s);
                            if (abs > peak) {
                                peak = abs;
                            }
                        }
                    }
                }
                rec.stop();
                rec.release();
                rec = null;
                if (cancelTask.get() || destroyed) {
                    setStatus(DemoI18n.t("录音任务已取消", "Recording cancelled"));
                    return;
                }
                byte[] recorded = raw.toByteArray();
                int validBytes = recorded.length & ~1;
                if (validBytes < 4) {
                    setStatus(DemoI18n.t("⚠️ 未采集到有效音频数据", "⚠️ No valid PCM data captured"));
                    return;
                }
                double db = peak > 0 ? 20.0 * Math.log10(peak / 32767.0) : -96.0;
                setStatus(String.format(Locale.US,
                        DemoI18n.t("🔊 录音完成 (%d 字节, Peak=%d, %.1f dBFS)，正在回放...",
                                "🔊 Captured %d bytes (Peak=%d, %.1f dBFS), playing back..."),
                        validBytes, peak, db));

                if (playPcm16(recorded, validBytes, AudioAttributes.CONTENT_TYPE_SPEECH,
                        DemoI18n.t("❌ 回放 AudioTrack 初始化失败", "❌ Playback AudioTrack init failed"),
                        DemoI18n.t("❌ 回放写入错误 code=", "❌ Playback write error code="),
                        DemoI18n.t("录音回放已取消", "Record playback cancelled"))) {
                    setStatus(String.format(Locale.US,
                            DemoI18n.t("✅ 3秒录音与回放完成 | 峰值=%d (%.1f dBFS)", "✅ 3s record & playback done | Peak=%d (%.1f dBFS)"),
                            peak, db));
                }
            } catch (Throwable th) {
                setStatus(DemoI18n.t("❌ 录音回放异常: ", "❌ Record/playback error: ") + th.getMessage());
            } finally {
                if (rec != null) {
                    try { rec.stop(); } catch (Throwable ignored) {}
                    rec.release();
                }
                activeAudioThread = null;
                workerBusy.set(false);
            }
        }, "AudioRecPlay");
        activeAudioThread = t;
        t.setDaemon(true);
        t.start();
    }

    private void toggleLoopback() {
        if (destroyed) {
            return;
        }
        if (loopbackRunning.get()) {
            loopbackRunning.set(false);
            return;
        }
        if (!hasRecordPermission()) {
            return;
        }
        if (!workerBusy.compareAndSet(false, true)) {
            setStatus(DemoI18n.t("请先等待当前音频任务停止完成", "Wait for current audio task to stop first"));
            return;
        }
        cancelTask.set(false);
        loopbackRunning.set(true);
        activity.runOnUiThread(() -> {
            btnLoopback.setText(DemoI18n.t("停止实时环回", "Stop Live Loopback"));
            UiKit.setButtonBg(btnLoopback, UiKit.BTN_DANGER);
        });
        Thread t = new Thread(() -> {
            AudioRecord rec = null;
            AudioTrack track = null;
            boolean hadError = false;
            try {
                int minIn = AudioRecord.getMinBufferSize(SAMPLE_RATE,
                        AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
                int minOut = AudioTrack.getMinBufferSize(SAMPLE_RATE,
                        AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT);
                if (minIn <= 0) minIn = 2048;
                if (minOut <= 0) minOut = 2048;
                int bufSize = Math.max(Math.max(minIn, minOut), 2048);
                rec = new AudioRecord.Builder()
                        .setAudioSource(MediaRecorder.AudioSource.VOICE_COMMUNICATION)
                        .setAudioFormat(new AudioFormat.Builder()
                                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                                .setSampleRate(SAMPLE_RATE)
                                .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                                .build())
                        .setBufferSizeInBytes(bufSize)
                        .build();
                track = new AudioTrack.Builder()
                        .setAudioAttributes(new AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                                .build())
                        .setAudioFormat(new AudioFormat.Builder()
                                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                                .setSampleRate(SAMPLE_RATE)
                                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                                .build())
                        .setBufferSizeInBytes(bufSize)
                        .setTransferMode(AudioTrack.MODE_STREAM)
                        .build();
                if (rec.getState() != AudioRecord.STATE_INITIALIZED
                        || track.getState() != AudioTrack.STATE_INITIALIZED) {
                    hadError = true;
                    setStatus(DemoI18n.t("❌ 实时环回硬件初始化失败", "❌ Live loopback hardware init failed"));
                    return;
                }
                rec.startRecording();
                track.play();
                setStatus(DemoI18n.t("🔁 实时环回运行中（说话 -> 扬声器实时监听）...",
                        "🔁 Live loopback active (mic -> speaker)..."));
                byte[] buf = new byte[640];
                long forwardedBytes = 0L;
                int intervalPeak = 0;
                long lastReportAt = System.currentTimeMillis();
                while (loopbackRunning.get() && !cancelTask.get() && !destroyed) {
                    int n = rec.read(buf, 0, buf.length);
                    if (n < 0) {
                        hadError = true;
                        setStatus(DemoI18n.t("❌ 环回录音读失败 code=", "❌ Loopback read failed code=") + n);
                        break;
                    }
                    if (n > 0) {
                        for (int i = 0; i + 1 < n; i += 2) {
                            short s = (short) ((buf[i] & 0xFF) | (buf[i + 1] << 8));
                            int abs = Math.abs((int) s);
                            if (abs > intervalPeak) {
                                intervalPeak = abs;
                            }
                        }
                        int w = track.write(buf, 0, n);
                        if (w < 0) {
                            hadError = true;
                            setStatus(DemoI18n.t("❌ 环回播放写失败 code=", "❌ Loopback write failed code=") + w);
                            break;
                        }
                        forwardedBytes += w;
                        long now = System.currentTimeMillis();
                        if (now - lastReportAt >= 400L) {
                            double liveDb = intervalPeak > 0 ? 20.0 * Math.log10(intervalPeak / 32767.0) : -96.0;
                            long kb = forwardedBytes / 1024L;
                            setStatus(String.format(Locale.US,
                                    DemoI18n.t("🔁 实时环回运行中 | 峰值=%.1f dBFS | 已转发 %d KB",
                                            "🔁 Live loopback | Peak=%.1f dBFS | Forwarded %d KB"),
                                    liveDb, kb));
                            intervalPeak = 0;
                            lastReportAt = now;
                        }
                    }
                }
            } catch (Throwable th) {
                hadError = true;
                setStatus(DemoI18n.t("❌ 实时环回异常: ", "❌ Loopback error: ") + th.getMessage());
            } finally {
                loopbackRunning.set(false);
                if (rec != null) {
                    try { rec.stop(); } catch (Throwable ignored) {}
                    rec.release();
                }
                if (track != null) {
                    try { track.stop(); } catch (Throwable ignored) {}
                    track.release();
                }
                activeAudioThread = null;
                workerBusy.set(false);
                if (!destroyed) {
                    activity.runOnUiThread(() -> {
                        btnLoopback.setText(DemoI18n.t(
                                "开启实时麦克风 -> 扬声器环回", "Start Live Mic -> Speaker Loopback"));
                        UiKit.setButtonBg(btnLoopback, UiKit.ACCENT_TEAL);
                    });
                    if (!hadError) {
                        setStatus(DemoI18n.t("实时环回已停止", "Live loopback stopped"));
                    }
                }
            }
        }, "AudioLoopback");
        activeAudioThread = t;
        t.setDaemon(true);
        t.start();
    }

    private boolean hasRecordPermission() {
        if (activity.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            setStatus(DemoI18n.t("请先授予麦克风录音权限 (RECORD_AUDIO)", "Grant RECORD_AUDIO permission first"));
            if (recordPermissionRequester != null) {
                recordPermissionRequester.run();
            }
            return false;
        }
        return true;
    }

    private String audioModeName() {
        if (audioManager == null) {
            return "UNKNOWN";
        }
        int m = audioManager.getMode();
        if (m == AudioManager.MODE_IN_COMMUNICATION) {
            return "IN_COMMUNICATION";
        }
        if (m == AudioManager.MODE_IN_CALL) {
            return "IN_CALL";
        }
        return "NORMAL(" + m + ")";
    }

    private void setStatus(final String text) {
        if (destroyed) {
            return;
        }
        activity.runOnUiThread(() -> {
            if (!destroyed) {
                statusView.setText(text);
            }
        });
    }
}
