# Migrating from SDK v1.x to v2.1.0

This guide explains how to migrate an existing Android project from the legacy `v1.0.0` SDK (`FA8API-SUNTEK.jar` / `SdkApiJar_V1.250915.0914.aar` on branch `legacy/v1`) to **`v2.1.0`** (`suntek-face-sdk-v2.1.0.jar` on `main`).

---

## 1. Verify Target Firmware First

Before migrating, verify that your terminal firmware exposes the unified `suntek` system service:

```bash
adb shell service list | grep suntek
# Expected for v2.1.0:
# 220 suntek: [com.suntek.ISuntekManager]
```

If your device does **not** list `suntek` (`[com.suntek.ISuntekManager]`), stay on [`v1.0.0` (`legacy/v1`)](https://github.com/SUNTEK-Official/suntek-sdk-fa8-fa10/releases/tag/v1.0.0) or upgrade the terminal firmware first.

---

## 2. Dependency Changes

| Item | Legacy `v1.0.0` (`legacy/v1`) | Unified `v2.1.0` (`main`) |
| :--- | :--- | :--- |
| **SDK Artifact** | `FA8API-SUNTEK.jar` + `SdkApiJar_*.aar` | `sdk/suntek-face-sdk-v2.1.0.jar` (single JAR) |
| **Package** | `com.suntek.*` / `com.sdkapi.api.*` | `com.suntek.face.sdk.*` |
| **Main Class** | `com.suntek.SUNTEK` / `SdkApi` | `com.suntek.face.sdk.SuntekFaceDevice` |
| **Error Model** | Mixed silent boolean / swallowed exceptions | Explicit checked `android.os.RemoteException` & `IllegalArgumentException` |
| **R8 / ProGuard** | Manual `-keep` configuration | Bundled automatically in `META-INF/proguard/suntek-face-sdk.pro` |

In `app/build.gradle`:

```groovy
dependencies {
    // Remove FA8API-SUNTEK.jar and SdkApiJar_*.aar
    implementation files('libs/suntek-face-sdk-v2.1.0.jar')
}
```

---

## 3. API Mapping Cheat Sheet

### Initialization & Availability

| `v1.x` (`SUNTEK` / `SdkApi`) | `v2.1.0` (`SuntekFaceDevice`) | Notes |
| :--- | :--- | :--- |
| `SUNTEK.getInstance()` / `SdkApi.newInstance(ctx)` | `SuntekFaceDevice.isAvailable()`<br>`SuntekFaceDevice.getInstance()` | Zero `Context` required; safe on non-SUNTEK devices |
| *(manual check)* | `device.isFirmwareCompatible()` | Verifies `getApiVersion() >= 1.0` against the `suntek` system service |
| `SystemProperties` reflection | `getCameraAiRotation()` / `isCameraMirrorEnabled()` | Built-in orientation & mirror hint readers |

### Device Identity & System

| `v1.x` | `v2.1.0` | Notes |
| :--- | :--- | :--- |
| `getSerialNo()` / `setSerialNo(s)` | `getSerialNo()` / `setSerialNo(s)` | Same semantics |
| `getEthernetMAC()` / `setEthernetMAC(m)` | `getEthernetMAC()` / `setEthernetMAC(m)` | Same semantics |
| `getIMEI()` / `setIMEI(i)` | `getIMEI()` / `setIMEI(i)` | Same semantics |
| `getProductModel()` / `getBoardModel()` | `getProductModel()` / `getBoardModel()` | Same semantics |
| `getStorageInfos()` | `getStorageInfos()` | Returns `List<StorageVolume>` |
| `isRoot()` / `enableRoot(b)` | `isRoot()` / `enableRoot(b)` | Same semantics |
| `reboot()` / `shutdown()` / `sleep()` / `wakeUp()` | `reboot()` / `shutdown()` / `sleep()` / `wakeup()` | Note lowercase `wakeup()` in v2 |
| `setScreenRotation(...)` / `setInputRotation(...)` | Same signature with `RotationDegree` (`0/90/180/270`) + `getScreenRotationDegree` / `getInputRotationDegree` | Matches firmware `0/90/180/270` degrees |
| `setNavigationBarVisibility(...)` | `setNavigationBarVisibility(NavBarMode)` | Full `0..5` enum including `HIDE_ALWAYS(2)` & `HIDE_ALWAYS_FOREVER(5)` |
| `setExtendStatusBarVisibility(...)` | `setExtendStatusBarVisibility(StatusBarMode)` | Uses `StatusBarMode` enum |

### Fill Lights & Indicators

| `v1.x` | `v2.1.0` | Notes |
| :--- | :--- | :--- |
| `SUNTEK.LIGHT_WHITE` / `SUNTEK.Light.Light_White` | `LightType.WHITE` (`GpioPin.LIGHT_WHITE = 18`) | Unified enum + pin constant |
| `setLightBrightness(int, int)` / `SUNTEK.setLightState(...)` | `device.setLightBrightness(LightType.WHITE, 0..255)` | `RED(15)` & `GREEN(16)` also accept `> 0` / `0` |
| `setGpioState(24, ...)` | `device.writeGpio(GpioPin.LIGHT_BOARD_BLUE, GpioState.HIGH)` | Top board LEDs use GPIO API (`24`, `28`, `30`) |

### Relay, GPIO & Wiegand

| `v1.x` | `v2.1.0` | Notes |
| :--- | :--- | :--- |
| Manual `writeGpio(RELAY, HIGH)` + `sleep()` + `LOW` | `device.pulseRelayAsync(durationMs, callback)` or `pulseRelay(durationMs)` | Automatically ensures `RELAY` `OUTPUT` mode, prevents UI ANR, supports emergency `LOW` preemption, and retries `LOW` once across transient binder deaths |
| `registerGpioListener(...)` | `device.registerGpioListener(pin, listener)` + `unregisterGpioListener(pin, listener)` | Process-wide per-pin multiplexing + automatic recovery after system service restart |
| `readWiegandAsync(...)` in a manual loop | `device.startWiegandReader(callback)` / `stopWiegandReader()` | Single-slot generation-safe state machine with backoff retry |
| `writeWiegand(...)` | `device.writeWiegand(WiegandFormat.WIEGAND_26, cardNo)` | Supports `WIEGAND_26` and `WIEGAND_34` |

### Network & Scheduled Power

| `v1.x` | `v2.1.0` | Notes |
| :--- | :--- | :--- |
| `com.suntek.entity.IpConfig` | `com.suntek.face.sdk.NetworkConfig` | Normalizes `null` DNS list cleanly |
| `setStaticIp(IpConfig)` / `setDhcpIp()` | `setStaticIp(NetworkConfig)` / `setDhcpIp()` | Validates non-blank IP/mask/gateway before IPC |
| `setPowerOnOffAlarmCycle(type, weekdays, off, on)` | `setPowerOnOffAlarmCycle(AlarmCycleType, weekdays, off, on)` | Adds `getPowerOnOffAlarmConfig()` & `cancelPowerOnOffAlarm()` |

### App Keep-Alive & Lifecycle

- Prefer `unregisterGpioListener()`, `unregisterKeyEventListener()`, and `stopWiegandReader()` in `Activity.onDestroy()` / `Fragment.onDestroyView()` so one screen teardown never clears another screen's active listeners.
- Reserve `SuntekFaceDevice.getInstance().release()` for full application shutdown.
