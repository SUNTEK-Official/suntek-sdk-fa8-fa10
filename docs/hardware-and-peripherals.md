# Hardware & Peripherals Integration Guide

Hardware integration notes for SUNTEK **FA8** and **FA10** Android 14 biometric access terminals (`suntek-face-sdk-v2.1.0.jar` + standard Android APIs).

---

## 1. GPIO, Relay, Light & USB Power Pin Map (`GpioPin`)

All pin indices defined in `com.suntek.face.sdk.GpioPin`:

| Constant | Index | Category | Notes |
| :--- | :---: | :--- | :--- |
| `GPIO_1` .. `GPIO_15` | `0` .. `14` | General-purpose / Door sensor I/O | Supports `GpioMode.INPUT` / `GpioMode.OUTPUT` and `Callbacks.GpioListener`; on FA10, `GPIO_1..GPIO_5` (`0..4`) are enabled by default |
| `LIGHT_RED` | `15` | Status LED (Red) | Also `LightType.RED`; GPIO on/off backed (`read=0` or `255`) |
| `LIGHT_GREEN` | `16` | Status LED (Green) | Also `LightType.GREEN`; GPIO on/off backed (`read=0` or `255`) |
| `LIGHT_BLUE` | `17` | Status LED (Blue) | Also `LightType.BLUE`; check `isLightSupported(LightType.BLUE)` first (no channel on FA10/FA8) |
| `LIGHT_WHITE` | `18` | White Fill Light | Also `LightType.WHITE`; PWM dimming `0..255` (confirmed on FA10 & FA8) |
| `LIGHT_INFRARED` | `19` | IR Fill Light | Also `LightType.INFRARED`; PWM dimming `0..255` (supported on FA10; check `isLightSupported`) |
| `RELAY` | `20` | Access Control Relay | Lock control (`HIGH` = energized, `LOW` = released); prefer `pulseRelayAsync()` |
| `BELL` | `21` | Bell Output | Model/harness dependent; query `isGpioSupport(GpioPin.BELL)` |
| `CASHBOX_0`, `CASHBOX_1` | `22`, `23` | Cashbox Output | Model dependent (`CASHBOX_0` disabled on FA10 access terminal) |
| `LIGHT_BOARD_BLUE` | `24` | Onboard Top Blue LED | Logic-level GPIO (`writeGpio` `HIGH`/`LOW`) |
| `USB_1` .. `USB_3` | `25` .. `27` | USB Port Power Controls | Enabled on FA10 |
| `LIGHT_BOARD_RED` | `28` | Onboard Top Red LED | Logic-level GPIO (`writeGpio` `HIGH`/`LOW`) |
| `LIGHT_CAMERA_EXTERNAL_INFRARED` | `29` | External Camera IR | Check `isGpioSupport(pin)` before driving |
| `LIGHT_BOARD_YELLOW` | `30` | Onboard Top Yellow LED | Logic-level GPIO (`writeGpio` `HIGH`/`LOW`) |
| `PCIE_NET_POWER` | `31` | PCIe / 4G Module Power | Check `isGpioSupport(pin)` before toggling |
| `USB_4` .. `USB_10` | `32` .. `38` | Extended USB Port Power | `USB_4` (`32`) enabled on FA10 |

> [!TIP]
> Always check `device.isGpioSupport(pin)` / `device.isLightSupported(light)` at startup rather than hardcoding hardware assumptions across product batches.

---

## 2. Fill Lights & Indicator LEDs (`LightType`)

Terminals separate PWM-controlled camera fill lights from logic-level onboard indicators:

- **White (`LightType.WHITE`, pin `18`) & Infrared (`LightType.INFRARED`, pin `19`)**:
  - Controlled via `device.setLightBrightness(LightType, 0..255)` / `device.getLightBrightness(LightType)`.
  - On **FA10**, both `WHITE` and `INFRARED` support full `0..255` PWM dimming and exact readback.
  - On **FA8** (verified on legacy batches; re-verify after unified firmware migration), `WHITE` (`18`) `0..255` dimming is physically present while `RED` (`15`), `GREEN` (`16`), `BLUE` (`17`), and visible IR behavior can differ by optical module SKU.
- **Red (`LightType.RED`, pin `15`) & Green (`LightType.GREEN`, pin `16`)**:
  - Backed by on/off GPIO channels: writing `0` sets off (`getLightBrightness` returns `0`), writing `1..255` sets on (`getLightBrightness` returns `255`).
- **Onboard Top LEDs (`LIGHT_BOARD_BLUE=24`, `LIGHT_BOARD_RED=28`, `LIGHT_BOARD_YELLOW=30`)**:
  - Controlled via `device.writeGpio(pin, GpioState.HIGH / GpioState.LOW)` (no PWM dimming).

---

## 3. Dual Camera (RGB + IR) Integration

Standard Android `android.hardware.camera2` APIs drive both image sensors concurrently:

- **FA10 Verified Configuration**:
  - `Camera 0` (RGB visible-light sensor) and `Camera 1` (Near-IR liveness sensor) both open simultaneously at up to **`1920x1080` (`30 fps`)** (portrait terminal display outputs `1080x1920` after sensor rotation).
  - Lower preset steps (`1280x960`, `1280x720`, `640x480`) are also supported for reduced NPU/CPU bandwidth.
- **Rotation & Mirror Properties**:
  - Query `device.getCameraAiRotation()` and `device.isCameraMirrorEnabled()` directly from `SuntekFaceDevice` (backed by `persist.suntek.settings.camera_ai_rotation` — e.g. `270` degrees on tested FA10 — and `persist.suntek.settings.camera_mirror`, with zero reflection needed in app code).
  - When rendering to `TextureView`, apply center-pivot `Matrix` scaling + `postRotate(...)` + horizontal/vertical `postScale(...)` matching your display orientation (`DualCameraPanel.java` in `sample-android/` contains a complete reference implementation).
- **Lifecycle Caution**:
  - Close `CameraCaptureSession` and `CameraDevice` asynchronously in a background `HandlerThread`, wait for completion callbacks, and release preview `Surface` objects cleanly before switching resolutions or destroying the UI.

---

## 4. Audio & Voice Intercom (`AudioManager` / `AudioTrack` / `AudioRecord`)

Audio uses standard Android SDK APIs (`MODIFY_AUDIO_SETTINGS`, `RECORD_AUDIO`):

- **Speaker & Voice Routing**:
  - Switching `AudioManager.setMode(MODE_IN_COMMUNICATION)` or calling `setCommunicationDevice()` on Android 12+ (`API 31+`) can stall Binder/AudioFlinger briefly; always run routing changes on a background worker thread (`AudioRouteWorker` in `AudioPanel.java`) and restore the captured baseline route on exit.
  - Tested FA10 units have a single built-in speaker (no earpiece handset); if no Bluetooth/wired headset is attached, `isSpeakerphoneOn()` remains active.
- **Reliable `AudioTrack` Playback**:
  - Use **`AudioTrack.MODE_STREAM`** with chunked blocking `write()` and wait for `getPlaybackHeadPosition() >= totalFrames` before calling `stop()`/`release()` to avoid premature tail cutoff or uninitialized track failures seen with `MODE_STATIC`.
- **AEC / NS Probing**:
  - Probe `AcousticEchoCanceler.isAvailable()` and `NoiseSuppressor.isAvailable()` at runtime rather than assuming hardware DSP pre-processing is enabled; attach them conditionally to your `AudioRecord.getAudioSessionId()` when available or apply software AEC/NS in VoIP engines.

---

## 5. Serial / RS485, Wiegand & Bluetooth

- **UART / RS485**:
  - Tested FA10 units expose `/dev/ttyS0`, `/dev/ttyS1`, `/dev/ttyS3`, `/dev/ttyS6`, `/dev/ttyS7` (symlinked to `/dev/ttyXS*`, mode `0777` `crwxrwxrwx`).
  - Standard Java `FileInputStream` on a blocking tty fd can stall indefinitely when no bytes arrive; configure baud rate / 8N1 / raw mode via `termios` JNI or open with `Os.open(path, OsConstants.O_RDWR | OsConstants.O_NONBLOCK, 0)` in diagnostics.
- **Wiegand Input / Output**:
  - Supports `WiegandFormat.WIEGAND_26` and `WiegandFormat.WIEGAND_34`. On `20261204` firmware, dual-channel Wiegand I/O stays ready concurrently (`setWiegandMode` returns `true` and `readWiegandMode` returns `UNKNOWN(-1)` without requiring mode switching).
  - Prefer `device.startWiegandReader(callback)` / `device.stopWiegandReader()` over raw loops.
- **Bluetooth Permission Guard**:
  - On Android 12+ (`API 31+`), guard Bluetooth status queries behind `BLUETOOTH_CONNECT` runtime permission before calling `BluetoothAdapter.getState()`.

---

## 6. Integrated USB/UART NFC Reader & Barcode / QR Scanner Reference

Standard Android `android.hardware.nfc` (`NfcAdapter`) is not built into tested FA10 hardware. Instead, card readers and 2D barcode/QR scanners connect over **USB** or **UART** (`RS485`), leaving `sdk/suntek-face-sdk-v2.1.0.jar` 100% pure with zero third-party peripheral blobs. `sample-android/` demonstrates full peripheral integration in `NfcScanPanel.java`, `NfcReaderEngine.java`, and `BarcodeScannerAnalyzer.java`.

### Verified FA10 Peripheral Hardware

| Peripheral | Connection | Verified USB VID:PID / Interface | Notes |
| :--- | :--- | :--- | :--- |
| **Contactless NFC Card Reader** | Internal USB (optional UART `/dev/ttyS*`) | `0483:4C43` (Firmware `M13-PRO-COMU-00-00 V1.9.74.c`) | Driven in `sample-android/` via optional `app/libs/lc.jar` + `libcomPro.so` (`arm64-v8a` / `armeabi-v7a`) |
| **2D Barcode / QR Scanner** | Internal USB HID Keyboard Wedge (or UART) | `060E:16C7` (`InputDevice` / `/dev/ttyS*`) | Supports AIM symbology IDs (when scanner prefix is enabled), UTF-8 payloads, `ENTER`/`TAB` terminators |

> [!NOTE]
> Declare `<uses-feature android:name="android.hardware.usb.host" android:required="false" />` in `AndroidManifest.xml` when enumerating `UsbManager` devices, and retain `-keep class lc.** { *; }` in ProGuard rules if you include `lc.jar` + `libcomPro.so` in your own release build.

### NFC Protocol & Latency Tuning (`NfcReaderEngine.java`)

Each native USB control transfer on `libcomPro.so` incurs ~45–50 ms hardware round-trip overhead. To achieve low-latency polling and eliminate multi-second stalls on live terminals, `NfcReaderEngine` applies four key engineering patterns:

| Tuning Practice | Implementation in `NfcReaderEngine.java` | Why It Matters |
| :--- | :--- | :--- |
| **ISO 14443-A Fast Path by Default** | Enable ISO 14443-A only at `200 ms` poll interval; skip `lc_rfReset()` on single-protocol polls | Avoids extra RF reset and ISO 14443-B / 15693 / FeliCa idle timeouts on every cycle |
| **Persistent Handle + Direct `lc_card()`** | Keep `lc_init_ex()` handle open across polls; call `lc_card()` directly and return `null` immediately on miss | Avoids slow fallback polling when no card is on the antenna or a card leaves at the RF edge |
| **UID Deduplication Before EEPROM Read** | Check `isDuplicatePresent(uidHex, skipDup, cooldownMs)` right after UID detection | Prevents re-reading user pages/sectors while the same card stays presented during cooldown |
| **Block Read + Strict `0xFE` TLV NDEF Parsing** | Try 16-byte `lc_read(handle, 3, blk0)` first; fall back to bounded `lc_read_NTag()` pages + `estimateEndPageFromPrefix()` + `hasTerminatorAfterTlv()` | Cuts Type-2 (NTAG213/215/216) round-trips, caps non-NDEF reads to 4 pages, and avoids fixed-buffer trailing-character corruption |
| **DESFire AID Gating** | Only call `lc_getAIDs_desfire()` when `lc_getver_desfire()` returns `>= 7` version bytes | Skips wasted USB transfers on phone HCE / Type-4 tags returning a single `0x00` byte |

#### Example: Trigger Door Unlock from NFC Detection

```java
// Initialize once (native library loads on NfcReaderEngine's worker thread)
NfcReaderEngine nfcEngine = new NfcReaderEngine(new NfcReaderEngine.Listener() {
    @Override public void onStatusChanged(boolean online, String message) { /* Update UI badge */ }

    @Override public void onCardDetected(NfcReaderEngine.CardReadResult result) {
        // Dispatched on worker thread; verify whitelist UID then unlock safely via SDK
        if (SuntekFaceDevice.isAvailable() && isAuthorizedUid(result.uidHex)) {
            SuntekFaceDevice.getInstance().pulseRelayAsync(1500L, null);
        }
    }

    @Override public void onCardRemoved(String lastUidHex) { /* Clear card indicator */ }
    @Override public void onLog(String message) { /* Append diagnostic log */ }
});
```

### Barcode / QR Scanner Integration (`BarcodeScannerAnalyzer.java`)

- **USB HID Keyboard Wedge**: Intercept `KeyEvent` (`ACTION_DOWN` and `ACTION_MULTIPLE`) inside `Activity.dispatchKeyEvent()`, measure inter-character frame latency from the first keystroke (`SystemClock.elapsedRealtimeNanos()`), and flush on `ENTER` / `NUMPAD_ENTER` (and optionally `TAB`) or idle timeout (`120 ms` / `200 ms`).
- **UART Scanner Mode**: Open `/dev/ttyS*` non-blocking via `Os.open(..., O_RDWR | O_NONBLOCK)` and flush frames cleanly after an idle gap (`120 ms`).
- **Payload & Performance Metrics**: `BarcodeScannerAnalyzer.analyze()` extracts optional AIM Symbology identifiers (`]Q1` QR Code, `]C1` GS1-128, `]E0` EAN-13, `]d2` DataMatrix, `]e0` PDF417), validates GS1 Mod-10 check digits (EAN-13 / UPC-A / EAN-8 / SSCC-18), estimates QR module version (`v1`–`v40`), classifies URLs / WeChat / Alipay payment codes / JSON / Wi-Fi URIs, and tracks `transferMs`, rolling `avgMs` / `minMs` / `maxMs`, and character rate (`chars/s`).

---

## 7. Optional System Telemetry (Linux Sysfs)

`SystemMonitorBar.java` in `sample-android/` demonstrates optional read-only sysfs telemetry (guarded gracefully if any node is absent on a specific kernel/board), reusing a fixed `byte[512]` read buffer and cached `ActivityManager.MemoryInfo` while skipping secondary core/NPU frequency nodes when collapsed:

- **CPU Usage**: `/proc/stat`
- **RAM Usage**: `ActivityManager.MemoryInfo`
- **NPU Load & Frequency (RK3576)**: `/sys/kernel/debug/rknpu/load`, `/sys/class/devfreq/*npu*/cur_freq`
- **Thermal Zones**: `/sys/class/thermal/thermal_zone*/type` and `temp` (milli-degrees Celsius, e.g., `soc-thermal`, `bigcore0-thermal`, `npu-thermal`, `gpu-thermal`)
