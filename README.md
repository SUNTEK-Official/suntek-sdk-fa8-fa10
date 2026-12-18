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
    <strong>Official Hardware &amp; System SDK (`v2.1.1`)</strong> &middot; <em>Enjoy Smarter Service</em><br>
    Unified Java 8 Android SDK and reference sample application shared by <strong>FA8</strong> and <strong>FA10</strong> terminals running Android 14 with the unified <code>suntek</code> system service.
  </p>

  <p>
    <a href="./LICENSE"><img src="https://img.shields.io/badge/License-Commercial_SDK-172A88?style=for-the-badge" alt="License"></a>
    <a href="https://github.com/SUNTEK-Official/suntek-sdk-fa8-fa10/releases"><img src="https://img.shields.io/badge/SDK-v2.1.1-F39800?style=for-the-badge" alt="SDK v2.1.1"></a>
    <img src="https://img.shields.io/badge/Android-API_26%E2%80%9334_(Java_8)-2563EB?style=for-the-badge" alt="Platform">
    <a href="https://www.suntekai.com/products/suntek-facial-recognition-biometric-machine-fa8/"><img src="https://img.shields.io/badge/Products-FA8_%7C_FA10-18339F?style=for-the-badge" alt="Official Website"></a>
    <a href="mailto:support@suntekai.com"><img src="https://img.shields.io/badge/Support-support%40suntekai.com-0B1437?style=for-the-badge" alt="Support"></a>
  </p>

  <p>
    <a href="#which-sdk-version-should-i-use">Version Selection</a> &nbsp;&bull;&nbsp;
    <a href="#hardware-showcase--compatibility">Hardware</a> &nbsp;&bull;&nbsp;
    <a href="#hardware-interface--api-ownership-overview">Interface Ownership</a> &nbsp;&bull;&nbsp;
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
| **Current Unified Firmware** (`suntek` system service, API >= 1.0) | `adb shell service list \| grep suntek` returns `suntek: [com.suntek.ISuntekManager]` | **`main` -> [`v2.1.1`](https://github.com/SUNTEK-Official/suntek-sdk-fa8-fa10/releases)** | `sdk/suntek-face-sdk-v2.1.1.jar`<br>`com.suntek.face.sdk.SuntekFaceDevice` |
| **Legacy Firmware** (Pre-`suntek` service migration) | `service list` does **not** contain `suntek` | **[`legacy/v1`](https://github.com/SUNTEK-Official/suntek-sdk-fa8-fa10/tree/legacy/v1) -> [`v1.0.0` Release](https://github.com/SUNTEK-Official/suntek-sdk-fa8-fa10/releases/tag/v1.0.0)** | `FA8API-SUNTEK.jar` (`com.suntek.SUNTEK`) / legacy AAR |

> [!IMPORTANT]
> `v2.1.1` probes runtime capability (`suntek` service availability and `getApiVersion() >= 1.0`) rather than pinning a firmware build date. All unified Android 14 builds for **FA8** and **FA10** exposing `com.suntek.ISuntekManager` remain compatible without updating your SDK JAR. Upgrading from `v1.x`? Read [docs/migration-v1-to-v2.md](./docs/migration-v1-to-v2.md).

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
      <sub>8-inch Facial Recognition Access Terminal</sub><br>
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

| Product Model | OS / SDK Service | Firmware Baseline | Verification Status |
| :--- | :--- | :--- | :--- |
| **FA8** | Android 14 / `suntek` API `1.2` | `SUNTEK_FA8_Android14_v1.0.0+` | Unified `suntek` SDK + dual-camera/peripheral suite verified |
| **FA10** | Android 14 / `suntek` API `1.2` | `SUNTEK_FA10_Android14_v1.0.0+` | Unified `suntek` SDK + dual-camera/peripheral suite verified |

---

## Hardware Interface & API Ownership Overview

**FA8** and **FA10** use the same external pigtail connector layout and software architecture. Use the table below to see which hardware interfaces live inside **`suntek-face-sdk-v2.1.1.jar`** versus standard Android / Linux APIs or optional peripheral libraries:

| Interface / Feature | Physical Connector / Bus | Controlled By | Reference |
| :--- | :--- | :--- | :--- |
| **Door Relay (`NO / COM / NC`)** | 3-pin relay pigtail (`GpioPin.RELAY = 20`) | **`SuntekFaceDevice`** (`pulseRelayAsync`, `writeGpio`) | [API Reference §6](./docs/api-reference.md#6-gpio--door-relay) |
| **External GPIO (`GPIO4`, `GPIO5`)** | 5-pin connector: `Pin 1=GPIO4`, `Pin 2=GPIO5`, `Pin 3=GND` | **`SuntekFaceDevice`** (`GpioPin.GPIO_4`, `GpioPin.GPIO_5`) | [Hardware Guide §1](./docs/hardware-and-peripherals.md#1-external-hardware-interface--pinout-map-fa8--fa10) |
| **Wiegand In / Out (`WGD1`, `WGD0`)** | 5-pin connector: `Pin 4=WGD1`, `Pin 5=WGD0` | **`SuntekFaceDevice`** (`startWiegandReader`, `writeWiegand`) | [API Reference §8](./docs/api-reference.md#8-wiegand-reader--writer) |
| **Fill Lights & Status LEDs** | Internal PWM / GPIO LEDs (`15..19`, `24`, `28`, `30`) | **`SuntekFaceDevice`** (`setLightBrightness`, `writeGpio`) | [Hardware Guide §3](./docs/hardware-and-peripherals.md#3-fill-lights--indicator-leds-lighttype) |
| **Display, NavBar, Power, RTC, Watchdog, OTA, Ethernet** | Android system service `suntek` | **`SuntekFaceDevice`** | [API Reference](./docs/api-reference.md) |
| **RS232 *(Standard Shipping Serial)*** | External `TX / RX / GND` -> **`/dev/ttyS6`** *(RS485 is a custom BOM option only)* | **Standard Linux UART / `termios`** *(not in SDK JAR)* | [Hardware Guide §6](./docs/hardware-and-peripherals.md#6-serial-rs232-wiegand--bluetooth) |
| **Dual Camera (RGB + IR), Audio, Bluetooth** | Internal MIPI / Audio / BT | **Standard Android SDK** (`Camera2`, `AudioTrack`, `BluetoothAdapter`) | [Hardware Guide §4–5](./docs/hardware-and-peripherals.md#4-dual-camera-rgb--ir-integration) |
| **Contactless NFC Card Reader** | Internal USB (`0483:4C43`) | **Optional JNI driver in `sample-android/`** (`lc.jar` + `libcomPro.so`, includes buzzer on/off control) | [Hardware Guide §7](./docs/hardware-and-peripherals.md#7-integrated-usb-nfc-reader-and-2d-barcode-scanner) |
| **2D Barcode / QR Scanner** | Internal USB HID Keyboard Wedge (`060E:16C7`) | **Standard Android `KeyEvent` / `InputDevice`** | [Hardware Guide §7](./docs/hardware-and-peripherals.md#7-integrated-usb-nfc-reader-and-2d-barcode-scanner) |

**[Download the Scanner Configuration Guide (PDF)](https://github.com/SUNTEK-Official/suntek-sdk-fa8-fa10/releases/download/v2.1.1/SUNTEK_FA8_FA10_Scanner_Configuration_Guide_v1.1.0.pdf)** to configure the scanner without SDK integration. To stop continuous scanning, scan **10 — Auto Light**.

```mermaid
flowchart LR
    App["Your Android App"] --> SDK["suntek-face-sdk-v2.1.1.jar (SuntekFaceDevice)"]
    SDK -->|Binder IPC: service 'suntek'| Svc["Android Framework (com.suntek.ISuntekManager)"]
    Svc --> HW["Relay, GPIO4/5, Wiegand, Fill Lights, Display, Power, RTC, Watchdog, Ethernet"]
    App -->|Linux UART /dev/ttyS6| RS232["External RS232 Port"]
    App -->|Android USB / KeyEvent| Periph["Internal NFC Reader & 2D Scanner"]
```

---

## Architecture & Engineering Highlights

- **Single Zero-Stub JAR (`suntek-face-sdk-v2.1.1.jar`)**: Pure Java 8 bytecode requiring no compile-time Android hidden API stubs and no `Context` argument.
- **Built-in Binder & Hardware Resilience**:
  - Single-slot continuous Wiegand reader (`startWiegandReader` / `stopWiegandReader`) with generation fencing and `IBinder.DeathRecipient` auto-recovery across system service restarts.
  - Process-wide multiplexed callbacks for GPIO and KeyEvent listeners, plus UI-safe `release()` teardown.
  - UI-thread-safe `pulseRelayAsync()` with automatic `RELAY(20)` `OUTPUT` restoration, queued-pulse cancellation on `writeGpio(GpioPin.RELAY, GpioState.LOW)`, and dead-binder `LOW` recovery.
  - Bundled consumer ProGuard / R8 rules (`META-INF/proguard/suntek-face-sdk.pro`) and safe non-target fallback (`SuntekFaceDevice.isAvailable() == false`).

---

## Repository Directory Layout

```text
suntek-sdk-fa8-fa10/
├── sdk/
│   └── suntek-face-sdk-v2.1.1.jar          # Prebuilt Java 8 SDK with bundled consumer ProGuard rules
├── sample-android/                       # Android Studio / Gradle reference project (com.suntek.face.demo)
│   ├── build.gradle
│   ├── settings.gradle
│   └── app/
│       ├── build.gradle                  # Depends on ../../sdk/suntek-face-sdk-v2.1.1.jar
│       ├── libs/lc.jar                   # Optional NFC reader JNI bridge (sample diagnostics only)
│       ├── src/main/jniLibs/             # libcomPro.so (arm64-v8a, armeabi-v7a) for optional NFC sample
│       └── src/main/java/com/suntek/face/demo/
├── docs/
│   ├── hardware-and-peripherals.md       # Pigtail pinout, GPIO/Relay, RS232 (/dev/ttyS6), Wiegand, Camera, NFC buzzer & scanner
│   ├── api-reference.md                  # Complete Java signatures, exceptions, enums & models for com.suntek.face.sdk
│   ├── integration-best-practices.md     # Lifecycle cleanup, threading, R8 rules & operational notes
│   └── migration-v1-to-v2.md             # Upgrading from v1.0.0 (FA8API-SUNTEK.jar / SdkApi) to v2.1.1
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

Copy `sdk/suntek-face-sdk-v2.1.1.jar` into your app module's `app/libs/` folder:

```groovy
dependencies {
    implementation files('libs/suntek-face-sdk-v2.1.1.jar')
}
```

If R8 shrinking (`minifyEnabled true`) is enabled in your `release` build, the embedded `META-INF/proguard/suntek-face-sdk.pro` rules are automatically picked up by Android Gradle Plugin.

### Step 2: Check Availability, Configure External `GPIO4`, Pulse Relay & Read Wiegand

```java
import android.os.RemoteException;
import com.suntek.face.sdk.Callbacks;
import com.suntek.face.sdk.GpioMode;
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

            // External 5-pin Pin 1 = GPIO4 (default OUTPUT); switch to INPUT for door sensor / exit button
            device.setGpioMode(GpioPin.GPIO_4, GpioMode.INPUT);
            device.registerGpioListener(GpioPin.GPIO_4, doorSensor);

            // External 5-pin Pin 4 = WGD1, Pin 5 = WGD0
            device.startWiegandReader(new Callbacks.WiegandCallback() {
                @Override public void onCardRead(long cardNo) { /* Unlock or log */ }
                @Override public void onError() { /* SDK handles transient re-arm automatically */ }
            });
        } catch (RemoteException e) {
            // Handle IPC failure
        }

        // UI-thread safe: energizes RELAY (COM-NO closed) for 1000 ms, then restores LOW (COM-NC closed)
        device.pulseRelayAsync(1000L, new Callbacks.RelayPulseCallback() {
            @Override public void onSuccess() { /* Door unlocked */ }
            @Override public void onError(Throwable error) { /* Alert operator */ }
        });
    }

    public void stop() {
        SuntekFaceDevice device = SuntekFaceDevice.getInstance();
        device.stopWiegandReader();
        try {
            device.unregisterGpioListener(GpioPin.GPIO_4, doorSensor);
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

Install and launch the automated self-check or jump directly to any test module via ADB:

```bash
adb install -r -g app/build/outputs/apk/release/app-release.apk
adb shell am start -W -n com.suntek.face.demo/.MainActivity --es lang en --ez auto_run true
adb shell cat /sdcard/Android/data/com.suntek.face.demo/files/sdk_test_report.txt

# Direct tab shortcuts: auto | camera | audio | relay | gpio | nfc | scan | serial | network | system
adb shell am start -W -n com.suntek.face.demo/.MainActivity --es lang en --es initial_tab nfc
```

### Included Demo Modules (`com.suntek.face.demo`)

1. **Auto Check (`AutoCheckPanel`)**: Non-destructive automated diagnostic suite covering `suntek` binding, GPIO/Relay/LED round-trips with state restoration, Wiegand, RS232 `/dev/ttyS6` (`O_NONBLOCK`), Camera2, USB HID, Wi-Fi/BLE, and silent APK install checks.
2. **Dual Camera (`DualCameraPanel`)**: Concurrent RGB (`Cam 0`) + IR (`Cam 1`) Camera2 preview up to dual `1920x1080`, preset resolution switcher, rotation/mirror calibration, live FPS readout, and fill-light sliders.
3. **Audio (`AudioPanel`)**: `AudioManager` speaker routing, volume sliders, AEC/NS probing, 1 kHz tone & mic record-and-playback diagnostics.
4. **Relay & LED (`RelayLightPanel`)**: `RELAY(20)` (`NO / COM / NC`) async pulse/read/write, red/green status LED toggles, and white/IR PWM brightness sliders.
5. **GPIO & Wiegand (`GpioWiegandPanel`)**: Direction configuration (`INPUT`/`OUTPUT` for `GPIO_4`, `GPIO_5`, etc.), `GpioListener`, continuous Wiegand reader, and Wiegand-26/34 transmission.
6. **NFC & Scan (`NfcScanPanel`)**: Separated **NFC Reader** and **Barcode Scanner** sub-tabs:
   - **NFC Reader**: USB NFC card detection (`0483:4C43`), UID & NTAG/NDEF/Mifare/DESFire reading, **card-read beeper toggle (`lc_beep` on/off)**, and optional relay unlock.
   - **Barcode Scanner**: USB HID keyboard-wedge (`060E:16C7`) and UART capture with decode latency (`ms`), AIM symbology ID parsing, and QR/URL/JSON/Wi-Fi payload parsing.
7. **RS232 / UART & USB (`SerialUsbPanel`)**: Non-blocking `/dev/ttyS6` (RS232) and board UART probe & I/O, USB/HID enumeration, and `KeyEventListener` capture.
8. **Network & APK (`NetworkInstallPanel`)**: Ethernet static/DHCP config (`NetworkConfig`), Wi-Fi/BLE status, and silent APK install/uninstall.
9. **System & Power (`SystemPanel`)**: Device/storage inspection, LCD brightness, screen sleep/wake, screenshot, nav/status bar visibility, RTC power-on/off schedule, watchdog, and reboot/shutdown.

---

## Documentation

| Guide | Contents |
| :--- | :--- |
| **[Hardware & Peripherals Guide](./docs/hardware-and-peripherals.md)** | External pigtail pinout (`RS232 -> /dev/ttyS6`, `GPIO4`/`GPIO5`/`WGD0`/`WGD1`, `NO/COM/NC` Relay), `GpioPin` table, LEDs, dual cameras, audio, NFC buzzer on/off & scanner integration |
| **[Scanner Configuration Guide (PDF, v1.1.0)](https://github.com/SUNTEK-Official/suntek-sdk-fa8-fa10/releases/download/v2.1.1/SUNTEK_FA8_FA10_Scanner_Configuration_Guide_v1.1.0.pdf)** | 18 commands for sound, lighting, scan modes, normal and inverted barcodes, line endings, troubleshooting and version lookup. Includes an inverted recovery copy of code 14. |
| **[API Reference](./docs/api-reference.md)** | Complete Java signatures, `RemoteException` vs local annotations, enums, models, callbacks & SKU notes for `com.suntek.face.sdk` |
| **[Integration Best Practices](./docs/integration-best-practices.md)** | Lifecycle cleanup, `GPIO_4`/`GPIO_5` input mode setup, R8/ProGuard rules, threading & operational notes |
| **[Migration Guide (v1 -> v2)](./docs/migration-v1-to-v2.md)** | Side-by-side mapping from legacy `com.suntek.SUNTEK` / `SdkApi` to `com.suntek.face.sdk.SuntekFaceDevice` |

---

## Downloads & Integrity Verification

Prebuilt `suntek-face-sdk-v2.1.1.jar`, prebuilt demo APK (`suntek-face-demo-v2.1.1.apk`), and legacy `v1.0.0` archives are published under [**GitHub Releases**](https://github.com/SUNTEK-Official/suntek-sdk-fa8-fa10/releases). Always verify release checksums before production packaging:

```bash
shasum -a 256 -c SHA256SUMS.txt
```

---

## Troubleshooting & FAQ

<details>
<summary><b>How is RS232 supported on FA8 / FA10, and what about RS485?</b></summary>
<p>Standard FA8 and FA10 terminals ship with <strong>RS232</strong> (not RS485; RS485 is available only as a custom hardware BOM option). External RS232 (<code>TX / RX / GND</code>) maps to Linux serial node <code>/dev/ttyS6</code> (<code>0777</code>) and is accessed directly via standard Linux UART / <code>termios</code> JNI rather than inside <code>suntek-face-sdk-v2.1.1.jar</code>. See <a href="./docs/hardware-and-peripherals.md#1-external-hardware-interface--pinout-map-fa8--fa10">Hardware &amp; Peripherals Guide &sect;1</a> and <a href="./docs/hardware-and-peripherals.md#6-serial-rs232-wiegand--bluetooth">&sect;6</a>.</p>
</details>

<details>
<summary><b>How do the external 5-pin GPIO/Wiegand and 3-pin Relay pigtails map to the SDK?</b></summary>
<p><strong>5-pin connector</strong>: Pin 1 = <code>GpioPin.GPIO_4</code> (<code>3</code>), Pin 2 = <code>GpioPin.GPIO_5</code> (<code>4</code>), Pin 3 = <code>GND</code>, Pin 4 = <code>WGD1</code>, Pin 5 = <code>WGD0</code>. Switch <code>GPIO_4</code>/<code>GPIO_5</code> to <code>GpioMode.INPUT</code> before reading external dry contacts. <strong>3-pin Relay</strong>: <code>NO / COM / NC</code> maps to <code>GpioPin.RELAY</code> (<code>20</code>).</p>
</details>

<details>
<summary><b>How do I turn the NFC reader buzzer on or off when reading a card?</b></summary>
<p>In host Read/Write mode (<code>lc_setReaderMode(handle, (byte) 1)</code>), <code>lc_card()</code> is silent unless your app calls <code>comproCall.lc_beep(handle, 50)</code> after a successful read (or sets <code>NfcConfig.beepOnRead = true</code> in the sample's <code>NfcReaderEngine</code>). Omit <code>lc_beep(...)</code> (or set <code>beepOnRead = false</code>) for silent reads. See <a href="./docs/hardware-and-peripherals.md#controlling-nfc-beeper-on--off">Hardware &amp; Peripherals Guide &sect;7</a>.</p>
</details>

<details>
<summary><b>How do I know if my device needs v2.1.1 (`main`) or v1.0.0 (`legacy/v1`)?</b></summary>
<p>Run <code>adb shell service list | grep suntek</code>. Firmware returning <code>suntek: [com.suntek.ISuntekManager]</code> uses <strong>v2.1.1</strong> (<code>com.suntek.face.sdk.SuntekFaceDevice</code>). Firmware without the <code>suntek</code> service uses the <strong>v1.0.0</strong> archive on the <code>legacy/v1</code> branch.</p>
</details>

<details>
<summary><b>Does my app need platform-key signing or elevated SELinux permissions?</b></summary>
<p>No. Customer applications can be signed with your own standard release certificate. All documented hardware control goes through the system Binder service <code>suntek</code> or standard Android SDK / Linux UART permissions.</p>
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
