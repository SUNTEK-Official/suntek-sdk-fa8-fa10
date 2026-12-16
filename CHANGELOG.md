# Changelog

All notable changes to this repository are documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/), and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [2.1.1] - 2026-12-16

### Added
- **External Hardware Interface & Pigtail Pinout Map (`FA8` & `FA10`)**: Added a unified Hardware Interface & API Ownership Overview to `README.md` and an explicit connector pinout guide in `docs/hardware-and-peripherals.md`:
  - **RS232 *(Standard Shipping Serial)***: External `TX / RX / GND` -> `/dev/ttyS6` (`9600` / `115200` 8N1, standard Linux UART / `termios`; RS485 is a custom BOM option only).
  - **5-Pin GPIO & Wiegand**: `Pin 1 = GPIO4` (`GpioPin.GPIO_4`), `Pin 2 = GPIO5` (`GpioPin.GPIO_5`), `Pin 3 = GND`, `Pin 4 = WGD1`, `Pin 5 = WGD0`.
  - **3-Pin Door Relay**: `NO / COM / NC` -> `GpioPin.RELAY` (`20`).
- **NFC Beeper Control Guide (`docs/hardware-and-peripherals.md`)**: Documented how to enable or silence card-read beeps via `lc.comproCall.lc_beep(handle, ms)` and `NfcReaderEngine.NfcConfig.beepOnRead`.

### Changed
- **RS232 Labels & Default Serial Node (`sample-android/`)**: Updated `SerialUsbPanel` and `AutoCheckPanel` to label external serial accurately as `RS232` and default to `/dev/ttyS6`.
- **API & Sample Documentation Polish**: Marked non-`RemoteException` methods explicitly in `docs/api-reference.md`, noted optional platform-reserved SKUs, updated `Quick Start` / `integration-best-practices.md` GPIO examples to `GpioPin.GPIO_4`, and clarified unified FA8 & FA10 support in `COMPATIBILITY.json`.

## [2.1.0] - 2026-12-08

### Added
- **9th Demo Module — NFC & Barcode/QR Scanner (`sample-android/`)**: Added `NfcScanPanel`, `NfcReaderEngine`, and `BarcodeScannerAnalyzer` with separated **NFC Reader** and **Barcode Scanner** sub-tabs, USB HID keyboard-wedge + UART scanner speed/AIM/QR benchmarking, default-OFF `pulseRelayAsync(1500ms)` unlock toggle, and optional peripheral driver integration (`app/libs/lc.jar` + `libcomPro.so` for `arm64-v8a`/`armeabi-v7a`).
- **Shared Panel Base & Analyzer Unit Tests**: Added `SdkPanelBase` (shared daemon `SHARED_IO` pool and pinned telemetry card base class) and extended host-JVM test coverage for NDEF TLV page estimation, AIM symbology parsing, and GS1 Mod-10 check digits.
- **Expanded Peripheral & Performance Documentation**: Added dedicated USB/UART NFC tuning and Barcode/QR integration reference in `docs/hardware-and-peripherals.md`, plus sample UI/threading patterns in `docs/integration-best-practices.md` and `README.md`.

### Changed
- **NFC Read Path Performance Optimization**: Switched Type-A polling to direct `lc_card()` (removing slow fallback probes), deduplicated card presence by UID before EEPROM reads, added 16-byte `lc_read()` + bounded `lc_read_NTag()` TLV parsing with DESFire version gating, and deferred native library loading via `probeDriverAsync()`.
- **Lazy Tab Inflation & Off-UI-Thread Initialization**: Refactored `MainActivity`, `DualCameraPanel`, `AudioPanel`, `SystemPanel`, `RelayLightPanel`, `GpioWiegandPanel`, `SerialUsbPanel`, and `NetworkInstallPanel` to eliminate UI-thread Binder IPC, consolidate `AudioTrack.MODE_STREAM` playback via `playPcm16()`, and reduce GC allocations in `SystemMonitorBar`.

### Fixed
- **NDEF Parsing Accuracy**: Replaced fixed-buffer native tag text extraction with bounds-checked `0xFE` TLV terminator parsing (`parseNdefFromTlv()`), eliminating trailing garbage characters on long NDEF text records.
- **API Reference Accuracy**: Corrected `StorageVolume` field types (`String path`, `long totalSize`, `long freeSize`) in `docs/api-reference.md`.

## [2.0.0] - 2026-12-04

### Changed
- **Unified FA8 / FA10 Package & Entry Point**: Introduced `com.suntek.face.sdk.SuntekFaceDevice` (`sdk/suntek-face-sdk-v2.0.0.jar`, Java 8 bytecode) targeting the unified `suntek` (`com.suntek.ISuntekManager`) system service on Android 14 (`apiVersion >= 1.0`).
- **Firmware Date Decoupling & Protocol Compatibility**: Replaced single-build firmware date pins in `SdkBuildInfo` and `COMPATIBILITY.json` with capability-based compatibility checks (`apiVersion >= 1.0`, FA10 live-verified on `SUNTEK_FA10_Android14_v1.0.0_20261202` and `20261204`), and made `isFirmwareCompatible()` protocol-based so ODM-renamed models work seamlessly.
- **20261204 Alignment, Display/NavBar Fixes & Security Hardening**:
  - Corrected `RotationDegree` (`0`, `90`, `180`, `270`) and rotation validation, plus `setInputRotation(ScreenType, RotationDegree)` and `*Degree()` getters.
  - Added missing `NavBarMode.HIDE_ALWAYS (2)` and `NavBarMode.HIDE_ALWAYS_FOREVER (5)` kiosk swipe-lock modes.
  - Added `getLcdBrightness()` and sysfs backlight fallback in `setLcdBrightness()`, plus `getCameraAiRotation()` / `isCameraMirrorEnabled()`.
  - Hardened `otaUpdate`, `installApk*`, `uninstallApkSilently`, `setBoot*`, and `set*KeepLive` against shell metacharacter injection; validated `WEEKLY` `1..7` sorted weekdays and `setSleepTimeout()` (`-1` or `> 0`); cancelled queued `pulseRelayAsync` pulses on `RELAY LOW` and isolated callback runtime exceptions; preserved prior listeners on transient re-registration failures.
- **Gradle Sample Project (`sample-android/`)**: Replaced the legacy sample with a clean 8-module Android Studio / AGP 8 sample application (`com.suntek.face.demo`, `minSdk 26`, `targetSdk 34`) that directly links `../../sdk/suntek-face-sdk-v2.0.0.jar`, adds concurrent dual 1080p Camera2 preview with FPS + fill-light controls, audio intercom & playback tests, floating hardware telemetry bar, GPIO/Wiegand/UART/USB HID diagnostics, and a 19-group automated device self-check.
- **English Developer Documentation Suite**: Replaced outdated documentation with complete reference guides under `docs/` (`api-reference.md`, `hardware-and-peripherals.md`, `integration-best-practices.md`, `migration-v1-to-v2.md`).

### Added
- Process-wide multiplexed Binder callback adapters (`Callbacks.GpioListener`, `Callbacks.KeyEventListener`) and single-slot continuous Wiegand reader (`startWiegandReader` / `stopWiegandReader`) with automatic `IBinder.DeathRecipient` recovery after system service restarts.
- UI-thread-safe `pulseRelayAsync()` with automatic `RELAY` output-mode restoration, queued-pulse cancellation on `RELAY LOW`, callback exception isolation, and `DeadObjectException` safety retry on `LOW` reset.
- Embedded R8/ProGuard rules inside `META-INF/proguard/suntek-face-sdk.pro`.

## [1.0.0] - 2026-11-18 (Legacy Branch `legacy/v1`)

### Added
- Archived initial SDK (`FA8API-SUNTEK.jar` and `SdkApiJar_V1.250915.0914.aar`) for pre-`suntek`-service legacy firmware builds.
