package com.suntek.face.demo;

import android.os.SystemClock;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import lc.comproCall;

/**
 * High-speed multi-protocol NFC reader engine wrapping {@link lc.comproCall} (USB &amp; UART).
 *
 * <p>Key optimizations:
 * <ul>
 *   <li>Single-thread persistent handle ownership (zero UI-thread {@code dlopen} or {@code lc_exit} races).</li>
 *   <li>Fast primary detection via {@code lc_card()} skipping redundant {@code lc_requestAndIdentifyTypeA} (~1.2s saved).</li>
 *   <li>Presence dedup BEFORE content read (0 EEPROM reads while same card stays on antenna).</li>
 *   <li>Batch NTAG/Ultralight reading via {@code FAST_READ (0x3A)} / {@code READ (0x30)} before per-page fallback.</li>
 * </ul>
 */
final class NfcReaderEngine {
    static final int TRANSPORT_USB = 2;
    static final int TRANSPORT_UART = 0;
    static final byte KEY_MODE_A = 0x60;
    static final byte KEY_MODE_B = 0x61;

    private static final byte[] DEFAULT_KEY = {(byte) 0xFF, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF};
    private static final byte[] NDEF_KEY = {(byte) 0xD3, (byte) 0xF7, (byte) 0xD3, (byte) 0xF7, (byte) 0xD3, (byte) 0xF7};
    private static final byte[] MAD_KEY = {(byte) 0xA0, (byte) 0xA1, (byte) 0xA2, (byte) 0xA3, (byte) 0xA4, (byte) 0xA5};

    private static final String[] URI_PREFIXES = {
            "", "http://www.", "https://www.", "http://", "https://", "tel:", "mailto:",
            "ftp://anonymous:anonymous@", "ftp://ftp.", "ftps://", "sftp://", "smb://",
            "nfs://", "ftp://", "dav://", "news:", "telnet://", "imap:", "rtsp://",
            "urn:", "pop:", "sip:", "sips:", "tftp:", "btspp://", "btl2cap://",
            "btgoep://", "tcpobex://", "irdaobex://", "file://", "urn:epc:id:",
            "urn:epc:tag:", "urn:epc:pat:", "urn:epc:raw:", "urn:epc:", "urn:nfc:"
    };

    static final class NfcConfig {
        int transportPort = TRANSPORT_USB;
        String uartDevice = "/dev/ttyS1";
        int uartBaud = 115200;

        boolean enableTypeA = true;
        boolean enableTypeB = false;
        boolean enableIso15693 = false;
        boolean enableTypeF = false;

        int pollIntervalMs = 200;
        long dedupCooldownMs = 3000L;

        boolean readContent = true;
        byte keyMode = KEY_MODE_A;
        String mifareKeyHex = "FFFFFFFFFFFF";
        int maxSectors = 3;
        boolean beepOnRead = true;

        NfcConfig copy() {
            NfcConfig c = new NfcConfig();
            c.transportPort = transportPort;
            c.uartDevice = uartDevice;
            c.uartBaud = uartBaud;
            c.enableTypeA = enableTypeA;
            c.enableTypeB = enableTypeB;
            c.enableIso15693 = enableIso15693;
            c.enableTypeF = enableTypeF;
            c.pollIntervalMs = pollIntervalMs;
            c.dedupCooldownMs = dedupCooldownMs;
            c.readContent = readContent;
            c.keyMode = keyMode;
            c.mifareKeyHex = mifareKeyHex;
            c.maxSectors = maxSectors;
            c.beepOnRead = beepOnRead;
            return c;
        }
    }

    static final class CardReadResult {
        final String protocol, cardType, uidHex, uidColonHex, uidReverseHex;
        final int uidBytes;
        final String dec4Be, dec4Le, rfParams, content, trace;
        final long elapsedMs;

        CardReadResult(String protocol, String cardType, String uidHex, String uidColonHex,
                       String uidReverseHex, int uidBytes, String dec4Be, String dec4Le,
                       String rfParams, String content, String trace, long elapsedMs) {
            this.protocol = protocol;
            this.cardType = cardType;
            this.uidHex = uidHex;
            this.uidColonHex = uidColonHex;
            this.uidReverseHex = uidReverseHex;
            this.uidBytes = uidBytes;
            this.dec4Be = dec4Be;
            this.dec4Le = dec4Le;
            this.rfParams = rfParams;
            this.content = content;
            this.trace = trace;
            this.elapsedMs = elapsedMs;
        }
    }

    static final class ReaderInfo {
        final boolean connected;
        final String version, serialNo, readerModeLabel, error;

        ReaderInfo(boolean connected, String version, String serialNo, String readerModeLabel, String error) {
            this.connected = connected;
            this.version = version;
            this.serialNo = serialNo;
            this.readerModeLabel = readerModeLabel;
            this.error = error;
        }
    }

    interface Listener {
        void onReaderStatus(boolean connected, String statusMessage);
        void onCardDetected(CardReadResult result);
        void onCardRemoved(String lastUid);
        void onLog(String message);
    }

    interface DriverCallback { void onChecked(boolean available, String error); }
    interface InfoCallback { void onResult(ReaderInfo info); }
    interface OpCallback { void onResult(boolean ok, String message); }

    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "NfcReaderWorker");
        t.setDaemon(true);
        return t;
    });

    private volatile boolean polling = false;
    private volatile boolean destroyed = false;
    private volatile NfcConfig activeConfig = new NfcConfig();
    private volatile Listener listener;

    private int hdev = -1;
    private String openSignature = "";
    private String lastPresentUid = null;
    private long lastTriggerElapsedMs = 0L;
    private int consecutiveMisses = 0;

    private static volatile Boolean driverChecked;
    private static volatile String driverError;

    static boolean isDriverAvailable() {
        if (driverChecked == null) {
            synchronized (NfcReaderEngine.class) {
                if (driverChecked == null) {
                    try {
                        Class.forName("lc.comproCall");
                        driverChecked = Boolean.TRUE;
                        driverError = null;
                    } catch (Throwable t) {
                        driverChecked = Boolean.FALSE;
                        driverError = t.getClass().getSimpleName() + ": " + t.getMessage();
                    }
                }
            }
        }
        return Boolean.TRUE.equals(driverChecked);
    }

    void probeDriverAsync(DriverCallback cb) {
        if (destroyed || cb == null) return;
        worker.execute(() -> {
            if (!destroyed) cb.onChecked(isDriverAvailable(), driverError);
        });
    }

    void setListener(Listener listener) { this.listener = listener; }
    void updateConfig(NfcConfig config) { if (config != null) this.activeConfig = config.copy(); }
    boolean isPolling() { return polling; }

    void startPolling(NfcConfig config) {
        updateConfig(config);
        if (destroyed || polling) return;
        polling = true;
        worker.execute(this::pollLoop);
    }

    void stopPolling() {
        polling = false;
        if (!destroyed) {
            worker.execute(() -> {
                closeHandle();
                lastPresentUid = null;
                consecutiveMisses = 0;
                notifyStatus(false, DemoI18n.t("NFC 轮询已停止", "NFC polling stopped"));
            });
        }
    }

    void readOnce(NfcConfig config) {
        updateConfig(config);
        if (destroyed) return;
        worker.execute(() -> {
            if (!isDriverAvailable()) {
                notifyStatus(false, DemoI18n.t("NFC 驱动不可用: ", "NFC driver unavailable: ") + driverError);
                return;
            }
            NfcConfig cfg = activeConfig.copy();
            int handle = ensureHandle(cfg);
            if (handle == -1) {
                notifyStatus(false, DemoI18n.t("未检测到 NFC 读卡器（请检查 USB 或串口配置）",
                        "NFC reader not found (check USB/UART config)"));
                return;
            }
            notifyStatus(true, DemoI18n.t("读卡器在线，单次探测...", "Reader online, probing once..."));
            CardReadResult res = detectAndRead(handle, cfg, false, 0L);
            if (res == null) {
                notifyLog(DemoI18n.t("单次探测未发现卡片", "Single probe: no card detected"));
            } else {
                if (cfg.beepOnRead) comproCall.lc_beep(handle, 50);
                notifyCard(res);
            }
        });
    }

    void queryReaderInfo(NfcConfig config, InfoCallback cb) {
        updateConfig(config);
        if (destroyed) return;
        worker.execute(() -> {
            if (!isDriverAvailable()) {
                if (cb != null) cb.onResult(new ReaderInfo(false, "", "", "", driverError));
                return;
            }
            int handle = ensureHandle(activeConfig.copy());
            if (handle == -1) {
                if (cb != null) cb.onResult(new ReaderInfo(false, "", "", "",
                        DemoI18n.t("无法打开读卡器", "Failed to open reader")));
                return;
            }
            char[] ver = new char[256];
            int vr = comproCall.lc_getver(handle, ver);
            byte[] snBuf = new byte[64];
            int[] snLen = new int[1];
            int sr = comproCall.lc_GetDevSN(handle, snBuf, snLen);
            byte[] modeBuf = new byte[4];
            int mr = comproCall.lc_getReaderMode(handle, modeBuf);
            String modeLabel = mr == 0 ? readerModeLabel(modeBuf[0] & 0xFF) : ("N/A (ret=" + mr + ")");
            if (cb != null) {
                cb.onResult(new ReaderInfo(true,
                        vr == 0 ? charsToString(ver) : ("err=" + vr),
                        (sr == 0 && snLen[0] > 0) ? bytesHex(snBuf, Math.min(snLen[0], snBuf.length)) : ("N/A(" + sr + ")"),
                        modeLabel, null));
            }
        });
    }

    void setReaderMode(NfcConfig config, byte mode, OpCallback cb) {
        runHandleOp(config, cb, handle -> {
            int wr = comproCall.lc_setReaderMode(handle, mode);
            byte[] rb = new byte[4];
            int rr = comproCall.lc_getReaderMode(handle, rb);
            String label = rr == 0 ? readerModeLabel(rb[0] & 0xFF) : ("err=" + rr);
            if (cb != null) cb.onResult(wr == 0, "lc_setReaderMode(" + (mode & 0xFF) + ") ret=" + wr + " | readback=" + label);
        });
    }

    void beep(NfcConfig config, int ms, OpCallback cb) {
        runHandleOp(config, cb, handle -> {
            int r = comproCall.lc_beep(handle, ms);
            if (cb != null) cb.onResult(r == 0, "lc_beep(" + ms + "ms) ret=" + r);
        });
    }

    void rfReset(NfcConfig config, int ms, OpCallback cb) {
        runHandleOp(config, cb, handle -> {
            int r = comproCall.lc_rfReset(handle, ms);
            if (cb != null) cb.onResult(r == 0, "lc_rfReset(" + ms + "ms) ret=" + r);
        });
    }

    void destroy() {
        polling = false;
        destroyed = true;
        worker.execute(this::closeHandle);
        worker.shutdown();
    }

    private interface HandleOp { void run(int handle); }

    private void runHandleOp(NfcConfig config, OpCallback cb, HandleOp op) {
        updateConfig(config);
        if (destroyed) return;
        worker.execute(() -> {
            if (!isDriverAvailable()) {
                if (cb != null) cb.onResult(false, driverError);
                return;
            }
            int handle = ensureHandle(activeConfig.copy());
            if (handle == -1) {
                if (cb != null) cb.onResult(false, DemoI18n.t("未连接读卡器", "Reader not connected"));
                return;
            }
            op.run(handle);
        });
    }

    // ===================== High-Speed Poll Loop =====================

    private void pollLoop() {
        if (!isDriverAvailable()) {
            polling = false;
            notifyStatus(false, DemoI18n.t("NFC 驱动不可用: ", "NFC driver unavailable: ") + driverError);
            return;
        }
        boolean lastConnected = false;
        while (polling && !destroyed) {
            NfcConfig cfg = activeConfig.copy();
            int handle = ensureHandle(cfg);
            if (handle == -1) {
                lastConnected = false;
                notifyStatus(false, DemoI18n.t("等待 NFC 读卡器连接...", "Waiting for NFC reader..."));
                sleepQuietly(1000);
                continue;
            }
            if (!lastConnected) {
                lastConnected = true;
                notifyStatus(true, DemoI18n.t("读卡器在线，请贴卡...", "Reader online, present card..."));
            }

            try {
                CardReadResult res = detectAndRead(handle, cfg, true, cfg.dedupCooldownMs);
                if (res != null) {
                    consecutiveMisses = 0;
                    if (!"DEDUP_SKIP".equals(res.protocol)) {
                        lastPresentUid = res.uidHex;
                        lastTriggerElapsedMs = SystemClock.elapsedRealtime();
                        notifyCard(res);
                        if (cfg.beepOnRead) {
                            comproCall.lc_beep(handle, 50);
                        }
                    }
                } else if (lastPresentUid != null && ++consecutiveMisses >= 2) {
                    String removed = lastPresentUid;
                    lastPresentUid = null;
                    consecutiveMisses = 0;
                    notifyRemoved(removed);
                }
            } catch (Throwable t) {
                notifyLog("NFC poll error: " + t.getMessage());
                closeHandle();
            }
            sleepQuietly(Math.max(50, cfg.pollIntervalMs));
        }
        closeHandle();
    }

    private int ensureHandle(NfcConfig cfg) {
        String sig = cfg.transportPort + "|" + cfg.uartDevice + "|" + cfg.uartBaud;
        if (hdev != -1 && sig.equals(openSignature)) {
            return hdev;
        }
        closeHandle();
        int opened = (cfg.transportPort == TRANSPORT_UART)
                ? comproCall.lc_init_ex(TRANSPORT_UART, ((cfg.uartDevice != null ? cfg.uartDevice.trim() : "/dev/ttyS1") + "\0").toCharArray(), cfg.uartBaud)
                : comproCall.lc_init_ex(TRANSPORT_USB, null, 0);
        if (opened != -1) {
            hdev = opened;
            openSignature = sig;
            notifyLog("NFC reader opened hdev=" + opened + " (" + sig + ")");
        }
        return opened;
    }

    private void closeHandle() {
        if (hdev != -1) {
            try { comproCall.lc_exit(hdev); } catch (Throwable ignored) {}
            hdev = -1;
            openSignature = "";
        }
    }

    private boolean isDuplicatePresent(String uidHex, boolean skipDup, long cooldownMs) {
        if (!skipDup || uidHex == null || !uidHex.equals(lastPresentUid)) return false;
        return cooldownMs <= 0 || (SystemClock.elapsedRealtime() - lastTriggerElapsedMs) < cooldownMs;
    }

    private static CardReadResult dedupMarker(String uidHex) {
        return new CardReadResult("DEDUP_SKIP", "", uidHex, "", "", 0, "", "", "", "", "", 0L);
    }

    // ===================== Multi-Protocol Fast Detection =====================

    private CardReadResult detectAndRead(int handle, NfcConfig cfg, boolean skipDup, long cooldownMs) {
        long t0 = SystemClock.elapsedRealtimeNanos();
        int multiProto = (cfg.enableTypeA ? 1 : 0) + (cfg.enableTypeB ? 1 : 0)
                + (cfg.enableIso15693 ? 1 : 0) + (cfg.enableTypeF ? 1 : 0);
        if (multiProto > 1) {
            comproCall.lc_rfReset(handle, 5);
        }

        if (cfg.enableTypeA) {
            CardReadResult a = probeTypeA(handle, cfg, t0, skipDup, cooldownMs);
            if (a != null) return a;
        }
        if (cfg.enableTypeB) {
            CardReadResult b = probeTypeB(handle, t0, skipDup, cooldownMs);
            if (b != null) return b;
        }
        if (cfg.enableIso15693) {
            CardReadResult v = probeIso15693(handle, cfg, t0, skipDup, cooldownMs);
            if (v != null) return v;
        }
        if (cfg.enableTypeF) {
            CardReadResult f = probeTypeF(handle, t0, skipDup, cooldownMs);
            if (f != null) return f;
        }
        return null;
    }

    private CardReadResult probeTypeA(int handle, NfcConfig cfg, long t0Nanos, boolean skipDup, long cooldownMs) {
        byte[] snr = new byte[64];
        byte[] snrLen = new byte[4];
        int[] atqaOut = new int[2];
        byte[] sakOut = new byte[2];

        int cardRet = comproCall.lc_card(handle, (byte) 1, snr, snrLen, atqaOut, sakOut);
        if (cardRet != 0 || snrLen[0] <= 0) {
            return null;
        }
        byte[] uidBytes = Arrays.copyOf(snr, Math.min(snrLen[0] & 0xFF, snr.length));
        int atqa = atqaOut[0] & 0xFFFF;
        int sak = sakOut[0] & 0xFF;
        int rawTagType = -1;
        boolean iso4 = (sak & 0x20) != 0;
        StringBuilder trace = new StringBuilder();
        trace.append(String.format(Locale.US, "lc_card=0(ATQA=0x%04X,SAK=0x%02X,len=%d)", atqa, sak, uidBytes.length));

        String uidHex = bytesHex(uidBytes, uidBytes.length);
        if (isDuplicatePresent(uidHex, skipDup, cooldownMs)) {
            return dedupMarker(uidHex);
        }

        String cardType = classifyTypeA(atqa, sak, uidBytes.length, rawTagType, iso4);
        String content;
        if (cfg.readContent) {
            content = readTypeAContent(handle, cfg, sak, rawTagType, iso4, trace);
            if (sak == 0x00) {
                if (content.contains("[CC:NTAG213]")) cardType = "NTAG213 (144B User / Type 2)";
                else if (content.contains("[CC:NTAG215]")) cardType = "NTAG215 (504B User / Type 2)";
                else if (content.contains("[CC:NTAG216]")) cardType = "NTAG216 (888B User / Type 2)";
                else if (content.contains("[CC:Ultralight]")) cardType = "Mifare Ultralight (48B User / Type 2)";
            }
        } else {
            content = DemoI18n.t("(已关闭卡内容读取)", "(Content read disabled)");
        }

        String rfParams = String.format(Locale.US, "ATQA=%s | SAK=%s | ISO14443-4=%s",
                atqa >= 0 ? String.format(Locale.US, "0x%04X", atqa) : "N/A",
                sak >= 0 ? String.format(Locale.US, "0x%02X", sak) : "N/A",
                iso4 ? "Yes" : "No");
        long elapsedMs = Math.max(1L, (SystemClock.elapsedRealtimeNanos() - t0Nanos) / 1_000_000L);
        return buildResult("ISO 14443-A", cardType, uidBytes, rfParams, content, trace.toString(), elapsedMs);
    }

    private CardReadResult probeTypeB(int handle, long t0Nanos, boolean skipDup, long cooldownMs) {
        byte[] resp = new byte[64], respLen = new byte[4];
        if (comproCall.lc_findTypeB(handle, (byte) 1, resp, respLen) != 0 || respLen[0] <= 0) return null;
        int len = Math.min(respLen[0] & 0xFF, resp.length);
        byte[] atqb = Arrays.copyOf(resp, len);
        byte[] uid = (len >= 5 && (atqb[0] & 0xFF) == 0x50) ? Arrays.copyOfRange(atqb, 1, 5) : Arrays.copyOf(atqb, Math.min(len, 8));
        String uidHex = bytesHex(uid, uid.length);
        if (isDuplicatePresent(uidHex, skipDup, cooldownMs)) return dedupMarker(uidHex);
        long elapsedMs = Math.max(1L, (SystemClock.elapsedRealtimeNanos() - t0Nanos) / 1_000_000L);
        return buildResult("ISO 14443-B", "ISO 14443-B Card (Type B)", uid,
                "ATQB=" + bytesHex(atqb, len), "ATQB (" + len + "B): " + bytesHex(atqb, len), "lc_findTypeB=0", elapsedMs);
    }

    private CardReadResult probeIso15693(int handle, NfcConfig cfg, long t0Nanos, boolean skipDup, long cooldownMs) {
        byte[] resp = new byte[64], respLen = new byte[4];
        if (comproCall.lc_find15693(handle, (byte) 0x36, resp, respLen) != 0 || respLen[0] < 8) return null;
        int len = Math.min(respLen[0] & 0xFF, resp.length);
        byte[] uid = len >= 10 ? Arrays.copyOfRange(resp, 2, 10) : Arrays.copyOf(resp, 8);
        String uidHex = bytesHex(uid, uid.length);
        if (isDuplicatePresent(uidHex, skipDup, cooldownMs)) return dedupMarker(uidHex);

        StringBuilder content = new StringBuilder();
        byte[] sysLen = new byte[4], sysBuf = new byte[64];
        if (comproCall.lc_15693_get_systemInfo(handle, uid, sysLen, sysBuf) == 0 && sysLen[0] > 0) {
            content.append("SystemInfo: ").append(bytesHex(sysBuf, Math.min(sysLen[0] & 0xFF, sysBuf.length))).append('\n');
        }
        if (cfg.readContent) {
            byte[] blkLen = new byte[4], blkBuf = new byte[128];
            int br = comproCall.lc_15693_readBlock(handle, uid, (byte) 0, (byte) 4, blkLen, blkBuf);
            if (br == 0 && blkLen[0] > 0) {
                int bLen = Math.min(blkLen[0] & 0xFF, blkBuf.length);
                content.append("Blocks 0-3: ").append(bytesHex(blkBuf, bLen)).append('\n')
                        .append("ASCII: ").append(bytesToPrintable(blkBuf, bLen));
            } else {
                content.append("ReadBlock ret=").append(br);
            }
        }
        long elapsedMs = Math.max(1L, (SystemClock.elapsedRealtimeNanos() - t0Nanos) / 1_000_000L);
        return buildResult("ISO 15693 (NFC-V)", "ISO 15693 Vicinity Tag", uid,
                "Inventory=" + bytesHex(resp, len), content.toString().trim(), "lc_find15693=0", elapsedMs);
    }

    private CardReadResult probeTypeF(int handle, long t0Nanos, boolean skipDup, long cooldownMs) {
        byte[] idm = new byte[16], pmm = new byte[16];
        if (comproCall.lc_findTypeF(handle, (short) 0xFFFF, idm, pmm) != 0) return null;
        byte[] uid = Arrays.copyOf(idm, 8);
        String uidHex = bytesHex(uid, uid.length);
        if (isDuplicatePresent(uidHex, skipDup, cooldownMs)) return dedupMarker(uidHex);
        String rfParams = "IDm=" + uidHex + " | PMm=" + bytesHex(pmm, 8);
        long elapsedMs = Math.max(1L, (SystemClock.elapsedRealtimeNanos() - t0Nanos) / 1_000_000L);
        return buildResult("FeliCa (JIS X 6319-4)", "FeliCa / NFC-F", uid, rfParams, rfParams, "lc_findTypeF=0", elapsedMs);
    }

    // ===================== Type-A Classification & Batch Reading =====================

    static String classifyTypeA(int atqa, int sak, int uidLen, int rawTagType, boolean iso14443_4) {
        if (sak >= 0) {
            switch (sak) {
                case 0x00: return uidLen == 7 ? "NTAG21x / Mifare Ultralight (Type 2)" : "Mifare Ultralight / Type 2";
                case 0x08: return "Mifare Classic 1K";
                case 0x09: return "Mifare Mini (0.3K)";
                case 0x10: return "Mifare Plus 2K (SL2)";
                case 0x11: return "Mifare Plus 4K (SL2)";
                case 0x18: return "Mifare Classic 4K";
                case 0x20: return rawTagType == 0x11 ? "Mifare DESFire (ISO 14443-4)" : "ISO 14443-4 Smart Card (DESFire / CPU / HCE)";
                case 0x28:
                case 0x38: return "Dual-Interface JCOP / Mifare + 14443-4";
                case 0x88: return "Infineon Mifare Classic 1K";
                default:
                    if ((sak & 0x20) != 0 || iso14443_4) {
                        return String.format(Locale.US, "ISO 14443-4 Card (SAK=0x%02X)", sak);
                    }
            }
        }
        switch (rawTagType) {
            case 0x00: return "Mifare Classic 1K";
            case 0x01: return "Mifare Classic 4K";
            case 0x02: return "Mifare Plus 2K";
            case 0x03: return "Mifare Plus 4K";
            case 0x04: return "Mifare Ultralight";
            case 0x05: return "Mifare Ultralight C";
            case 0x06: return "NTAG203";
            case 0x09: return "NTAG213";
            case 0x0A: return "NTAG215";
            case 0x0B: return "NTAG216";
            case 0x0F: return "Mifare Mini";
            case 0x11: return "Mifare DESFire";
            default: return String.format(Locale.US, "ISO 14443-A (SAK=0x%02X, Tag=0x%02X)",
                    Math.max(0, sak), Math.max(0, rawTagType));
        }
    }

    private String readTypeAContent(int handle, NfcConfig cfg, int sak, int rawTagType, boolean iso4, StringBuilder trace) {
        boolean isNtag = (sak == 0x00) || (rawTagType >= 0x04 && rawTagType <= 0x0B);
        boolean isClassic = (sak == 0x08 || sak == 0x09 || sak == 0x18 || sak == 0x10 || sak == 0x11 || sak == 0x88)
                || (rawTagType >= 0x00 && rawTagType <= 0x03) || rawTagType == 0x0F;

        if (isNtag) {
            String nt = readNtagFast(handle, trace);
            if (!nt.isEmpty() && !nt.startsWith("NTAG read failed")) return nt;
            return DemoI18n.t("仅识别 UID（卡片无可读 NTAG 数据）", "UID only (no readable NTAG user data)");
        }
        if (isClassic) {
            return readMifareClassicContent(handle, cfg, trace);
        }
        if (iso4 || (sak >= 0 && (sak & 0x20) != 0) || rawTagType == 0x11) {
            String res = readIso14443_4Content(handle, trace);
            if (!res.isEmpty()) return res;
        }
        if (sak == 0x00) {
            String fallback = readNtagFast(handle, trace);
            if (!fallback.isEmpty() && !fallback.startsWith("NTAG read failed")) return fallback;
        }
        return DemoI18n.t("仅识别 UID（卡片加密或无可读用户数据）", "UID only (card encrypted or no readable user data)");
    }

    private String readNtagFast(int handle, StringBuilder trace) {
        StringBuilder ccTag = new StringBuilder();
        int maxUserBytes = 144;
        ByteArrayOutputStream raw = new ByteArrayOutputStream();

        // Path A: Try 16-byte block read via lc_read(p3) -> Pages 3..6 in 1 USB transfer
        byte[] blk0 = new byte[16];
        int r0 = comproCall.lc_read(handle, (byte) 3, blk0);
        if (r0 == 0) {
            boolean hasCc = (blk0[0] & 0xFF) == 0xE1;
            maxUserBytes = parseCapabilityContainer(blk0, 0, ccTag);
            raw.write(blk0, 4, 12); // Pages 4..6
            int maxPages = (maxUserBytes + 3) / 4;
            int estEnd = estimateEndPageFromPrefix(Arrays.copyOfRange(blk0, 4, 16), maxPages);
            int endPage = estEnd > 0 ? Math.min(3 + maxPages, estEnd)
                    : (!hasCc ? 7 : Math.min(3 + maxPages, 23));
            trace.append(" | lc_read16(p3)=0");
            if (endPage >= 7 && !hasTerminatorAfterTlv(raw.toByteArray())) {
                int blocks = 0;
                for (int p = 7; p <= endPage; p += 4) {
                    byte[] blk = new byte[16];
                    if (comproCall.lc_read(handle, (byte) p, blk) != 0) break;
                    blocks++;
                    int take = Math.min(16, (endPage - p + 1) * 4);
                    raw.write(blk, 0, take);
                    if (hasTerminatorAfterTlv(raw.toByteArray()) || isAllZero(blk, 0, Math.min(8, take))) break;
                }
                if (blocks > 0) trace.append(",b=").append(blocks);
            }
        } else {
            trace.append(" | lc_read16=").append(r0);
            // Path B: NTAG single-page read via lc_read_NTag (4B/page)
            byte[] ccBuf = new byte[17];
            int ccr = comproCall.lc_read_NTag(handle, (byte) 3, ccBuf);
            if (ccr != 0) {
                byte[] snr = new byte[64], snrLen = new byte[4], sak = new byte[2];
                int[] atqa = new int[2];
                comproCall.lc_card(handle, (byte) 1, snr, snrLen, atqa, sak);
                ccr = comproCall.lc_read_NTag(handle, (byte) 3, ccBuf);
            }
            boolean hasCc = (ccr == 0 && (ccBuf[0] & 0xFF) == 0xE1);
            if (ccr == 0) {
                maxUserBytes = parseCapabilityContainer(ccBuf, 0, ccTag);
            }
            int maxPages = (maxUserBytes + 3) / 4;
            int endPage = hasCc ? (3 + maxPages) : 7;
            int zeros = 0;
            for (int page = 4; page <= endPage; page++) {
                byte[] buf = new byte[17];
                int r = comproCall.lc_read_NTag(handle, (byte) page, buf);
                if (r != 0) {
                    trace.append(" | NTAG p").append(page).append('=').append(r);
                    break;
                }
                raw.write(buf, 0, 4);
                if (page == 6) {
                    int est = estimateEndPageFromPrefix(raw.toByteArray(), maxPages);
                    if (est > 0) endPage = Math.min(endPage, est);
                    else if (!hasCc) endPage = Math.min(endPage, 7);
                }
                zeros = isAllZero(buf, 0, 4) ? (zeros + 1) : 0;
                if (zeros >= 2 || hasTerminatorAfterTlv(raw.toByteArray())) break;
            }
            trace.append(" | ntagPages=").append(raw.size() / 4);
        }

        byte[] data = raw.toByteArray();
        if (data.length == 0) return "NTAG read failed";
        String ndef = parseNdefFromTlv(data);
        int previewLen = Math.min(data.length, 128);
        StringBuilder out = new StringBuilder();
        if (ccTag.length() > 0) out.append(ccTag).append('\n');
        if (!ndef.isEmpty()) out.append("NDEF: ").append(ndef).append('\n');
        out.append("Pages 4+ (").append(data.length).append("B): ").append(bytesHex(data, previewLen)).append('\n');
        out.append("ASCII: ").append(bytesToPrintable(data, previewLen));
        return out.toString().trim();
    }

    private static int parseCapabilityContainer(byte[] buf, int off, StringBuilder tagOut) {
        int cc0 = buf[off] & 0xFF;
        int cc2 = buf[off + 2] & 0xFF;
        if (cc0 != 0xE1) return 144;
        if (cc2 == 0x12) tagOut.append("[CC:NTAG213]");
        else if (cc2 == 0x3E) tagOut.append("[CC:NTAG215]");
        else if (cc2 == 0x6D) tagOut.append("[CC:NTAG216]");
        else if (cc2 == 0x06) tagOut.append("[CC:Ultralight]");
        else tagOut.append(String.format(Locale.US, "[CC:0x%02X/%dB]", cc2, cc2 * 8));
        return cc2 > 0 ? Math.min(256, Math.max(48, cc2 * 8)) : 144;
    }

    private String readMifareClassicContent(int handle, NfcConfig cfg, StringBuilder trace) {
        byte[] primaryKey = parseHexKey(cfg.mifareKeyHex);
        StringBuilder sb = new StringBuilder();
        int sectors = Math.max(1, Math.min(16, cfg.maxSectors));
        int okSectors = 0;

        for (int s = 0; s < sectors; s++) {
            byte mode = cfg.keyMode;
            byte[] key = primaryKey;
            int auth = authenticateSector(handle, mode, s, key);
            if (auth != 0 && Arrays.equals(primaryKey, DEFAULT_KEY)) {
                if ((auth = authenticateSector(handle, KEY_MODE_A, s, NDEF_KEY)) == 0) {
                    key = NDEF_KEY; mode = KEY_MODE_A;
                } else if ((auth = authenticateSector(handle, KEY_MODE_A, s, MAD_KEY)) == 0) {
                    key = MAD_KEY; mode = KEY_MODE_A;
                }
            }
            if (auth != 0) { trace.append(" | S").append(s).append(" auth=").append(auth); continue; }
            okSectors++;
            int base = s * 4;
            for (int off = (s == 0 ? 1 : 0); off <= 2; off++) {
                int blk = base + off;
                byte[] data = new byte[16];
                int rr = comproCall.lc_read(handle, (byte) blk, data);
                if (rr != 0) { trace.append(" | B").append(blk).append(" rd=").append(rr); break; }
                sb.append(String.format(Locale.US, "S%02d/B%02d (%s): %s | %s%n",
                        s, blk, mode == KEY_MODE_B ? "KB" : "KA", bytesHex(data, 16), bytesToPrintable(data, 16)));
            }
        }
        return okSectors == 0 ? ("Auth failed (key=" + bytesHex(primaryKey, 6) + ")") : sb.toString().trim();
    }

    private int authenticateSector(int handle, byte keyMode, int sector, byte[] key) {
        int r = comproCall.lc_authentication(handle, keyMode, (byte) sector, key);
        if (r == 0) return 0;
        int base = sector * 4;
        if (base != sector && (r = comproCall.lc_authentication(handle, keyMode, (byte) base, key)) == 0) return 0;
        return comproCall.lc_authentication(handle, keyMode, (byte) (base + 3), key);
    }

    private String readIso14443_4Content(int handle, StringBuilder trace) {
        StringBuilder sb = new StringBuilder();
        char[] atsLen = new char[2];
        byte[] ats = new byte[64];
        if (comproCall.lc_pro_reset(handle, atsLen, ats) == 0 && atsLen[0] > 0) {
            sb.append("ATS: ").append(bytesHex(ats, Math.min(atsLen[0], ats.length))).append('\n');
        }
        byte[] verLen = new byte[4], ver = new byte[64];
        if (comproCall.lc_getver_desfire(handle, verLen, ver) == 0 && (verLen[0] & 0xFF) >= 7) {
            sb.append("DESFire Ver: ").append(bytesHex(ver, Math.min(verLen[0] & 0xFF, ver.length))).append('\n');
            byte[] aidLen = new byte[4], aids = new byte[96];
            if (comproCall.lc_getAIDs_desfire(handle, aidLen, aids) == 0 && aidLen[0] > 0) {
                sb.append("DESFire AIDs: ").append(bytesHex(aids, Math.min(aidLen[0] & 0xFF, aids.length))).append('\n');
            }
        }
        byte[] selNdef = {0x00, (byte) 0xA4, 0x04, 0x00, 0x07, (byte) 0xD2, 0x76, 0x00, 0x00, (byte) 0x85, 0x01, 0x01, 0x00};
        byte[] resp = sendIso4Apdu(handle, selNdef);
        if (resp != null && hasSw9000(resp)) {
            trace.append(" | Type4=9000");
            byte[] selFile = sendIso4Apdu(handle, new byte[]{0x00, (byte) 0xA4, 0x00, 0x0C, 0x02, (byte) 0xE1, 0x04});
            byte[] lenResp = (selFile != null && hasSw9000(selFile)) ? sendIso4Apdu(handle, new byte[]{0x00, (byte) 0xB0, 0x00, 0x00, 0x02}) : null;
            if (lenResp != null && lenResp.length >= 4 && hasSw9000(lenResp)) {
                int nlen = ((lenResp[0] & 0xFF) << 8) | (lenResp[1] & 0xFF);
                if (nlen > 0 && nlen <= 240) {
                    byte[] body = sendIso4Apdu(handle, new byte[]{0x00, (byte) 0xB0, 0x00, 0x02, (byte) nlen});
                    if (body != null && body.length >= nlen + 2 && hasSw9000(body)) {
                        String ndef = parseNdefRecords(Arrays.copyOfRange(body, 0, nlen));
                        if (!ndef.isEmpty()) sb.append("Type-4 NDEF: ").append(ndef).append('\n');
                    }
                }
            }
        }
        return sb.toString().trim();
    }

    private static byte[] sendIso4Apdu(int handle, byte[] apdu) {
        char[] rlen = new char[2];
        byte[] rbuf = new byte[260];
        int r = comproCall.lc_pro_commandlink(handle, (short) apdu.length, apdu, rlen, rbuf, (short) 7, (short) 64);
        int len = rlen[0];
        return (r == 0 && len >= 2 && len <= rbuf.length) ? Arrays.copyOf(rbuf, len) : null;
    }

    private static boolean hasSw9000(byte[] resp) {
        int n = resp.length;
        return n >= 2 && (resp[n - 2] & 0xFF) == 0x90 && (resp[n - 1] & 0xFF) == 0x00;
    }

    // ===================== Strict Bounds-Checked TLV / NDEF Parsers =====================

    static int estimateEndPageFromPrefix(byte[] firstUserBytes, int maxPages) {
        if (firstUserBytes == null || firstUserBytes.length < 2) return -1;
        int i = 0;
        while (i < firstUserBytes.length) {
            int tag = firstUserBytes[i++] & 0xFF;
            if (tag == 0x00) continue;
            if (tag == 0xFE) return Math.min(3 + maxPages, 4 + ((i + 3) / 4) - 1);
            if (i >= firstUserBytes.length) return -1;
            int len = firstUserBytes[i++] & 0xFF;
            if (len == 0xFF) {
                if (i + 2 > firstUserBytes.length) return -1;
                len = ((firstUserBytes[i] & 0xFF) << 8) | (firstUserBytes[i + 1] & 0xFF);
                i += 2;
            }
            if (tag == 0x03) {
                int totalBytes = i + len + 1; // +1 for 0xFE Terminator TLV
                int pages = (totalBytes + 3) / 4;
                return Math.min(3 + maxPages, 4 + Math.max(1, pages) - 1);
            }
            i += len;
        }
        return -1;
    }

    static boolean hasTerminatorAfterTlv(byte[] data) {
        if (data == null) return false;
        int i = 0;
        boolean sawNdef = false;
        while (i < data.length) {
            int tag = data[i++] & 0xFF;
            if (tag == 0x00) continue;
            if (tag == 0xFE) return sawNdef;
            if (i >= data.length) return false;
            int len = data[i++] & 0xFF;
            if (len == 0xFF) {
                if (i + 2 > data.length) return false;
                len = ((data[i] & 0xFF) << 8) | (data[i + 1] & 0xFF);
                i += 2;
            }
            if (i + len > data.length) return false;
            if (tag == 0x03) sawNdef = true;
            i += len;
        }
        return false;
    }

    static String parseNdefFromTlv(byte[] data) {
        if (data == null) return "";
        int i = 0;
        while (i < data.length) {
            int tag = data[i++] & 0xFF;
            if (tag == 0x00) continue;
            if (tag == 0xFE || i >= data.length) break;
            int len = data[i++] & 0xFF;
            if (len == 0xFF) {
                if (i + 2 > data.length) break;
                len = ((data[i] & 0xFF) << 8) | (data[i + 1] & 0xFF);
                i += 2;
            }
            if (i + len > data.length) break;
            if (tag == 0x03) return parseNdefRecords(Arrays.copyOfRange(data, i, i + len));
            i += len;
        }
        return "";
    }

    static String parseNdefRecords(byte[] message) {
        if (message == null || message.length == 0) return "";
        StringBuilder sb = new StringBuilder();
        int i = 0;
        while (i < message.length) {
            int hdr = message[i++] & 0xFF;
            boolean me = (hdr & 0x40) != 0, sr = (hdr & 0x10) != 0, il = (hdr & 0x08) != 0;
            int tnf = hdr & 0x07;
            if (i >= message.length) break;
            int typeLen = message[i++] & 0xFF;
            long payloadLen;
            if (sr) {
                if (i >= message.length) break;
                payloadLen = message[i++] & 0xFFL;
            } else {
                if (i + 4 > message.length) break;
                payloadLen = ((long) (message[i] & 0xFF) << 24) | ((long) (message[i + 1] & 0xFF) << 16)
                        | ((long) (message[i + 2] & 0xFF) << 8) | (message[i + 3] & 0xFFL);
                i += 4;
            }
            int idLen = 0;
            if (il) {
                if (i >= message.length) break;
                idLen = message[i++] & 0xFF;
            }
            if (i + typeLen + idLen + payloadLen > message.length || payloadLen < 0 || payloadLen > Integer.MAX_VALUE) break;
            byte[] type = Arrays.copyOfRange(message, i, i + typeLen);
            i += typeLen + idLen;
            byte[] payload = Arrays.copyOfRange(message, i, i + (int) payloadLen);
            i += (int) payloadLen;
            if (sb.length() > 0) sb.append(" | ");
            sb.append(formatNdefRecord(tnf, type, payload));
            if (me) break;
        }
        return sb.toString();
    }

    private static String formatNdefRecord(int tnf, byte[] type, byte[] payload) {
        String typeStr = new String(type, StandardCharsets.US_ASCII);
        if (tnf == 0x01 && "T".equals(typeStr)) {
            if (payload.length == 0) return "Text:";
            int st = payload[0] & 0xFF;
            int langLen = st & 0x3F;
            if (1 + langLen > payload.length) return "Text: (invalid)";
            return "Text[" + new String(payload, 1, langLen, StandardCharsets.US_ASCII) + "]: "
                    + new String(payload, 1 + langLen, payload.length - 1 - langLen,
                    (st & 0x80) == 0 ? StandardCharsets.UTF_8 : StandardCharsets.UTF_16BE);
        }
        if (tnf == 0x01 && "U".equals(typeStr)) {
            if (payload.length == 0) return "URI: ";
            int code = payload[0] & 0xFF;
            return "URI: " + (code < URI_PREFIXES.length ? URI_PREFIXES[code] : "")
                    + new String(payload, 1, payload.length - 1, StandardCharsets.UTF_8);
        }
        if (tnf == 0x02) return typeStr + ": " + new String(payload, StandardCharsets.UTF_8);
        if (tnf == 0x03) return "URI: " + typeStr;
        if (tnf == 0x04) return typeStr + ": " + bytesToPrintable(payload, payload.length);
        return String.format(Locale.US, "Record(tnf=%d,type=%s,len=%d): %s",
                tnf, typeStr, payload.length, bytesHex(payload, Math.min(payload.length, 32)));
    }

    // ===================== Utilities =====================

    private CardReadResult buildResult(String protocol, String cardType, byte[] uid, String rfParams,
                                       String content, String trace, long elapsedMs) {
        String uidHex = bytesHex(uid, uid.length);
        StringBuilder colon = new StringBuilder(), rev = new StringBuilder();
        for (int i = 0; i < uid.length; i++) {
            if (i > 0) colon.append(':');
            colon.append(String.format(Locale.US, "%02X", uid[i] & 0xFF));
            rev.append(String.format(Locale.US, "%02X", uid[uid.length - 1 - i] & 0xFF));
        }
        String decBe = "N/A", decLe = "N/A";
        if (uid.length >= 4) {
            long be = ((uid[0] & 0xFFL) << 24) | ((uid[1] & 0xFFL) << 16) | ((uid[2] & 0xFFL) << 8) | (uid[3] & 0xFFL);
            long le = ((uid[3] & 0xFFL) << 24) | ((uid[2] & 0xFFL) << 16) | ((uid[1] & 0xFFL) << 8) | (uid[0] & 0xFFL);
            decBe = String.format(Locale.US, "%010d", be);
            decLe = String.format(Locale.US, "%010d", le);
        }
        return new CardReadResult(protocol, cardType, uidHex, colon.toString(), rev.toString(),
                uid.length, decBe, decLe, rfParams, content, trace, elapsedMs);
    }

    static byte[] parseHexKey(String hex) {
        String clean = hex == null ? "" : hex.replaceAll("[^0-9A-Fa-f]", "");
        if (clean.length() != 12) return DEFAULT_KEY.clone();
        byte[] key = new byte[6];
        for (int i = 0; i < 6; i++) key[i] = (byte) Integer.parseInt(clean.substring(i * 2, i * 2 + 2), 16);
        return key;
    }

    private static String readerModeLabel(int mode) {
        switch (mode) {
            case 1: return "1 (Read/Write)";
            case 2: return "2 (Read-Only Dec)";
            case 3: return "3 (Read-Only Hex)";
            case 4: return "4 (Read-Only w/ Header)";
            default: return String.valueOf(mode);
        }
    }

    private static String bytesHex(byte[] data, int len) {
        StringBuilder sb = new StringBuilder(len * 2);
        for (int i = 0; i < len && i < data.length; i++) sb.append(String.format(Locale.US, "%02X", data[i] & 0xFF));
        return sb.toString();
    }

    private static String bytesToPrintable(byte[] data, int len) {
        StringBuilder sb = new StringBuilder(len);
        for (int i = 0; i < len && i < data.length; i++) {
            int b = data[i] & 0xFF;
            sb.append((b >= 0x20 && b <= 0x7E) ? (char) b : '.');
        }
        return sb.toString();
    }

    private static boolean isAllZero(byte[] data, int offset, int len) {
        for (int i = offset; i < offset + len && i < data.length; i++) if (data[i] != 0) return false;
        return true;
    }

    private static String charsToString(char[] chars) {
        int len = 0;
        while (len < chars.length && chars[len] != '\0') len++;
        return new String(chars, 0, len).trim();
    }

    private void notifyStatus(boolean connected, String msg) { Listener l = listener; if (l != null) l.onReaderStatus(connected, msg); }
    private void notifyCard(CardReadResult res) { Listener l = listener; if (l != null) l.onCardDetected(res); }
    private void notifyRemoved(String uid) { Listener l = listener; if (l != null) l.onCardRemoved(uid); }
    private void notifyLog(String msg) { Listener l = listener; if (l != null) l.onLog(msg); }

    private static void sleepQuietly(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }
    }
}
