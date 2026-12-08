package com.suntek.face.demo;

import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * Analyzes barcode / QR scan latency, throughput, AIM symbology IDs (ISO/IEC 15424),
 * 1D GS1 Modulo-10 check digits, QR v1..v40 EC-M capacity estimates, and payload semantics.
 */
final class BarcodeScannerAnalyzer {
    // ISO/IEC 18004 EC-M capacities for QR v1..v40
    private static final int[] QR_M_NUM = {
            34, 63, 101, 149, 202, 255, 293, 365, 432, 513,
            604, 691, 796, 871, 991, 1082, 1212, 1346, 1500, 1600,
            1708, 1872, 2059, 2188, 2395, 2544, 2701, 2857, 3035, 3289,
            3486, 3693, 3909, 4134, 4343, 4588, 4775, 5039, 5313, 5596
    };
    private static final int[] QR_M_ALNUM = {
            20, 38, 61, 90, 122, 154, 178, 221, 262, 311,
            366, 419, 483, 528, 600, 656, 734, 816, 909, 970,
            1035, 1134, 1248, 1326, 1451, 1542, 1637, 1732, 1839, 1994,
            2113, 2238, 2369, 2506, 2632, 2780, 2894, 3054, 3220, 3391
    };
    private static final int[] QR_M_BYTE = {
            14, 26, 42, 62, 84, 106, 122, 152, 180, 213,
            251, 287, 331, 362, 412, 450, 504, 560, 624, 666,
            711, 779, 857, 911, 997, 1059, 1125, 1190, 1264, 1370,
            1452, 1538, 1628, 1722, 1809, 1911, 1989, 2099, 2213, 2331
    };

    static final class ScanAnalysis {
        final String rawInput, payload, aimId, symbology, specDetail, payloadKind, charset, terminator, sourceDevice;
        final int charLength, utf8ByteLength, totalScans;
        final double transferMs, charsPerSec, avgMs, minMs, maxMs, scansPerMin;
        final long intervalFromPrevMs;

        ScanAnalysis(String rawInput, String payload, String aimId, String symbology, String specDetail,
                     String payloadKind, String charset, int charLength, int utf8ByteLength,
                     double transferMs, double charsPerSec, long intervalFromPrevMs, String terminator,
                     String sourceDevice, int totalScans, double avgMs, double minMs, double maxMs, double scansPerMin) {
            this.rawInput = rawInput;
            this.payload = payload;
            this.aimId = aimId;
            this.symbology = symbology;
            this.specDetail = specDetail;
            this.payloadKind = payloadKind;
            this.charset = charset;
            this.charLength = charLength;
            this.utf8ByteLength = utf8ByteLength;
            this.transferMs = transferMs;
            this.charsPerSec = charsPerSec;
            this.intervalFromPrevMs = intervalFromPrevMs;
            this.terminator = terminator;
            this.sourceDevice = sourceDevice;
            this.totalScans = totalScans;
            this.avgMs = avgMs;
            this.minMs = minMs;
            this.maxMs = maxMs;
            this.scansPerMin = scansPerMin;
        }
    }

    private int totalScans = 0;
    private double sumMs = 0.0, minMs = Double.MAX_VALUE, maxMs = 0.0;
    private long firstScanAtMs = 0L, prevScanAtMs = 0L;

    synchronized void resetStats() {
        totalScans = 0;
        sumMs = 0.0;
        minMs = Double.MAX_VALUE;
        maxMs = 0.0;
        firstScanAtMs = 0L;
        prevScanAtMs = 0L;
    }

    synchronized ScanAnalysis analyze(
            String raw, boolean parseAimPrefix, long durationNanos, long nowElapsedMs,
            String terminator, String sourceDevice) {
        String safeRaw = raw == null ? "" : raw;
        String aimId = "", payload = safeRaw, aimSymbology = null;

        if (parseAimPrefix && safeRaw.length() >= 3 && safeRaw.charAt(0) == ']') {
            String candidate = safeRaw.substring(0, 3);
            String mapped = mapAimId(candidate);
            if (mapped != null) {
                aimId = candidate;
                aimSymbology = mapped;
                payload = safeRaw.substring(3);
            }
        }

        double ms = durationNanos > 0 ? (durationNanos / 1_000_000.0) : 0.0;
        double cps = payload.isEmpty() ? 0.0 : (payload.length() / ((ms > 0.0 ? ms : 0.1) / 1000.0));
        long intervalMs = prevScanAtMs > 0 ? Math.max(0L, nowElapsedMs - prevScanAtMs) : 0L;
        if (firstScanAtMs == 0L) firstScanAtMs = nowElapsedMs;
        prevScanAtMs = nowElapsedMs;

        totalScans++;
        if (ms > 0.0) {
            sumMs += ms;
            if (ms < minMs) minMs = ms;
            if (ms > maxMs) maxMs = ms;
        }
        double avg = (totalScans > 0 && sumMs > 0) ? (sumMs / totalScans) : ms;
        double minOut = (minMs == Double.MAX_VALUE) ? ms : minMs;
        double spm = totalScans == 1 ? 0.0 : (totalScans * 60_000.0 / Math.max(1000L, nowElapsedMs - firstScanAtMs));

        int utf8Len = payload.getBytes(StandardCharsets.UTF_8).length;
        String charset = detectCharset(payload);
        String[] sym = classifySymbology(payload, aimSymbology, aimId, charset, utf8Len);

        return new ScanAnalysis(safeRaw, payload, aimId, sym[0], sym[1], classifyPayload(payload),
                charset, payload.length(), utf8Len, ms, cps, intervalMs,
                terminator != null ? terminator : "Unknown",
                sourceDevice != null ? sourceDevice : "Unknown",
                totalScans, avg, minOut, maxMs, spm);
    }

    static String mapAimId(String aim) {
        if (aim == null || aim.length() != 3 || aim.charAt(0) != ']') return null;
        char mod = aim.charAt(2);
        switch (aim.charAt(1)) {
            case 'Q': return "QR Code (AIM " + aim + ")";
            case 'C': return mod == '1' ? "GS1-128 (AIM ]C1)" : "Code 128 (AIM " + aim + ")";
            case 'E': return mod == '4' ? "EAN-8 (AIM ]E4)" : (mod == '0' ? "EAN-13 / UPC-A (AIM ]E0)" : "EAN/UPC (AIM " + aim + ")");
            case 'A': return "Code 39 (AIM " + aim + ")";
            case 'I': return "ITF / Interleaved 2 of 5 (AIM " + aim + ")";
            case 'd': return "Data Matrix (AIM " + aim + ")";
            case 'L': return "PDF417 (AIM " + aim + ")";
            case 'z': return "Aztec Code (AIM " + aim + ")";
            case 'F': return "Codabar (AIM " + aim + ")";
            case 'G': return "Code 93 (AIM " + aim + ")";
            case 'e': return "GS1 DataBar (AIM " + aim + ")";
            default: return null;
        }
    }

    private static String[] classifySymbology(String payload, String aimSym, String aimId, String charset, int utf8Len) {
        if (aimSym != null) {
            String detail = aimId.startsWith("]Q") ? (estimateQrSpec(payload, charset, utf8Len) + " | ISO/IEC 18004")
                    : (aimId.startsWith("]E") ? verifyGs1Detail(payload)
                    : ("AIM ISO/IEC 15424 (" + aimId + "), " + payload.length() + " chars"));
            return new String[]{aimSym, detail};
        }
        if (payload.isEmpty()) return new String[]{"Empty", "0 chars"};
        if (isDigits(payload)) {
            int n = payload.length();
            if (n == 13 && isValidGs1Mod10(payload)) return new String[]{"EAN-13 (1D)", "13 digits, GS1 Mod-10 check OK"};
            if (n == 12 && isValidGs1Mod10(payload)) return new String[]{"UPC-A (1D)", "12 digits, GS1 Mod-10 check OK"};
            if (n == 8 && isValidGs1Mod10(payload)) return new String[]{"EAN-8 / UPC-E (1D)", "8 digits, GS1 Mod-10 check OK"};
            if (n == 14 && isValidGs1Mod10(payload)) return new String[]{"ITF-14 / GS1-14 (1D)", "14 digits, GS1 Mod-10 check OK"};
            if (n == 18 && isWeChatAuth(payload)) return new String[]{"QR / Code 128 (Payment Code)", estimateQrSpec(payload, charset, utf8Len) + " | 18-digit payment code"};
            if (n >= 16 && n <= 24 && isAlipayAuth(payload)) return new String[]{"QR / Code 128 (Payment Code)", estimateQrSpec(payload, charset, utf8Len) + " | " + n + "-digit payment code"};
            return new String[]{"Code 128 / ITF / Numeric (1D/2D)", n + " digits (no AIM ID) | " + estimateQrSpec(payload, charset, utf8Len)};
        }
        boolean looks2D = payload.contains("://") || payload.startsWith("WIFI:") || payload.startsWith("BEGIN:VCARD")
                || payload.startsWith("{") || payload.contains("\n") || utf8Len > payload.length() || payload.length() > 48;
        if (looks2D) return new String[]{"QR Code / 2D Matrix (Estimated)", estimateQrSpec(payload, charset, utf8Len)};
        if (payload.length() >= 4 && isCodabar(payload)) return new String[]{"Codabar / Code 128 (1D Estimated)", payload.length() + " chars (Codabar A-D)"};
        if (isCode39Charset(payload)) return new String[]{"Code 39 / Code 128 (1D Estimated)", payload.length() + " chars (Code 39/128 charset)"};
        return new String[]{"Code 128 / 2D (Estimated)", payload.length() + " chars | " + estimateQrSpec(payload, charset, utf8Len)};
    }

    static String estimateQrSpec(String payload, String charset, int utf8Len) {
        int[] table;
        String modeName;
        int len = payload.length();
        if ("Numeric".equals(charset)) { table = QR_M_NUM; modeName = "Numeric"; }
        else if (isQrAlphanumeric(payload)) { table = QR_M_ALNUM; modeName = "Alphanumeric"; }
        else { table = QR_M_BYTE; modeName = "Byte(" + charset + ")"; len = utf8Len; }
        for (int v = 0; v < table.length; v++) {
            if (len <= table[v]) {
                int ver = v + 1, mod = 17 + 4 * ver;
                return String.format(Locale.US, "Min QR v%d (%dx%d, EC-M, %s)", ver, mod, mod, modeName);
            }
        }
        return "Exceeds QR v40 (EC-M)";
    }

    static boolean isValidGs1Mod10(String digits) {
        if (!isDigits(digits) || digits.length() < 2) return false;
        int sum = 0, n = digits.length();
        for (int i = n - 2, pos = 1; i >= 0; i--, pos++) {
            int d = digits.charAt(i) - '0';
            sum += (pos % 2 == 1) ? (d * 3) : d;
        }
        return ((10 - (sum % 10)) % 10) == (digits.charAt(n - 1) - '0');
    }

    private static String verifyGs1Detail(String p) {
        return isDigits(p) ? (p.length() + " digits, Mod-10 check " + (isValidGs1Mod10(p) ? "OK" : "mismatch")) : (p.length() + " chars");
    }

    private static String classifyPayload(String p) {
        if (p.isEmpty()) return "Empty";
        if (isWeChatAuth(p)) return "WeChat Pay Auth Code";
        if (isAlipayAuth(p)) return "Alipay Auth Code";
        String low = p.toLowerCase(Locale.US);
        if (low.startsWith("http://") || low.startsWith("https://")) return "URL / Web Link";
        if (p.startsWith("WIFI:")) return "Wi-Fi Provisioning";
        if (p.startsWith("BEGIN:VCARD")) return "vCard Contact";
        if ((p.startsWith("{") && p.endsWith("}")) || (p.startsWith("[") && p.endsWith("]"))) return "JSON Structured Data";
        return isDigits(p) ? "Numeric ID / Serial" : "Text / Credential";
    }

    private static String detectCharset(String p) {
        if (p.isEmpty()) return "Empty";
        if (isDigits(p)) return "Numeric";
        for (int i = 0; i < p.length(); i++) if (p.charAt(i) > 0x7F) return "UTF-8";
        return "ASCII";
    }

    private static boolean isDigits(String s) {
        if (s.isEmpty()) return false;
        for (int i = 0; i < s.length(); i++) if (s.charAt(i) < '0' || s.charAt(i) > '9') return false;
        return true;
    }

    private static boolean isWeChatAuth(String p) {
        if (!isDigits(p) || p.length() != 18) return false;
        int pre = Integer.parseInt(p.substring(0, 2));
        return pre >= 10 && pre <= 15;
    }

    private static boolean isAlipayAuth(String p) {
        if (!isDigits(p) || p.length() < 16 || p.length() > 24) return false;
        int pre = Integer.parseInt(p.substring(0, 2));
        return pre >= 25 && pre <= 30;
    }

    private static boolean isQrAlphanumeric(String s) { return matchesTable(s, "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ $%*+-./:"); }
    private static boolean isCode39Charset(String s) { return matchesTable(s, "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ-. $/+%"); }

    private static boolean isCodabar(String s) {
        return "ABCD".indexOf(s.charAt(0)) >= 0 && "ABCD".indexOf(s.charAt(s.length() - 1)) >= 0
                && matchesTable(s.substring(1, s.length() - 1), "0123456789-$:/.+");
    }

    private static boolean matchesTable(String s, String table) {
        for (int i = 0; i < s.length(); i++) if (table.indexOf(s.charAt(i)) < 0) return false;
        return true;
    }
}
