# Integration Best Practices

Guidance for building reliable, production-grade Android applications with `suntek-face-sdk-v2.1.1.jar` on SUNTEK **FA8** and **FA10** terminals.

---

## 1. Initialization & Non-Target Device Safety

Always gate hardware calls behind `SuntekFaceDevice.isAvailable()` so the same APK can safely run in emulators, CI environments, or non-SUNTEK devices without crashing:

```java
if (!SuntekFaceDevice.isAvailable()) {
    // Gracefully disable hardware-specific UI or run in software-only mode
    return;
}
SuntekFaceDevice device = SuntekFaceDevice.getInstance();
boolean compatible = device.isFirmwareCompatible(); // Verifies apiVersion >= 1.0 against the suntek service
```

The SDK lazy-loads internal Binder adapter classes only after probing the `suntek` system service, ensuring non-SUNTEK devices receive `false` from `isAvailable()` or a checked `RemoteException` rather than `NoClassDefFoundError`.

---

## 2. Listener Lifecycle Management

The SDK multiplexes GPIO and KeyEvent listeners locally per process and manages a single slot for Wiegand reads:

1. **Multi-Activity / Multi-Screen Apps**:
   In `onDestroy()` / `onStop()` of an individual screen, unregister **only the listener instances created by that screen**:
   ```java
   device.unregisterGpioListener(GpioPin.GPIO_4, thisScreenGpioListener);
   device.unregisterKeyEventListener(thisScreenKeyListener);
   device.stopWiegandReader(); // Only if this screen owns the Wiegand reader
   ```
2. **Process Shutdown Only**:
   Call `device.release()` only when the entire application process is tearing down hardware monitoring. `release()` performs non-blocking local cleanup (zero Binder IPC) and clears **all** local listeners across all screens, so calling it inside one sub-Activity would silence active listeners in other screens.
3. **Avoid Long Work Inside Callbacks**:
   `Callbacks.GpioListener.onChanged`, `Callbacks.WiegandCallback.onCardRead`, and `Callbacks.KeyEventListener.onKeyEvent` arrive on Binder callback threads (not the UI thread). Do not block them or call `registerGpioListener` for another pin synchronously inside `onChanged(...)`; post heavy work or UI updates to a `Handler` or executor.

---

## 3. Relay & Emergency Door Control

- **Use `pulseRelayAsync(durationMs, callback)` from the UI Thread**:
  It runs off the main thread (`face-relay` daemon worker), verifies and restores `RELAY(20)` to `GpioMode.OUTPUT` before energizing, and automatically retries `LOW` once if the system service transiently restarts while the door lock is open.
- **Synchronous `pulseRelay(durationMs)`**:
  Throws `IllegalStateException` if called on the Android main thread (`Looper.getMainLooper()`) to prevent ANRs. Call only from a worker thread.
- **Emergency Close Preemption**:
  Calling `device.writeGpio(GpioPin.RELAY, GpioState.LOW)` immediately preempts any in-flight `pulseRelay` / `pulseRelayAsync` sleep, cancels any queued `pulseRelayAsync` pulses awaiting execution, and leaves the relay `LOW`.
- **External GPIO Direction (`GPIO_4` / `GPIO_5`)**:
  On FA8 / FA10 terminals, external pigtail pins `GPIO_4` (`3`) and `GPIO_5` (`4`) default to `GpioMode.OUTPUT (HIGH)` at boot. Always call `device.setGpioMode(GpioPin.GPIO_4, GpioMode.INPUT)` before reading dry-contact inputs (door sensors, exit buttons) or registering a `Callbacks.GpioListener`.
- **Warning on `GpioPin.RELAY` Direction**:
  Do not set `GpioPin.RELAY (20)` to `GpioMode.INPUT` in production; while the SDK restores `OUTPUT` inside `pulseRelay`, raw `writeGpio` calls follow current pin direction.

---

## 4. Threading Rules

| Method Group | Safe on Main UI Thread? | Notes |
| :--- | :--- | :--- |
| `pulseRelayAsync(...)` | **Yes** | Runs on internal worker; callbacks fire on `face-relay` thread |
| `pulseRelay(...)`, `readWiegandBlocking()` | **No** | Throws `IllegalStateException` on main thread |
| SeekBar / Slider `setLightBrightness(...)` | Coalesce / throttle first | Rapid drag events should be coalesced on a background worker rather than issuing dozens of synchronous Binder IPC calls per second |
| Standard getters/setters (`getSerialNo`, `setLcdBrightness`, etc.) | Fast IPC, prefer worker thread during batch init | Keep batch hardware startup queries off the UI thread |

---

## 5. R8 / ProGuard Release Builds

`sdk/suntek-face-sdk-v2.1.1.jar` embeds `META-INF/proguard/suntek-face-sdk.pro`. Under Android Gradle Plugin with `minifyEnabled true`:

- All public API classes and enums in `com.suntek.face.sdk.**` are preserved.
- Multiplexed native AIDL callback adapters (`Callbacks$Native*`) are preserved even when invoked via reflection.
- Generic signatures (`List<String>`, `Map<String, String>`) are kept via `-keepattributes Signature,InnerClasses,EnclosingMethod`.
- Missing compile-time platform classes (`android.os.ServiceManager`, `com.suntek.ISuntekManager*`, etc.) carry `-dontwarn` directives automatically.
- **Optional Sample NFC Driver**: Apps adopting the sample's `lc.jar` + `libcomPro.so` contactless reader integration must also preserve JNI entry points (`-keep class lc.** { *; }`, as shown in `sample-android/app/proguard-rules.pro`) and keep native `.so` files uncompressed (`useLegacyPackaging = false`).

---

## 6. Known Platform Operational Notes

1. **App Keep-Alive (`setAppKeepLive` / `setForegroundAppKeepLive` / `removeAppKeepLive`)**:
   - The SDK deduplicates identical background/foreground keep-alive registrations per connection epoch.
   - `removeAppKeepLive()` clears active foreground keep-alive state in the firmware service, while previously scheduled background keep-alive checks remain active until reboot. Only call `setAppKeepLive()` in long-running production kiosk services that truly require process persistence; do not call it transiently during diagnostics.
2. **Scheduled Power On/Off (`AlarmConfig`)**:
   - Calling `setPowerOnOffAlarm` / `setPowerOnOffAlarmCycle` overwrites existing firmware RTC alarm properties. Always inspect `getPowerOnOffAlarmConfig()` first if customer schedules may already exist.
   - `weekdays` accepts digits `1..7` (Monday..Sunday), automatically sorted and deduplicated by the SDK before calling firmware; only required when `type == AlarmCycleType.WEEKLY`.
3. **LCD Backlight & Auto-Fed Watchdog**:
   - `setLcdBrightness()` invokes the system service and falls back to writable `/sys/class/backlight/backlight*/brightness` nodes so panel dimming works cleanly even when firmware platform hooks are empty; `getLcdBrightness()` reads back the active node value (`0..255`).
   - Unified Android 14 firmware enables hardware watchdog auto-feeding by default (`ro.suntek.watchdog.auto_feed=true`, default timeout `-1`); confirm this property before manually managing `enableWatchdog(true)` in production.
4. **Status Bar & NavBar Modes**:
   - Use `NavBarMode.HIDE_ALWAYS (2)` / `NavBarMode.HIDE_ALWAYS_FOREVER (5)` when swipe-from-bottom gesture recovery must be blocked in kiosk apps.
   - Some firmware builds require a `reboot()` for `StatusBarMode` changes to fully propagate to SystemUI; verify on your target device configuration.
5. **System Service Restarts**:
   - If `system_server` restarts at runtime, the SDK detects binder death via `IBinder.DeathRecipient`, evicts the stale connection, and automatically re-registers active continuous Wiegand, GPIO, and KeyEvent listeners with exponential backoff.

---

## 7. Recommended Sample Patterns (`sample-android/`)

`sample-android/` follows production-safe UI and threading patterns you can reuse directly in commercial kiosk apps:

1. **Off-UI-Thread Initialization**: Run Binder IPC, serial I/O, audio routing, and native NFC driver loading (`NfcReaderEngine`) on background executors rather than blocking `Activity.onCreate()`.
2. **Coalesced Slider Updates**: Collapse rapid `SeekBar` drag events before calling `setLightBrightness()` so fill-light adjustment stays smooth without flooding Binder.
3. **Streaming Audio Playback**: Allocate `AudioTrack` in `MODE_STREAM` and wait for `getPlaybackHeadPosition()` to drain before calling `stop()` / `release()`.
4. **Lazy Module Setup**: Initialize secondary hardware panels only when opened so cold app startup stays fast.
