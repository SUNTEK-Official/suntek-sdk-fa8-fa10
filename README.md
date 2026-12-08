<div align="center">
  <a href="https://www.suntekai.com">
    <picture>
      <source media="(prefers-color-scheme: dark)" srcset="https://raw.githubusercontent.com/SUNTEK-Official/.github/main/profile/assets/logo-dark.png">
      <source media="(prefers-color-scheme: light)" srcset="https://raw.githubusercontent.com/SUNTEK-Official/.github/main/profile/assets/logo-light.png">
      <img alt="SUNTEK Technology Co., Ltd." src="https://raw.githubusercontent.com/SUNTEK-Official/.github/main/profile/assets/logo-light.png" height="44">
    </picture>
  </a>

  <h1>SUNTEK FA8 / FA10 Biometric Access Terminal SDK</h1>

  <p>
    <strong>Official Hardware &amp; System SDK (`v2.1.0`)</strong> &middot; <em>Enjoy Smarter Service</em><br>
    Unified Java 8 Android SDK and 9-module sample application shared by <strong>FA8</strong> and <strong>FA10</strong> terminals running Android 14 with the unified <code>suntek</code> system service.
  </p>

  <p>
    <a href="./LICENSE"><img src="https://img.shields.io/badge/License-Commercial_SDK-172A88?style=for-the-badge" alt="License"></a>
    <a href="https://github.com/SUNTEK-Official/suntek-sdk-fa8-fa10/releases"><img src="https://img.shields.io/badge/SDK-v2.1.0-F39800?style=for-the-badge" alt="SDK v2.1.0"></a>
    <img src="https://img.shields.io/badge/Android-API_26%E2%80%9334_(Java_8)-2563EB?style=for-the-badge" alt="Platform">
    <a href="https://www.suntekai.com/products/suntek-facial-recognition-biometric-machine-fa8/"><img src="https://img.shields.io/badge/Products-FA8_%7C_FA10-18339F?style=for-the-badge" alt="Official Website"></a>
    <a href="mailto:support@suntekai.com"><img src="https://img.shields.io/badge/Support-support%40suntekai.com-0B1437?style=for-the-badge" alt="Support"></a>
  </p>

  <p>
    <a href="#which-sdk-version-should-i-use">Version Selection</a> &nbsp;&bull;&nbsp;
    <a href="#hardware-showcase--compatibility">Hardware</a> &nbsp;&bull;&nbsp;
    <a href="#5-minute-quick-start">Quick Start</a> &nbsp;&bull;&nbsp;
    <a href="#sample-application-sample-android">Sample App</a> &nbsp;&bull;&nbsp;
    <a href="#documentation">Docs</a> &nbsp;&bull;&nbsp;
    <a href="#troubleshooting--faq">FAQ</a>
  </p>
  <img src="./assets/banner-fa8.webp" alt="SUNTEK FA8 / FA10 Biometric Access Terminal SDK" width="100%">
</div>

---

## Which SDK Version Should I Use?

Choose the SDK branch and release that matches the **Android system service** on your terminal firmware:

| Firmware Generation | How to Identify (`adb shell`) | Recommended Branch & Release | SDK Package & Entry Point |
| :--- | :--- | :--- | :--- |
| **Current Unified Firmware** (`suntek` system service, API >= 1.0) | `adb shell service list \| grep suntek` returns `suntek: [com.suntek.ISuntekManager]`<br>(e.g., FA10 `SUNTEK_FA10_Android14_v1.0.0_20261202` and newer, including `20261204`; migrated FA8 builds) | **`main` -> [`v2.1.0`](https://github.com/SUNTEK-Official/suntek-sdk-fa8-fa10/releases)** | `sdk/suntek-face-sdk-v2.1.0.jar`<br>`com.suntek.face.sdk.SuntekFaceDevice` |
| **Legacy Firmware** (Pre-`suntek` service migration) | `service list` does **not** contain `suntek` | **[`legacy/v1`](https://github.com/SUNTEK-Official/suntek-sdk-fa8-fa10/tree/legacy/v1) -> [`v1.0.0` Release](https://github.com/SUNTEK-Official/suntek-sdk-fa8-fa10/releases/tag/v1.0.0)** | `FA8API-SUNTEK.jar` (`com.suntek.SUNTEK`) / legacy AAR |

> [!IMPORTANT]
> `v2.1.0` checks runtime capability (`suntek` service availability and `getApiVersion() >= 1.0`) rather than pinning a single firmware build date. All future firmware builds preserving the `com.suntek.ISuntekManager` (`apiVersion >= 1.0`) contract remain compatible without updating your SDK JAR. Upgrading from `v1.x`? Read [docs/migration-v1-to-v2.md](./docs/migration-v1-to-v2.md).

---

## Hardware Showcase & Compatibility

<table>
  <tr>
    <td align="center" width="50%">
      <a href="https://www.suntekai.com/products/suntek-facial-recognition-biometric-machine-fa8/">
        <img src="./assets/prod-fa8.webp" alt="FA8" height="140">
      </a>
      <br>
      <strong>FA8</strong><br>
      <sub>Facial Recognition Access Terminal</sub><br>
      <a href="https://www.suntekai.com/products/suntek-facial-recognition-biometric-machine-fa8/">Official Product Page</a>
    </td>
    <td align="center" width="50%">
      <a href="https://www.suntekai.com/products/suntek-face-recognition-terminal-fa10/">
        <img src="./assets/prod-fa10.png" alt="FA10" height="140">
      </a>
      <br>
      <strong>FA10</strong><br>
      <sub>10.1-inch Biometric Terminal</sub><br>
      <a href="https://www.suntekai.com/products/suntek-face-recognition-terminal-fa10/">Official Product Page</a>
    </td>
  </tr>
</table>

| Product Model | OS / SDK Service | Minimum Firmware Baseline | Live Verification Status |
| :--- | :--- | :--- | :--- |
| **FA10** | Android 14 / `suntek` API `1.2` | `SUNTEK_FA10_Android14_v1.0.0_20261202` and newer | Full 19-group hardware & SDK suite verified on `20261202` and `20261204` |
| **FA8** | Android 14 / `suntek` API `>= 1.0` | Migrated `suntek` system service firmware (`v1.0.0+`) | Unified `ISuntekManager` compatible; verify LED channel output on target hardware batch (see [Hardware Guide](./docs/hardware-and-peripherals.md)) |

---

## Architecture & Engineering Highlights

- **Single Zero-Stub JAR (`suntek-face-sdk-v2.1.0.jar`)**: Pure Java 8 bytecode (`class` major version 52), works in Android Gradle projects (`minSdk 26+` in sample, `Java 8+` compatible) without requiring Android framework hidden API stubs at compile time.
- **Built-in Binder & Firmware Resilience**:
  - Single-slot Wiegand reader state machine (`startWiegandReader` / `stopWiegandReader`) with generation fencing and `IBinder.DeathRecipient` auto-recovery across system service restarts.
  - Process-wide multiplexed callbacks for GPIO and KeyEvent listeners, plus non-blocking UI-safe `release()` teardown.
  - UI-thread-safe `pulseRelayAsync()` with automatic `RELAY` output-mode restoration, queued-pulse cancellation on `writeGpio(GpioPin.RELAY, GpioState.LOW)`, callback exception isolation, and dead-binder safety retry on `LOW` reset.
  - Built-in firmware alignment & safety hardening: `RotationDegree` (`0/90/180/270`), full `NavBarMode` (`0..5` including `HIDE_ALWAYS`), sysfs backlight fallback in `setLcdBrightness()`, shell-safe path & Android package validation on install/OTA/boot setters, and `getCameraAiRotation()` / `isCameraMirrorEnabled()` orientation helpers.
- **Safe Non-Target Fallback**: Lazy-loads framework stub adapters so non-SUNTEK devices cleanly report `SuntekFaceDevice.isAvailable() == false` and throw checked `RemoteException` instead of crashing with `NoClassDefFoundError`.
- **Automatic R8 / ProGuard Configuration**: Consumer keep rules are bundled inside `META-INF/proguard/suntek-face-sdk.pro`.

```mermaid
flowchart LR
    App["Your Android App (com.yourcompany.app)"] --> SDK["suntek-face-sdk-v2.1.0.jar (SuntekFaceDevice)"]
    SDK -->|Binder IPC: service 'suntek'| Svc["Android Framework (com.suntek.ISuntekManager)"]
    Svc --> HW["Relay, Wiegand, GPIO, Fill Lights, Display, Network, RTC, Watchdog"]
```

---

## Repository Directory Layout

```text
suntek-sdk-fa8-fa10/
├── sdk/
│   └── suntek-face-sdk-v2.1.0.jar          # Prebuilt Java 8 SDK with bundled consumer ProGuard rules
├── sample-android/                       # Standard Android Studio / Gradle project (9-module Light-theme Demo)
│   ├── build.gradle
│   ├── settings.gradle
│   └── app/
│       ├── build.gradle                  # Depends on ../../sdk/suntek-face-sdk-v2.1.0.jar (+ optional sample libs/lc.jar)
│       ├── libs/lc.jar                   # Optional peripheral NFC reader bridge (sample diagnostics only)
│       ├── src/main/jniLibs/             # libcomPro.so (arm64-v8a, armeabi-v7a) for optional NFC reader sample
│       └── src/main/java/com/suntek/face/demo/
│           ├── MainActivity.java         # Lazy tab inflation shell, permissions & HID KeyEvent dispatch
│           ├── SdkPanelBase.java         # Shared daemon I/O pool (SHARED_IO) & pinned output base class
│           ├── NfcReaderEngine.java      # Multi-protocol NFC reader engine (lc_card + NTAG/NDEF TLV parser)
│           ├── BarcodeScannerAnalyzer.java # AIM symbology, 1D check-digit & QR/decode throughput analyzer
│           ├── NfcScanPanel.java         # Separated NFC Reader / Barcode Scanner sub-tabs & relay unlock toggle
│           └── ...                       # AutoCheckPanel, DualCameraPanel, AudioPanel, Relay/GPIO/UART/System panels
├── docs/
│   ├── api-reference.md                  # Complete Java API reference across all 11 functional groups
│   ├── hardware-and-peripherals.md       # GPIO pins, lights, Camera2 dual 1080p, audio, UART/RS485, USB HID
│   ├── integration-best-practices.md     # Lifecycle cleanup, R8 release builds, threading & caveats
│   └── migration-v1-to-v2.md             # Upgrading from v1.0.0 (FA8API-SUNTEK.jar / SdkApi) to v2.1.0
├── assets/                               # Official product imagery & banners
├── COMPATIBILITY.json                    # Machine-readable SDK compatibility declaration
├── CHANGELOG.md
├── LICENSE
├── THIRD_PARTY_NOTICES.md
└── README.md
```

---

## 5-Minute Quick Start

### Step 1: Add the SDK JAR

Copy `sdk/suntek-face-sdk-v2.1.0.jar` into your app module's `app/libs/` folder:

```groovy
dependencies {
    implementation files('libs/suntek-face-sdk-v2.1.0.jar')
}
```

If R8 shrinking (`minifyEnabled true`) is enabled in your `release` build, the embedded `META-INF/proguard/suntek-face-sdk.pro` rules are automatically picked up by Android Gradle Plugin.

### Step 2: Check Availability, Pulse Relay & Control Fill Lights

```java
import android.os.RemoteException;
import com.suntek.face.sdk.Callbacks;
import com.suntek.face.sdk.GpioPin;
import com.suntek.face.sdk.LightType;
import com.suntek.face.sdk.SuntekFaceDevice;

public class AccessController {
    private final Callbacks.GpioListener doorSensor = (pin, oldVal, newVal) -> {
        // Dispatched on a Binder worker thread; post to main thread before updating UI.
    };

    public void start() {
        if (!SuntekFaceDevice.isAvailable()) {
            return; // Not running on a SUNTEK unified-service terminal
        }
        SuntekFaceDevice device = SuntekFaceDevice.getInstance();

        try {
            String sn = device.getSerialNo();
            device.setLightBrightness(LightType.WHITE, 128); // 0..255
            device.registerGpioListener(GpioPin.GPIO_1, doorSensor);
            device.startWiegandReader(new Callbacks.WiegandCallback() {
                @Override public void onCardRead(long cardNo) { /* Unlock or log */ }
                @Override public void onError() { /* SDK handles transient re-arm automatically */ }
            });
        } catch (RemoteException e) {
            // Handle IPC failure
        }

        // UI-thread safe: pulses RELAY HIGH for 1000 ms, then restores LOW
        device.pulseRelayAsync(1000L, new Callbacks.RelayPulseCallback() {
            @Override public void onSuccess() { /* Door unlocked */ }
            @Override public void onError(Throwable error) { /* Alert operator */ }
        });
    }

    public void stop() {
        SuntekFaceDevice device = SuntekFaceDevice.getInstance();
        device.stopWiegandReader();
        try {
            device.unregisterGpioListener(GpioPin.GPIO_1, doorSensor);
        } catch (RemoteException ignored) {
        }
    }
}
```

> [!NOTE]
> **Biometric Privacy Compliance (GDPR / Illinois BIPA)**: This SDK exposes local hardware, access-control, illumination, display, and system interfaces only. **SUNTEK Technology Co., Ltd.** transmits zero biometric templates or user identifiers to external servers. System integrators are responsible for obtaining required end-user notices and consent in their application layer.

---

## Sample Application (`sample-android/`)

Open `sample-android/` directly in Android Studio or build from the command line:

```bash
cd sample-android
./gradlew assembleDebug assembleRelease
```

Install and launch the automated self-check or jump directly to any demo tab via ADB:

```bash
adb install -r -g app/build/outputs/apk/release/app-release.apk
adb shell am start -W -n com.suntek.face.demo/.MainActivity --es lang en --ez auto_run true
adb shell cat /sdcard/Android/data/com.suntek.face.demo/files/sdk_test_report.txt

# Direct tab shortcuts: auto | camera | audio | relay | gpio | nfc | scan | serial | network | system
adb shell am start -W -n com.suntek.face.demo/.MainActivity --es lang en --es initial_tab nfc
```

`sample-android/` is built as a customer reference implementation: tabs inflate lazily on first selection (`MainActivity.ensurePanelCreated()`), all Binder IPC and native JNI probes execute off the UI thread on shared background pools (`SdkPanelBase.SHARED_IO`), and LED sliders coalesce rapid drag events to keep UI frames smooth.

### Included Demo Modules (`com.suntek.face.demo`)

1. **Auto Check (`AutoCheckPanel`)**: 19-group non-destructive diagnostic suite covering `suntek` binding, GPIO/Relay/LED round-trips with strict restoration, Wiegand, UART `O_NONBLOCK`, Camera2, USB HID, Wi-Fi/BLE, and silent-install broadcast checks.
2. **Dual Camera (`DualCameraPanel`)**: Concurrent RGB (`Cam 0`) + IR (`Cam 1`) Camera2 preview up to dual `1920x1080` (`1080x1920` portrait), preset resolution switcher, rotation/mirror calibration, live FPS telemetry, and shared-executor fill-light sliders.
3. **Audio (`AudioPanel`)**: Off-UI-thread `AudioManager` mode/speaker routing and volume slider initialization, hardware AEC/NS probing, unified `MODE_STREAM` 1 kHz tone & 3-second mic record-and-playback, and live loopback dBFS telemetry.
4. **Relay & LED (`RelayLightPanel`)**: `RELAY(20)` async pulse/read/write, red/green status LED toggles, and coalesced white/IR PWM brightness sliders.
5. **GPIO & Wiegand (`GpioWiegandPanel`)**: Direction configuration (`INPUT`/`OUTPUT`), multiplexed `GpioListener`, Wiegand reader/writer mode toggle, continuous reader, and Wiegand-26/34 transmission.
6. **NFC & Scan (`NfcScanPanel`)**: Separated **NFC Reader** and **Barcode Scanner** sub-tabs:
   - **NFC Reader**: Fast `lc_card()` Type-A detection (default ISO 14443-A at `200ms` poll, with optional 14443-B / 15693 / FeliCa), UID dedup prior to EEPROM reads, 16-byte `lc_read()` / bounded `lc_read_NTag()` NTAG reading with `0xFE` TLV NDEF parsing, Mifare Classic sector auth, and ISO 14443-4 APDU/DESFire inspection.
   - **Barcode Scanner**: USB HID keyboard-wedge (`dispatchKeyEvent`) and non-blocking UART `/dev/ttyS*` capture with decode/transfer latency (`ms`), character throughput (`cps`), AIM symbology ID parsing, 1D GS1 Mod-10 verification, and QR version estimation. Door-unlock trigger (`pulseRelayAsync(1500ms)`) defaults to **OFF** on both sub-tabs.
7. **UART & USB (`SerialUsbPanel`)**: Non-blocking `/dev/ttyS*` probe and loopback test, `UsbManager` + `/dev/hidraw*` enumeration, and key/scanner event capture.
8. **Network & APK (`NetworkInstallPanel`)**: Ethernet static/DHCP config (`NetworkConfig`), Wi-Fi/BLE status, and silent APK install + package broadcast receiver.
9. **System & Power (`SystemPanel`)**: Device/storage/key inspection, asynchronous LCD brightness readback & dimming, screen sleep/wake, screenshot trigger, nav/status bar visibility, RTC power-on/off schedule inspection/testing, watchdog, and reboot/shutdown actions.

A collapsible bottom **SystemMonitorBar** continuously displays CPU %, NPU utilization & clock, RAM usage, and thermal zone temperatures with reusable buffers and collapsed-state sensor skipping.

---

## Documentation

| Guide | Contents |
| :--- | :--- |
| **[API Reference](./docs/api-reference.md)** | Complete Java signatures, enums, models, callbacks, parameter constraints, and exceptions for `com.suntek.face.sdk` |
| **[Hardware & Peripherals Guide](./docs/hardware-and-peripherals.md)** | `GpioPin` table, LED channels, dual 1080p cameras, audio routing, `/dev/ttyS*` serial ports, USB HID card readers |
| **[Integration Best Practices](./docs/integration-best-practices.md)** | Lifecycle cleanup, R8/ProGuard rules, threading guarantees, and platform operational notes |
| **[Migration Guide (v1 -> v2)](./docs/migration-v1-to-v2.md)** | Side-by-side mapping from legacy `com.suntek.SUNTEK` / `SdkApi` to `com.suntek.face.sdk.SuntekFaceDevice` |

---

## Downloads & Integrity Verification

Prebuilt `suntek-face-sdk-v2.1.0.jar`, prebuilt demo APK (`suntek-face-demo-v2.1.0.apk`), and legacy `v1.0.0` archives are published under [**GitHub Releases**](https://github.com/SUNTEK-Official/suntek-sdk-fa8-fa10/releases). Always verify release checksums before production packaging:

```bash
shasum -a 256 -c SHA256SUMS.txt
```

---

## Troubleshooting & FAQ

<details>
<summary><b>How do I know if my device needs v2.1.0 (`main`) or v1.0.0 (`legacy/v1`)?</b></summary>
<p>Run <code>adb shell service list | grep suntek</code>. Firmware returning <code>suntek: [com.suntek.ISuntekManager]</code> uses <strong>v2.1.0</strong> (<code>com.suntek.face.sdk.SuntekFaceDevice</code>). Firmware without the <code>suntek</code> service uses the <strong>v1.0.0</strong> archive on the <code>legacy/v1</code> branch.</p>
</details>

<details>
<summary><b>Does my app need platform-key signing or elevated SELinux permissions?</b></summary>
<p>No. Customer applications can be signed with your own standard release certificate. All documented hardware control goes through the system Binder service <code>suntek</code> or standard Android SDK permissions (<code>CAMERA</code>, <code>RECORD_AUDIO</code>, <code>BLUETOOTH_CONNECT</code>, etc.).</p>
</details>

<details>
<summary><b>Does FA8 / FA10 support Android native NFC (`NfcAdapter`)?</b></summary>
<p>Standard Android <code>android.hardware.nfc</code> is not built into tested FA10 hardware; contactless card readers and 2D scanners attach via <strong>USB</strong> (vendor JNI driver such as <code>lc.jar</code> + <code>libcomPro.so</code>, or USB HID <code>/dev/hidraw*</code> / <code>InputDevice</code>), <strong>Wiegand</strong> (<code>startWiegandReader</code>), or <strong>UART/RS485</strong> (<code>/dev/ttyS*</code>). See <a href="./docs/hardware-and-peripherals.md#6-integrated-usbuart-nfc-reader--barcode--qr-scanner-reference">Hardware &amp; Peripherals Guide &sect;6</a>.</p>
</details>

<details>
<summary><b>How do I switch language inside the Sample App?</b></summary>
<p>The Sample App defaults to English and provides a language toggle button (<strong>EN / ZH</strong>) in the top-right header, persisted across restarts. You can also launch via ADB with <code>--es lang en</code> or <code>--es lang zh</code>.</p>
</details>

---

## Support & Changelog

- **Changelog**: [CHANGELOG.md](./CHANGELOG.md)
- **Technical Support**: [support@suntekai.com](mailto:support@suntekai.com)
- **Security Disclosures**: [SECURITY.md](https://github.com/SUNTEK-Official/.github/blob/main/SECURITY.md)

---

<div align="center">
  <img src="https://raw.githubusercontent.com/SUNTEK-Official/.github/main/profile/assets/banner-about-factory.webp" alt="SUNTEK Smart Manufacturing Facility" width="100%">
  <br><br>
  <strong>SUNTEK Technology Co., Ltd.</strong> &mdash; <em>Smart Commercial Terminal Hardware Manufacturer Since 2010</em><br>
  <sub>80+ Export Countries &middot; 5,000,000+ Terminals Shipped &middot; 500+ ODM Projects &middot; ISO 9001 / ISO 14001 / ISO 27001 / CE / RoHS</sub><br>
  <sub><a href="https://www.suntekai.com">www.suntekai.com</a> &middot; Copyright &copy; 2026 SUNTEK Technology Co., Ltd. All rights reserved.</sub>
</div>
