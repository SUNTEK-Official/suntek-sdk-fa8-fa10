# SUNTEK Face Terminal SDK (`v2.1.0`) API Reference

Complete Java API reference for `com.suntek.face.sdk` (`sdk/suntek-face-sdk-v2.1.0.jar`). All remote methods communicate with Android system service `suntek` (`com.suntek.ISuntekManager`) and throw checked `android.os.RemoteException` on service unavailability or IPC failures, or `IllegalArgumentException` / `IllegalStateException` on invalid local arguments or wrong-thread calls.

---

## Table of Contents

1. [Entry Point & Metadata (`SuntekFaceDevice`, `SdkBuildInfo`)](#1-entry-point--metadata)
2. [Device Identity, Storage & Diagnostics](#2-device-identity-storage--diagnostics)
3. [Power Management, RTC Alarms & Watchdog](#3-power-management-rtc-alarms--watchdog)
4. [OTA, Silent App Install & Keep-Alive](#4-ota-silent-app-install--keep-alive)
5. [Display, Rotation & Navigation / Status Bars](#5-display-rotation--navigation--status-bars)
6. [GPIO & Door Relay](#6-gpio--door-relay)
7. [Fill Lights & Indicator Channels](#7-fill-lights--indicator-channels)
8. [Wiegand Reader & Writer](#8-wiegand-reader--writer)
9. [Key Event Interception](#9-key-event-interception)
10. [Ethernet, 4G & GPS Modules](#10-ethernet-4g--gps-modules)
11. [Enums, Data Models & Callbacks](#11-enums-data-models--callbacks)

---

## 1. Entry Point & Metadata

`com.suntek.face.sdk.SuntekFaceDevice` is a thread-safe singleton requiring no `android.content.Context`.

| Method | Return / Throws | Description |
| :--- | :--- | :--- |
| `getInstance()` | `static SuntekFaceDevice` | Returns the process-wide singleton |
| `isAvailable()` | `static boolean` | Returns `true` when the `suntek` Binder service is registered and alive; safe on non-SUNTEK devices |
| `getSdkVersion()` | `static String` | Returns `SdkBuildInfo.SDK_VERSION` (`"2.1.0"`) |
| `getTargetFirmware()` | `static String` | Returns `SdkBuildInfo.TARGET_FIRMWARE` |
| `getBoundServiceName()` | `static String` | Returns `"suntek"` if bound, otherwise `null` |
| `getBoundInterfaceName()` | `static String` | Returns `"com.suntek.ISuntekManager"` if bound, otherwise `null` |
| `isFirmwareCompatible()` | `boolean throws RemoteException` | Verifies `getApiVersion() >= 1.0f` against the `suntek` system service contract |
| `getApiVersion()` | `float throws RemoteException` | Queries firmware service API version (e.g. `1.2f`) |
| `release()` | `void` | Non-blocking local teardown of Wiegand reader & all process-wide local listener handles (UI-thread safe; for per-screen cleanup in multi-Activity apps, call `unregisterGpioListener` / `unregisterKeyEventListener` / `stopWiegandReader` instead) |

---

## 2. Device Identity, Storage & Diagnostics

| Method | Signature | Notes |
| :--- | :--- | :--- |
| Get / Set Serial Number | `String getSerialNo()`<br>`void setSerialNo(String serialNo)` | `serialNo` must be non-blank |
| Get / Set Ethernet MAC | `String getEthernetMAC()`<br>`void setEthernetMAC(String mac)` | `mac` must be non-blank |
| Get / Set 4G IMEI | `String getIMEI()`<br>`void setIMEI(String imei)` | `imei` must be non-blank |
| Get / Set Product Model | `String getProductModel()`<br>`void setProductModel(String model)` | `model` must be non-blank |
| Hardware Info | `String getBoardModel()`<br>`String getLcdParams()` | Board identifier & display timing dump |
| Keys / Identifiers | `String getTxWxKey()`<br>`String getFaceCode()` | Device provisioning/feature keys |
| Language Locale | `void updateLanguage(String language, String country)` | e.g., `updateLanguage("en", "US")` |
| Root Access & Logger | `boolean isRoot()`<br>`boolean enableRoot(boolean enable)`<br>`void enableLogger(boolean enable)` | Firmware root & service debug logging toggle |
| Camera Orientation Hints | `int getCameraAiRotation()`<br>`boolean isCameraMirrorEnabled()` | Reads `persist.suntek.settings.camera_ai_rotation` (`0`, `90`, `180`, `270`) and `camera_mirror` without hidden-API reflection |
| Sleep Timeout | `int getSleepTimeout()`<br>`void setSleepTimeout(int timeoutMs)` | `timeoutMs` must be `-1` (never sleep) or `> 0` (ms) |
| Hardware Support Probes | `boolean isAuxScreenSupported()`<br>`boolean isFeatureSupported(int feature)` | See [`HardwareFeature`](#hardwarefeature) (`RTC=1`, `WIEGAND=2`, `WATCHDOG=3`, `CASHBOX_0=22`) |
| Storage Volumes | `List<StorageVolume> getStorageInfos()` | Returns internal memory, local storage, TF card, and USB mounts |
| Installed 3rd-Party Apps | `Map<String, String> get3rdAppInfo()` | Package-to-version map; never `null` |

---

## 3. Power Management, RTC Alarms & Watchdog

### Power Actions & System Clock

- `void reboot() throws RemoteException`
- `void shutdown() throws RemoteException`
- `void sleep() throws RemoteException`
- `void wakeup() throws RemoteException`
- `void setScreenOnOff(boolean on) throws RemoteException`
- `boolean isScreenOn() throws RemoteException`
- `void setSystemTime(long millis) throws RemoteException` (`millis > 0`)
- `boolean isEnableNetworkProvidedTime() throws RemoteException`
- `void setEnableNetworkProvidedTime(boolean enable) throws RemoteException`

### Scheduled Power On / Off (RTC)

| Method | Parameters / Rules |
| :--- | :--- |
| `setPowerOnOffAlarm(int[] timeOff, int[] timeOn)` | Both arrays must be 5 elements `[year, month, day, hour, minute]` (`year` in `[1970, 2038]`, `month` `[1, 12]`, `day` `[1, 31]`, `hour` `[0, 23]`, `minute` `[0, 59]`) |
| `setPowerOnOffAlarmCycle(AlarmCycleType type, int[] weekdays, int[] timeOff, int[] timeOn)` | `type` non-null (`ONCE`, `DAILY`, `WEEKLY`); `weekdays` (`1..7`, automatically sorted & deduplicated by SDK) required non-empty only when `type == WEEKLY`; `timeOff`/`timeOn` accept 2 elements `[hour, minute]` or 5 elements `[Y, M, D, H, m]` |
| `cancelPowerOnOffAlarm()` | Clears scheduled power-off / power-on configuration |
| `AlarmConfig getPowerOnOffAlarmConfig()` | Reads current persisted schedule snapshot (`enabled`, `type`, `weekdays`, `timeOff`, `timeOn`) without requiring IPC write |

### Hardware Watchdog

- `void enableWatchdog(boolean enable) throws RemoteException`
- `void feedWatchdog() throws RemoteException` — Call periodically well before timeout expires to avoid hardware reboot.
- `void setWatchdogTimeout(int seconds) throws RemoteException` — `seconds > 0`
- `int getWatchdogTimeout() throws RemoteException`

---

## 4. OTA, Silent App Install & Keep-Alive

- `void otaUpdate(String zipPath) throws RemoteException` — non-blank shell-safe path
- `void installApk(String apkPath) throws RemoteException` — non-blank shell-safe path
- `void installApkSilently(String apkPath, String packageName, String className) throws RemoteException` — shell-safe `apkPath`; validated Android `packageName`/`className` (or `null` to skip launch)
- `void uninstallApkSilently(String packageName) throws RemoteException` — validated Android `packageName`
- `void setBootLaunchApk(String packageName, boolean enable) throws RemoteException` — validated Android `packageName`
- `void setBootLogo(String logoPath) throws RemoteException` — shell-safe path
- `void setBootAnimation(String zipPath) throws RemoteException` — shell-safe path
- `void setAppKeepLive(String packageName, int intervalSec) throws RemoteException` — validated `packageName`, `intervalSec > 0`; deduplicated per connection epoch
- `void setForegroundAppKeepLive(String packageName, int intervalSec) throws RemoteException` — validated `packageName`, `intervalSec > 0`; deduplicated per connection epoch
- `void removeAppKeepLive() throws RemoteException`

> [!NOTE]
> See [Integration Best Practices](./integration-best-practices.md#6-known-platform-operational-notes) regarding keep-alive persistence semantics before using `setAppKeepLive` / `removeAppKeepLive`.

---

## 5. Display, Rotation & Navigation / Status Bars

| Method | Signature | Validation / Notes |
| :--- | :--- | :--- |
| Screenshot | `void screenshot()` | Triggers system screenshot capture |
| Navigation Bar | `int getNavigationBarVisibilityValue()`<br>`NavBarMode getNavigationBarVisibility()`<br>`void setNavigationBarVisibility(NavBarMode mode)` | `NavBarMode`: `HIDE(0)`, `SHOW(1)`, `HIDE_ALWAYS(2)`, `HIDE_FOREVER(3)`, `SHOW_FOREVER(4)`, `HIDE_ALWAYS_FOREVER(5)` |
| Status Bar | `int getExtendStatusBarVisibilityValue()`<br>`StatusBarMode getExtendStatusBarVisibility()`<br>`void setExtendStatusBarVisibility(StatusBarMode mode)` | `StatusBarMode`: `SHOW_NO_EXPAND(0)` .. `HIDE_FOREVER(5)` |
| Screen Rotation | `int getScreenRotation(ScreenType screen)`<br>`RotationDegree getScreenRotationDegree(ScreenType screen)`<br>`void setScreenRotation(ScreenType screen, RotationDegree degree)`<br>`void setScreenRotation(ScreenType screen, int value)` | `ScreenType`: `MAIN(0)`, `AUX(1)`<br>`RotationDegree`: `DEGREE_0(0)`, `DEGREE_90(90)`, `DEGREE_180(180)`, `DEGREE_270(270)` (`value` must be `0`, `90`, `180`, or `270`) |
| Touch Input Rotation | `int getInputRotation(ScreenType screen)`<br>`RotationDegree getInputRotationDegree(ScreenType screen)`<br>`void setInputRotation(ScreenType screen, RotationDegree degree)`<br>`void setInputRotation(ScreenType screen, int value)` | Must be `0`, `90`, `180`, or `270` (`RotationDegree`) |
| LCD Density | `int getLcdDensity()`<br>`void setLcdDensity(int density)` | `density > 0` |
| LCD Brightness | `void setLcdBrightness(int brightness)`<br>`int getLcdBrightness()` | `brightness` within `[0, 255]`; includes sysfs backlight fallback/readback (`-1` if node absent) |

---

## 6. GPIO & Door Relay

| Method | Signature | Notes |
| :--- | :--- | :--- |
| Probe Support / Name | `boolean isGpioSupport(int pin)`<br>`String getGpioName(int pin)` | See `GpioPin` constants |
| Direction Mode | `int getGpioModeValue(int pin)`<br>`GpioMode getGpioMode(int pin)`<br>`boolean setGpioMode(int pin, GpioMode mode)` | `GpioMode`: `INPUT(0)`, `OUTPUT(1)` |
| Read / Write Level | `int readGpio(int pin)`<br>`boolean writeGpio(int pin, GpioState state)`<br>`boolean writeGpio(int pin, int value)` | `GpioState`: `LOW(0)`, `HIGH(1)`; writing `RELAY` preempts active `pulseRelay` timers immediately |
| Sync Relay Pulse | `void pulseRelay(long durationMs)` | **Worker thread only** (throws `IllegalStateException` on main thread); `durationMs` in `[50, 30000]`. Auto-switches `RELAY` to `OUTPUT` before pulsing; retries `LOW` once on `DeadObjectException` |
| Async Relay Pulse | `void pulseRelayAsync(long durationMs, Callbacks.RelayPulseCallback callback)` | **UI-thread safe**. Runs on `face-relay` worker; delivers `onSuccess()` OR `onError(Throwable)` cleanly with exception isolation; queued pulses are cancelled if `writeGpio(RELAY, LOW)` is invoked |
| Level Change Listener | `void registerGpioListener(int pin, Callbacks.GpioListener listener)`<br>`void unregisterGpioListener(int pin, Callbacks.GpioListener listener)` | Process-wide per-pin multiplexing + auto-recovery on service restart |

---

## 7. Fill Lights & Indicator Channels

`LightType` maps to pins `15..19`: `RED(15)`, `GREEN(16)`, `BLUE(17)`, `WHITE(18)`, `INFRARED(19)`.

- `boolean isLightSupported(LightType light) throws RemoteException` / `isLightSupported(int lightPin)`
- `void setLightBrightness(LightType light, int brightness) throws RemoteException` / `setLightBrightness(int lightPin, int brightness)` (`brightness` in `[0, 255]`)
- `int getLightBrightness(LightType light) throws RemoteException` / `getLightBrightness(int lightPin)`

---

## 8. Wiegand Reader & Writer

| Method | Signature | Behavior |
| :--- | :--- | :--- |
| Mode Control | `boolean setWiegandMode(WiegandMode mode)`<br>`WiegandMode readWiegandMode()` | `mode` non-null and not `WiegandMode.UNKNOWN` (`READER(0)`, `WRITER(1)`) |
| Continuous Reader | `void startWiegandReader(Callbacks.WiegandCallback callback)`<br>`void stopWiegandReader()`<br>`boolean isWiegandReaderRunning()` | **Recommended**. Single-slot state machine that automatically re-arms after each card, backs off up to 10 consecutive errors, and recovers across system service restarts |
| One-Shot Async Read | `void readWiegandAsync(Callbacks.WiegandCallback callback)` | Takes over the single SDK reader slot for a single read event |
| Blocking Read | `long readWiegandBlocking()` | **Worker thread only** (throws `IllegalStateException` on main thread) |
| Send Card Number | `boolean writeWiegand(WiegandFormat format, long cardNo)` | `format`: `WIEGAND_26(0)`, `WIEGAND_34(1)` |

---

## 9. Key Event Interception

- `void registerKeyEventListener(Callbacks.KeyEventListener listener) throws RemoteException` — Multiplexed process-wide local adapter; auto-recovers on service restart.
- `void unregisterKeyEventListener(Callbacks.KeyEventListener listener) throws RemoteException`
- `boolean handleKeyEvent(KeyEvent event) throws RemoteException` — Forward a `KeyEvent` to the system service (`event != null`).

---

## 10. Ethernet, 4G & GPS Modules

### Ethernet

- `NetworkConfig getIpConfig() throws RemoteException`
- `void setStaticIp(NetworkConfig config) throws RemoteException` — Requires non-null `config` with non-blank `ip`, `mask`, `gateway`, and no `null`/blank entries in `dnsList`.
- `void setDhcpIp() throws RemoteException`
- `IpMode getIpMode() throws RemoteException` — `STATIC(0)`, `DHCP(1)`, `UNKNOWN(-1)`
- `boolean isEthernetOpen() throws RemoteException`
- `void setEthernetState(boolean open) throws RemoteException`

### 4G & GPS Modules

- `List<String> get4GModuleNames() throws RemoteException`
- `void set4GModule(String moduleName) throws RemoteException`
- `List<String> getGPSModuleNames() throws RemoteException`
- `void setGPSModule(String moduleName, String devNode, String baudRate) throws RemoteException`

---

## 11. Enums, Data Models & Callbacks

### Models

- **`NetworkConfig`**: `public String ip, mask, gateway; public List<String> dnsList;` (`safeDnsList()` returns non-null unmodifiable copy)
- **`StorageVolume`**: `public int type; public String path; public long totalSize; public long freeSize;` (`TYPE_MEMORY=1`, `TYPE_LOCAL_STORAGE=2`, `TYPE_TFCARD=3`, `TYPE_USB_STORAGE=4`; `typeName()`)
- **`AlarmConfig`**: `public boolean enabled; public int type; public String weekdays, timeOff, timeOn;`

### HardwareFeature

- `HardwareFeature.RTC = 1`
- `HardwareFeature.WIEGAND = 2`
- `HardwareFeature.WATCHDOG = 3`
- `HardwareFeature.CASHBOX_0 = 22`

### Callbacks (`com.suntek.face.sdk.Callbacks`)

- `Callbacks.GpioListener`: `void onChanged(int pin, int oldValue, int newValue)`
- `Callbacks.WiegandCallback`: `void onCardRead(long cardNo)`, `void onError()`
- `Callbacks.KeyEventListener`: `boolean onKeyEvent(KeyEvent event)`
- `Callbacks.RelayPulseCallback`: `void onSuccess()`, `void onError(Throwable error)`
