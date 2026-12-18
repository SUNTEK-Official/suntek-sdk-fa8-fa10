# Hardware & Peripherals Integration Guide

Hardware interface mapping and peripheral integration guide for SUNTEK **FA8** and **FA10** Android 14 biometric access terminals (`suntek-face-sdk-v2.1.1.jar` + standard Android / Linux APIs).

---

## 1. External Hardware Interface & Pinout Map (FA8 & FA10)

Standard **FA8** and **FA10** units share the same external cable harness and internal USB peripheral layout:

### External Pigtail Connectors

| Interface | Connector / Terminal | Software Channel / SDK Constant | Access Method |
| :--- | :--- | :--- | :--- |
| **RS232 (Standard)** | `TX`, `RX`, `GND` | **`/dev/ttyS6`** (`-> /dev/ttyXS6`, permissions `0777`) | Standard Linux UART / `termios` (not in SDK JAR) |
| **RS485 *(Custom BOM Option Only)*** | `A+`, `B-` *(optional hardware variant)* | Custom UART variant *(standard units ship with RS232 only)* | Contact `support@suntekai.com` if ordering RS485 hardware |
| **5-Pin GPIO & Wiegand** | **Pin 1**: `GPIO4`<br>**Pin 2**: `GPIO5`<br>**Pin 3**: `GND`<br>**Pin 4**: `WGD1` (Data 1)<br>**Pin 5**: `WGD0` (Data 0) | **`GpioPin.GPIO_4`** (`3`)<br>**`GpioPin.GPIO_5`** (`4`)<br>Ground<br>Wiegand Data 1<br>Wiegand Data 0 | `SuntekFaceDevice`: `setGpioMode`, `readGpio`, `writeGpio`, `registerGpioListener`, `startWiegandReader`, `writeWiegand` |
| **3-Pin Door Relay** | `NO`, `COM`, `NC` | **`GpioPin.RELAY`** (`20`) | `SuntekFaceDevice`: `pulseRelayAsync`, `pulseRelay`, `writeGpio` |

> [!IMPORTANT]
> On FA8 / FA10 firmware, `GPIO_4` (`3`) and `GPIO_5` (`4`) boot in `GpioMode.OUTPUT (HIGH)`. When connecting dry-contact inputs (door magnetic sensor, exit button, tamper switch), call `device.setGpioMode(pin, GpioMode.INPUT)` first before reading levels or registering `Callbacks.GpioListener`.
>
> Relay contact behavior: at idle (`GpioState.LOW`, `0`), **`COM–NC`** is closed; when energized (`GpioState.HIGH`, `1`, or during `pulseRelayAsync`), **`COM–NO`** is closed.

### Internal USB Peripherals

| Peripheral | Bus / Interface | USB `VID:PID` | Integration Path |
| :--- | :--- | :--- | :--- |
| **Contactless NFC Card Reader** | Internal USB | `0483:4C43` | Reference JNI bridge in `sample-android/` (`app/libs/lc.jar` + `libcomPro.so`) |
| **2D Barcode / QR Scanner** | Internal USB HID Keyboard Wedge | `060E:16C7` | Standard Android `KeyEvent` / `InputDevice` |

---

## 2. Complete `GpioPin` Reference (`com.suntek.face.sdk.GpioPin`)

In addition to the external pigtail pins (`GPIO_4`, `GPIO_5`, `RELAY`), `GpioPin` defines general platform constants shared across board revisions:

| Constant | Index | Category | FA8 / FA10 Role |
| :--- | :---: | :--- | :--- |
| `GPIO_4`, `GPIO_5` | `3`, `4` | External 5-Pin Header (`Pin 1`, `Pin 2`) | External user I/O (`Pin 1=GPIO4`, `Pin 2=GPIO5`) |
| `GPIO_1` .. `GPIO_3` | `0` .. `2` | Board-level GPIO | Internal / board-reserved (`GPIO_1..3` present in DT, not wired to external 5-pin pigtail) |
| `GPIO_6` .. `GPIO_15` | `5` .. `14` | Platform-reserved GPIO | Check `device.isGpioSupport(pin)` before use |
| `LIGHT_RED`, `LIGHT_GREEN`, `LIGHT_BLUE` | `15`, `16`, `17` | Status LEDs | Maps to `LightType.RED`, `GREEN`, `BLUE` (`BLUE` optional) |
| `LIGHT_WHITE`, `LIGHT_INFRARED` | `18`, `19` | Fill Lights | Maps to `LightType.WHITE`, `INFRARED` (PWM `0..255`) |
| `RELAY` | `20` | 3-Pin Door Relay (`NO / COM / NC`) | Door lock output; prefer `pulseRelayAsync()` |
| `BELL` | `21` | Bell Output | Model/SKU dependent; query `isGpioSupport(pin)` |
| `CASHBOX_0`, `CASHBOX_1` | `22`, `23` | Cashbox Output | Board-framework reserved (not present on standard FA8/FA10) |
| `LIGHT_BOARD_BLUE` | `24` | Onboard Board Blue LED | Logic-level GPIO (`writeGpio` `HIGH`/`LOW`) |
| `USB_1` .. `USB_3` | `25` .. `27` | USB Port Power Controls | Internal USB power switches |
| `LIGHT_BOARD_RED` | `28` | Onboard Board Red LED | Logic-level GPIO (`writeGpio` `HIGH`/`LOW`) |
| `LIGHT_CAMERA_EXTERNAL_INFRARED` | `29` | External Camera IR | Check `isGpioSupport(pin)` before driving |
| `LIGHT_BOARD_YELLOW` | `30` | Onboard Board Yellow LED | Logic-level GPIO (`writeGpio` `HIGH`/`LOW`) |
| `PCIE_NET_POWER` | `31` | PCIe / 4G Module Power | Board-framework reserved; check `isGpioSupport(pin)` |
| `USB_4` .. `USB_10` | `32` .. `38` | Extended USB Port Power | Check `isGpioSupport(pin)` before driving |

> [!TIP]
> Always check `device.isGpioSupport(pin)` / `device.isLightSupported(light)` at startup rather than assuming every platform constant is physically wired on a given SKU.

---

## 3. Fill Lights & Indicator LEDs (`LightType`)

- **White (`LightType.WHITE`, pin `18`) & Infrared (`LightType.INFRARED`, pin `19`)**:
  - Controlled via `device.setLightBrightness(LightType, 0..255)` / `device.getLightBrightness(LightType)`.
  - Verify `device.isLightSupported(LightType.INFRARED)` at runtime on units with custom optical SKUs.
- **Red (`LightType.RED`, pin `15`) & Green (`LightType.GREEN`, pin `16`)**:
  - Backed by on/off GPIO channels: writing `0` sets off (`getLightBrightness` returns `0`), writing `1..255` sets on (`getLightBrightness` returns `255`).
- **Onboard Top LEDs (`LIGHT_BOARD_BLUE=24`, `LIGHT_BOARD_RED=28`, `LIGHT_BOARD_YELLOW=30`)**:
  - Controlled via `device.writeGpio(pin, GpioState.HIGH / GpioState.LOW)` (no PWM dimming).

---

## 4. Dual Camera (RGB + IR) Integration

Standard Android `android.hardware.camera2` APIs drive both image sensors concurrently:

- **Concurrent Sensors**: `Camera 0` (RGB visible-light sensor) and `Camera 1` (Near-IR liveness sensor) stream concurrently up to **`1920x1080` (`30 fps`)** (portrait displays render `1080x1920` after sensor rotation), with lower presets (`1280x960`, `1280x720`, `640x480`) available to reduce CPU/NPU load.
- **Rotation & Mirror Calibration**: Query `device.getCameraAiRotation()` and `device.isCameraMirrorEnabled()` directly from `SuntekFaceDevice` (backed by system orientation/mirror hints, zero hidden-API reflection needed). Apply matching center-pivot `Matrix` rotation and mirror scaling on `TextureView` (`DualCameraPanel.java` shows the full transform).
- **Lifecycle Caution**: Close `CameraCaptureSession` and `CameraDevice` sequentially on a background `HandlerThread` and wait for `onClosed()` before reopening or changing resolutions.

---

## 5. Audio & Voice Intercom (`AudioManager` / `AudioTrack` / `AudioRecord`)

Audio uses standard Android SDK APIs (`MODIFY_AUDIO_SETTINGS`, `RECORD_AUDIO`):

- **Speaker & Voice Routing**: Switching `AudioManager.setMode(MODE_IN_COMMUNICATION)` or calling `setCommunicationDevice()` on Android 12+ (`API 31+`) can briefly block AudioFlinger. Execute routing updates on a background worker thread and restore the initial route on teardown. Terminals use a built-in speaker (no handset earpiece), so keep speakerphone active unless a wired/Bluetooth headset is connected.
- **Reliable `AudioTrack` Playback**: Use **`AudioTrack.MODE_STREAM`** with chunked blocking `write()` and wait for `getPlaybackHeadPosition() >= totalFrames` before calling `stop()`/`release()`.
- **AEC / NS Probing**: Probe `AcousticEchoCanceler.isAvailable()` and `NoiseSuppressor.isAvailable()` against `AudioRecord.getAudioSessionId()` at runtime rather than assuming hardware DSP pre-processing is always active.

---

## 6. Serial (RS232), Wiegand & Bluetooth

### Standard External RS232 (`/dev/ttyS6`)

- **Standard Hardware**: External pigtail **`RS232` (`TX` / `RX` / `GND`)** maps to **`/dev/ttyS6`** (symlinked to `/dev/ttyXS6`, permissions `0777` `crwxrwxrwx`). Standard FA8 / FA10 shipments do **not** include RS485 (RS485 is a custom hardware option only).
- **SDK Scope**: RS232 serial communication is **not** wrapped in `suntek-face-sdk-v2.1.1.jar`; applications open `/dev/ttyS6` directly via standard Linux UART / `termios` JNI (configuring baud rate such as `9600` or `115200`, `8N1`, raw mode, `-echo`, `-crtscts`).
- **Avoid Blocking UI Reads**: Standard Java `FileInputStream` on a blocking tty fd stalls indefinitely when no bytes arrive; configure `VMIN`/`VTIME` in `termios` or open with `Os.open("/dev/ttyS6", OsConstants.O_RDWR | OsConstants.O_NONBLOCK, 0)` on a dedicated I/O thread.
- **Other UART Nodes**: `/dev/ttyS0`, `/dev/ttyS1`, `/dev/ttyS3`, `/dev/ttyS7` are internal/board-level serial ports; `/dev/ttyXS4` is reserved for Bluetooth.

### Wiegand Input / Output (`Pin 4 = WGD1`, `Pin 5 = WGD0`)

- Supports `WiegandFormat.WIEGAND_26` and `WiegandFormat.WIEGAND_34`. On unified Android 14 firmware, dual-channel Wiegand I/O operates concurrently (`setWiegandMode` returns `true` and `readWiegandMode` returns `UNKNOWN(-1)` without manual direction toggling).
- Use `device.startWiegandReader(callback)` / `device.stopWiegandReader()` instead of manual polling loops, and `device.writeWiegand(format, cardNo)` to transmit card IDs out via `WGD0/WGD1`.

### Bluetooth Permission Guard

- On Android 12+ (`API 31+`), check `BLUETOOTH_CONNECT` runtime permission before calling `BluetoothAdapter.getState()`.

---

## 7. Integrated USB NFC Reader and 2D Barcode Scanner

Standard Android `android.hardware.nfc` (`NfcAdapter`) is **not** built into FA8 / FA10 hardware. Instead, contactless card readers and 2D barcode/QR scanners connect internally over **USB**, keeping `sdk/suntek-face-sdk-v2.1.1.jar` pure with zero third-party peripheral blobs. `sample-android/` demonstrates complete integration in `NfcScanPanel.java`, `NfcReaderEngine.java`, and `BarcodeScannerAnalyzer.java`.

### NFC Reader Integration (`0483:4C43`, `lc.jar` + `libcomPro.so`)

- Connect via `comproCall.lc_init_ex(2 /* USB */, null, 0)` on a dedicated background worker thread (returns `handle != -1`), poll ISO 14443-A cards via `comproCall.lc_card(...)`, and close with `comproCall.lc_exit(handle)` on exit.
- Keep `<uses-feature android:name="android.hardware.usb.host" android:required="false" />` in `AndroidManifest.xml`, and add `-keep class lc.** { *; }` to `proguard-rules.pro` when building with R8.

### Controlling NFC Beeper On / Off

In host Read/Write mode (`lc_setReaderMode(handle, (byte) 1)` — recommended for Android apps), `lc_card()` is **silent by default**. The buzzer is explicitly triggered by your application via `lc.comproCall.lc_beep(int handle, int durationMs)` (`0` = success):

1. **Direct Driver Control (`lc.comproCall`)**:
   ```java
   int handle = comproCall.lc_init_ex(2 /* TRANSPORT_USB */, null, 0);
   // Ensure Read/Write mode (mode = 1) so the application controls buzzer behavior
   comproCall.lc_setReaderMode(handle, (byte) 1);

   boolean beepEnabled = true; // Set false for silent card reads
   // After lc_card(...) detects a card successfully:
   if (beepEnabled) {
       comproCall.lc_beep(handle, 50); // 50 ms audible beep (0 = OK)
   }
   // Standalone beep test: comproCall.lc_beep(handle, 80);
   ```
   - **Enable beep on card read**: call `comproCall.lc_beep(handle, 50)` right after card detection succeeds.
   - **Disable beep (silent mode)**: simply skip `lc_beep(...)` when `beepEnabled == false`. No persistent hardware buzzer register write is required.
   - **If the module was previously set to standalone Read-Only mode (`2`, `3`, or `4`)**: call `comproCall.lc_setReaderMode(handle, (byte) 1)` to return buzzer and polling control to the host app.

2. **Using the Sample Engine (`NfcReaderEngine.java`)**:
   ```java
   NfcReaderEngine.NfcConfig config = new NfcReaderEngine.NfcConfig();
   config.beepOnRead = true;  // true = 50 ms beep on card read; false = silent
   nfcEngine.startPolling(config);
   ```

#### Example: Unlock Relay on Authorized NFC Card

```java
NfcReaderEngine nfcEngine = new NfcReaderEngine(new NfcReaderEngine.Listener() {
    @Override public void onReaderStatus(boolean connected, String message) { /* Update status badge */ }

    @Override public void onCardDetected(NfcReaderEngine.CardReadResult result) {
        // Worker thread: verify card UID, then unlock door safely via SuntekFaceDevice
        if (SuntekFaceDevice.isAvailable() && isAuthorizedUid(result.uidHex)) {
            SuntekFaceDevice.getInstance().pulseRelayAsync(1500L, null);
        }
    }

    @Override public void onCardRemoved(String lastUidHex) { /* Clear card indicator */ }
    @Override public void onLog(String message) { /* Log diagnostic details */ }
});
```

### 2D Barcode / QR Scanner Integration (`060E:16C7`)

- **USB HID Keyboard Wedge**: The scanner enumerates as an Android `InputDevice` (`060E:16C7`) and emits characters ending with `KEYCODE_ENTER` (or `KEYCODE_TAB`). Intercept `KeyEvent` (`ACTION_DOWN` and `ACTION_MULTIPLE`) inside `Activity.dispatchKeyEvent()`, assemble frames until the terminator or idle timeout (`120–200 ms`), and parse payloads with `BarcodeScannerAnalyzer.analyze()` (supports AIM symbology IDs, GS1 Mod-10 check-digit verification, QR/URL/JSON/Wi-Fi detection, and transfer latency metrics).

#### Scanner configuration

[Download the FA8 / FA10 Scanner Configuration Guide (PDF, v1.1.0)](https://github.com/SUNTEK-Official/suntek-sdk-fa8-fa10/releases/download/v2.1.1/SUNTEK_FA8_FA10_Scanner_Configuration_Guide_v1.1.0.pdf)

Use the integrated scanner to read the desired setting directly from the PDF. No SDK call or additional app is required. These settings affect the scanner only. The NFC beeper and terminal lights have separate controls.

| Code | Function | Options |
| :--- | :--- | :--- |
| 01–04 | Beep after a successful scan | Off, low, medium, high |
| 05–06 | Illumination | On, off |
| 07–08 | Aiming light | On, off |
| 09 | Configuration barcodes | Enable (troubleshooting only) |
| 10–11 | Scan mode | Auto Light (auto detection), continuous scanning |
| 12–14 | Barcode contrast | Normal only, inverted only, both |
| 14R | Recovery | Inverted copy of code 14 for scanners in inverted-only mode |
| 15–17 | Output suffix | Add CR, add CRLF, remove CR or CRLF |
| 18 | Diagnostics | Read scanner version |

Select a code in the PDF index and show only that barcode to the scanner. Move the scanner away before changing pages.

**To stop continuous scanning**, scan **10 — Auto Light**. The scanner returns to automatic detection and may keep a dim light on while idle. Code 06 controls illumination only.

Before selecting **13 — Inverted barcodes only**, locate **14R**. Scan 14R to restore support for both normal and inverted barcodes if the scanner no longer reads normal codes.

After changing the output suffix, check that your app still receives and submits each scan once. Apps that wait for Enter may require code 15 or 16.

If regular barcodes work but settings do not change, an authorized operator can try **09 — Enable configuration barcodes**, then retry the desired setting. This may allow further configuration changes. Check the site’s access policy before using it.

---

## 8. Optional System Telemetry (Linux Sysfs)

`SystemMonitorBar.java` in `sample-android/` demonstrates optional read-only Linux telemetry (gracefully skipped if any node is unavailable):

- **CPU Usage**: `/proc/stat`
- **RAM Usage**: `ActivityManager.MemoryInfo`
- **Thermal Zones**: `/sys/class/thermal/thermal_zone*/type` and `temp` (milli-degrees Celsius)
