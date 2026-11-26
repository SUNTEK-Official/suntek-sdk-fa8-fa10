# FA8 Light Control Guide

> SDK: `FA8API-SUNTEK.jar` (package `com.suntek.SUNTEK`)
> Target devices: FA8 series (RK3576 platform, Android 14)
> All measurements in this document were taken on a production FA8 unit (`ro.product.model = FA8`, API version 1.2).

---

## 1. Overview

The FA8 has **two distinct categories of lights**. They are controlled through completely different APIs, and understanding this distinction is the first thing to get right:

| Category | Includes | Control method | Capability |
|---|---|---|---|
| **Fill lights** | White, infrared, red, green, blue | Brightness API (PWM dimming) | White: 0–255 dimming (verified). Infrared: 0–255 channel (emission unconfirmed). Red/green: on/off channel (no light observed). Blue: no channel |
| **Onboard indicators** | Top blue LED, top red LED | GPIO API (logic level) | On/off only, no dimming |

**Do not mix the two.** Calling the GPIO API on a fill light has no effect, and calling the brightness API on an indicator has no effect either — and in both cases no error is returned, which makes it easy to wrongly conclude that the hardware is faulty.

### 1.1 Important: what was actually verified

Testing was carried out on a production FA8 unit, and **only the white fill light produced visible light**. The red, green and infrared channels exist in software and respond to API calls, but **no light output was observed from any of them**. The blue fill channel does not exist on this model at all.

A successful API call therefore does **not** prove that a given colour emits light. Sections 5 and 9 explain how to check this per unit. In short:

| Colour | API responds | Light output seen |
|---|---|---|
| White (18) | Yes | **Yes — confirmed** |
| Red (15) | Yes | No |
| Green (16) | Yes | No |
| Blue (17) | No | No (no channel) |
| Infrared (19) | Yes | Not visible to the eye; emission unconfirmed |

This guide treats the **white fill light as the only verified, customer-visible light function**. The other channels are documented as "control channel present, light output not confirmed".

---

## 2. Prerequisites

### 2.1 Add the SDK

Copy `FA8API-SUNTEK.jar` into your project's `app/libs/` folder:

```gradle
dependencies {
    implementation files('libs/FA8API-SUNTEK.jar')
}
```

### 2.2 Initialize

Initialize once, in `Application.onCreate()` or in your first Activity:

```java
import com.suntek.SUNTEK;

SUNTEK.init(getApplicationContext());
SUNTEK mAPI = SUNTEK.getInstance();
```

> If `SUNTEK.getInstance()` is called before `init()`, it will not return a usable instance. Always keep this order.

---

## 3. Quick Start

Three lines to switch on the white fill light at a given brightness:

```java
SUNTEK mAPI = SUNTEK.getInstance();

mAPI.setLightBrightness(SUNTEK.LIGHT_WHITE, 200);   // 0-255, 200 is roughly 78%
```

Switch it off:

```java
SUNTEK.setLightState(SUNTEK.Light.Light_White, false);
```

---

## 4. API Reference

### 4.1 Fill lights (brightness channel)

| Purpose | Method | Notes |
|---|---|---|
| Turn on (fixed level) | `SUNTEK.setLightState(SUNTEK.Light, boolean)` | **Static.** `true` internally writes a fixed value of 204 |
| Query on/off state | `SUNTEK.getLightState(SUNTEK.Light)` | **Static.** Returns `true` when brightness > 0 |
| Set brightness | `mAPI.setLightBrightness(int index, int value)` | **Instance.** `value` 0–255; 0 turns the light off |
| Set brightness (enum) | `SUNTEK.setLightBrightness(SUNTEK.Light, int)` | **Static.** Equivalent to the row above |
| Read brightness | `mAPI.getLightBrightness(int index)` | **Instance** |

The `SUNTEK.Light` enum contains only five values and **does not cover the onboard indicators**:

```
Light_Red / Light_Green / Light_Blue / Light_White / Light_InfraredLed
```

### 4.2 Onboard indicators (GPIO channel)

| Purpose | Method |
|---|---|
| Set state | `mAPI.setGpioState(int index, SUNTEK.GpioState.HIGH / LOW)` |
| Read state | `mAPI.getGpioState(int index)` → `HIGH` / `LOW` / `UNKNOWN` |
| Set direction | `mAPI.setGpioMode(int index, SUNTEK.GpioMode.OUTPUT)` |
| Listen for input | `mAPI.listenGpio(int index, SUNTEK.GpioListenerCallback)` |

The onboard LEDs are already configured as `OUTPUT` at the factory, so calling `setGpioMode` beforehand is normally **not** required.

### 4.3 Index constants

| Constant | Value | Description | Control path |
|---|---|---|---|
| `LIGHT_RED` | 15 | Red fill light | Brightness API (on/off only) |
| `LIGHT_GREEN` | 16 | Green fill light | Brightness API (on/off only) |
| `LIGHT_BLUE` | 17 | Blue fill light | Brightness API (no channel on this model) |
| `LIGHT_WHITE` | 18 | White fill light | Brightness API (dimmable) |
| `LIGHT_INFRARED` | 19 | Infrared fill light | Brightness API (channel responds; emission unconfirmed) |
| `LIGHT_BOARD_BLUE` | 24 | Top blue indicator | GPIO |
| `LIGHT_BOARD_RED` | 28 | Top red indicator | GPIO |
| `LIGHT_CAMERA_EXTERNAL_INFRARED` | 29 | External IR board enable | GPIO (not wired on this model) |
| `LIGHT_BOARD_YELLOW` | 30 | Top yellow indicator | GPIO (not present on this model) |

---

## 5. Measured Capability on This Model

Each channel was written with the value 128, then read back while the pin state was observed directly. A visual check was also performed on the light window.

| Index | Light | Read-back after writing 128 | Light output observed | What you can rely on |
|---|---|---|---|---|
| 15 | Red fill | 255 | **None** | Enable pin goes high, but the value is not used as a duty cycle and no light was seen |
| 16 | Green fill | 255 | **None** | Same as red |
| 17 | Blue fill | 0 | None | **No such channel** on this model |
| 18 | White fill | 128 | **Yes — confirmed** | ✅ Full 0–255 dimming, verified |
| 19 | Infrared fill | 128 | Not visible to the eye | Channel responds and read-back is accurate, but emission is unconfirmed |
| 24 | Top blue LED | — | Blue LED lit (default state) | GPIO on/off works |
| 28 | Top red LED | — | Not confirmed | GPIO state reads back correctly; visual confirmation not recorded |

How to interpret the results:

- **Reads back the value you wrote (64, 128, …) and the light is visibly on** → genuine PWM dimming, fully usable. On this model this applies to the white channel only.
- **Always reads back 255** → the value is not used as a duty cycle; the pin is driven as an enable. On this model the red and green channels behave this way **and no light output was observed**, so do not treat them as working lights.
- **Reads back 0 and nothing happens** → this model has no such channel.

> **Caution:** a correct read-back only proves that the control channel responds. It does **not** prove that an emitter is fitted and lit. Always confirm with your own eyes (or a phone camera for infrared) before committing a feature to a colour other than white.

---

## 6. Common Scenarios

### 6.1 White fill light: on, dim, off

```java
SUNTEK mAPI = SUNTEK.getInstance();

// 80%
mAPI.setLightBrightness(SUNTEK.LIGHT_WHITE, 204);

// 30%
mAPI.setLightBrightness(SUNTEK.LIGHT_WHITE, 76);

// Off
mAPI.setLightBrightness(SUNTEK.LIGHT_WHITE, 0);

// Read the current level (accurate for the white light: read-back equals written)
int level = mAPI.getLightBrightness(SUNTEK.LIGHT_WHITE);
```

> Brightness reference: 0 off / 51 20% / 102 40% / 153 60% / 204 80% / 255 100%.

### 6.2 Infrared fill light

```java
// Infrared at maximum
mAPI.setLightBrightness(SUNTEK.LIGHT_INFRARED, 255);

// Off
mAPI.setLightBrightness(SUNTEK.LIGHT_INFRARED, 0);
```

Infrared and white are **two independent hardware channels** (each on its own PWM controller). They do not interfere: changing the white light will not affect infrared, and vice versa.

> **Not verified as a light source.** The infrared control channel responds correctly, but on the unit we tested **no emission could be confirmed** — the external IR board enable pin (index 29) is not registered on that unit. Treat infrared as "API works, emitter presence to be confirmed on your hardware".

**How to confirm the infrared is actually emitting:** IR is invisible to the human eye (850 nm shows only a very faint deep red; 940 nm is completely invisible). Point a **phone camera** at the fill-light window — a purple-white glow on the screen means it is working. If the camera sees nothing, the emitter is not fitted on that unit, even though the API call succeeds.

### 6.3 Red / green fill lights (control channel present, light output not confirmed)

```java
// On
mAPI.setLightBrightness(SUNTEK.LIGHT_RED, 1);

// Off
mAPI.setLightBrightness(SUNTEK.LIGHT_RED, 0);

// The state API works too and is clearer in intent
SUNTEK.setLightState(SUNTEK.Light.Light_Red, true);
SUNTEK.setLightState(SUNTEK.Light.Light_Red, false);
```

> **⚠ Do not design a feature around red or green without checking your unit first.** On the unit we tested, these calls returned success and the enable pin went high, but **no red or green light was visible**. Two things follow:
>
> - If your hardware has no red/green emitter fitted, the API will still "succeed" silently.
> - Do not try to dim red or green. Writing 100 and writing 255 give an identical result, and the read-back is always 255.
>
> Confirm with your eyes before relying on these colours, and verify the first production batch of every new hardware revision.

### 6.4 Onboard indicators (GPIO)

```java
// Blue on
mAPI.setGpioState(SUNTEK.LIGHT_BOARD_BLUE, SUNTEK.GpioState.HIGH);
// Blue off
mAPI.setGpioState(SUNTEK.LIGHT_BOARD_BLUE, SUNTEK.GpioState.LOW);

// Red on / off
mAPI.setGpioState(SUNTEK.LIGHT_BOARD_RED, SUNTEK.GpioState.HIGH);
mAPI.setGpioState(SUNTEK.LIGHT_BOARD_RED, SUNTEK.GpioState.LOW);

// Read state
boolean on = mAPI.getGpioState(SUNTEK.LIGHT_BOARD_BLUE) == SUNTEK.GpioState.HIGH;
```

> The top blue LED is **lit continuously by default from boot** and serves as the "device healthy" indicator. Confirm with your product team before taking it over, so the two meanings do not conflict.

### 6.5 Blinking (implemented in software)

GPIO has no hardware blink function, so toggle it from software:

```java
private final Handler handler = new Handler(Looper.getMainLooper());
private boolean blinkOn = false;
private Runnable blinkTask;

private void startBlink(int index, long intervalMs) {
    blinkTask = new Runnable() {
        @Override public void run() {
            blinkOn = !blinkOn;
            mAPI.setGpioState(index, blinkOn ? SUNTEK.GpioState.HIGH : SUNTEK.GpioState.LOW);
            handler.postDelayed(this, intervalMs);
        }
    };
    handler.post(blinkTask);
}

private void stopBlink(int index) {
    if (blinkTask != null) handler.removeCallbacks(blinkTask);
    blinkTask = null;
    mAPI.setGpioState(index, SUNTEK.GpioState.LOW);   // Leave it off
}
```

For a "breathing" effect on the white light, sweep the brightness between 0 and 255 in steps (20–30 ms per step works well):

```java
for (int v = 0; v <= 255; v += 5) {
    mAPI.setLightBrightness(SUNTEK.LIGHT_WHITE, v);
    Thread.sleep(25);
}
```

### 6.6 Reset all lights before exiting

```java
public static void allLightsOff(SUNTEK mAPI) {
    mAPI.setLightBrightness(SUNTEK.LIGHT_WHITE, 0);
    mAPI.setLightBrightness(SUNTEK.LIGHT_INFRARED, 0);
    mAPI.setLightBrightness(SUNTEK.LIGHT_RED, 0);
    mAPI.setLightBrightness(SUNTEK.LIGHT_GREEN, 0);
    mAPI.setGpioState(SUNTEK.LIGHT_BOARD_RED, SUNTEK.GpioState.LOW);
    // Recommended: restore the blue LED to HIGH so the device still reads as "healthy"
    mAPI.setGpioState(SUNTEK.LIGHT_BOARD_BLUE, SUNTEK.GpioState.HIGH);
}
```

---

## 7. Recommended Wrapper (ready to copy)

```java
package com.your.app.hardware;

import android.os.Handler;
import android.os.Looper;

import com.suntek.SUNTEK;

/**
 * Light control helper for FA8.
 * Fill lights use the brightness channel; onboard indicators use GPIO.
 * The distinction is handled internally.
 */
public final class LightController {

    public static final int WHITE    = SUNTEK.LIGHT_WHITE;      // 18, dimmable
    public static final int INFRARED = SUNTEK.LIGHT_INFRARED;   // 19, dimmable channel
    public static final int RED      = SUNTEK.LIGHT_RED;        // 15, on/off only
    public static final int GREEN    = SUNTEK.LIGHT_GREEN;      // 16, on/off only

    private static final int BOARD_BLUE = SUNTEK.LIGHT_BOARD_BLUE;  // 24
    private static final int BOARD_RED  = SUNTEK.LIGHT_BOARD_RED;   // 28

    private final SUNTEK api;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private Runnable blinkTask;

    public LightController() {
        this.api = SUNTEK.getInstance();
    }

    /** Set brightness of a fill light, 0-255; out-of-range values are clamped */
    public void setBrightness(int lightIndex, int value) {
        if (value < 0) value = 0;
        if (value > 255) value = 255;
        api.setLightBrightness(lightIndex, value);
    }

    /** Turn a fill light on at the given level (defaults to 204 when value <= 0) */
    public void on(int lightIndex, int value) {
        setBrightness(lightIndex, value <= 0 ? 204 : value);
    }

    /** Turn a fill light off */
    public void off(int lightIndex) {
        api.setLightBrightness(lightIndex, 0);
    }

    /** Read the current brightness of a fill light */
    public int getBrightness(int lightIndex) {
        return api.getLightBrightness(lightIndex);
    }

    /** Top blue indicator on/off */
    public void setBlueIndicator(boolean on) {
        api.setGpioState(BOARD_BLUE, on ? SUNTEK.GpioState.HIGH : SUNTEK.GpioState.LOW);
    }

    /** Top red indicator on/off */
    public void setRedIndicator(boolean on) {
        api.setGpioState(BOARD_RED, on ? SUNTEK.GpioState.HIGH : SUNTEK.GpioState.LOW);
    }

    /** Blink an onboard indicator */
    public void blinkIndicator(int boardIndex, long intervalMs) {
        stopBlink();
        blinkTask = new Runnable() {
            private boolean state = false;
            @Override public void run() {
                state = !state;
                api.setGpioState(boardIndex,
                        state ? SUNTEK.GpioState.HIGH : SUNTEK.GpioState.LOW);
                handler.postDelayed(this, intervalMs);
            }
        };
        handler.post(blinkTask);
    }

    /** Stop blinking (leaves the LED in its last state) */
    public void stopBlink() {
        if (blinkTask != null) {
            handler.removeCallbacks(blinkTask);
            blinkTask = null;
        }
    }

    /**
     * Check whether a fill light supports real dimming.
     * true = dimmable; false = on/off only, or no channel.
     * Note: this tests the control channel only. It cannot tell whether an
     * emitter is physically fitted or actually emitting light.
     */
    public boolean isDimmable(int lightIndex) {
        int before = getBrightness(lightIndex);
        setBrightness(lightIndex, 64);
        int now = getBrightness(lightIndex);
        setBrightness(lightIndex, Math.max(before, 0));
        return now == 64;
    }

    /** Reset everything */
    public void allOff() {
        stopBlink();
        setBrightness(WHITE, 0);
        setBrightness(INFRARED, 0);
        setBrightness(RED, 0);
        setBrightness(GREEN, 0);
        setRedIndicator(false);
        setBlueIndicator(true);
    }
}
```

---

## 8. Important Notes

1. **`setLightState(x, true)` always writes 204.** It does not restore a previous level. To use a custom level, call `setLightState` **followed by** `setLightBrightness` — the order matters.

2. **The read-back value does not always equal the written value.** White and infrared read back accurately (see Section 5 regarding IR emission). Red and green return 255 for any non-zero value. **Never use the read-back of red/green as a brightness measurement** — it carries no brightness information.

3. **A successful call does not mean a light turned on.** On this model, `LIGHT_BLUE` (17) has no channel at all; `LIGHT_RED` (15) and `LIGHT_GREEN` (16) accept the call and drive the enable pin, but **produced no visible light** during testing; `LIGHT_CAMERA_EXTERNAL_INFRARED` (29) returns `UNKNOWN`. Always validate with your own eyes (or a phone camera for IR), never by return value alone. Only the white fill light has been confirmed to emit light.

4. **GPIO is binary, with no hardware fade.** Breathing and blinking must be driven in software. `listenGpio` is an **input** listener polling at roughly one-second intervals — not suitable for buttons or millisecond-level timing.

5. **State is not persisted.** After a reboot or power loss, lights return to their defaults (blue LED on, everything else off). Re-apply your settings when the app starts.

6. **The top blue LED is the system health indicator.** If your application needs exclusive control of it, make sure it does not conflict with that meaning.

7. **Avoid multiple apps controlling the same light.** The last writer wins, which shows up as lights appearing to change by themselves.

---

## 9. Compatibility Across Models and Firmware

Light capability **depends on the specific board and firmware**, so do not hard-code assumptions such as "the white light is always dimmable". Run a capability check before shipping to a new hardware batch:

```java
LightController lc = new LightController();
boolean whiteDimmable = lc.isDimmable(LightController.WHITE);       // expected true
boolean irDimmable    = lc.isDimmable(LightController.INFRARED);    // channel responds; emission NOT verified
boolean redDimmable   = lc.isDimmable(LightController.RED);         // expected false
```

> `isDimmable()` only tests whether the **control channel** accepts a value. It cannot detect whether an emitter is physically fitted. Always add a **visual check** before committing to a colour: look at the light window, and use a phone camera for infrared. On the unit we tested, only white passed both the software and the visual check.

Also note the **interface name used by the firmware**. This SDK binds to `com.innohi.IInnohiManager`. A small number of customized firmware builds rename it to `com.suntek.IInnohiManager`; with such firmware this JAR fails to bind and none of the hardware APIs (lights included) will work. To check:

```bash
adb shell service list | grep innohi
# Expected: xxx innohi: [com.innohi.IInnohiManager]
```

If the descriptor is anything other than `com.innohi.IInnohiManager`, contact us for the SDK build that matches your firmware.

---

## 10. Verifying on a Real Device

### 10.1 From application logs

```java
Log.i("LIGHT", "white=" + mAPI.getLightBrightness(SUNTEK.LIGHT_WHITE)
        + " ir=" + mAPI.getLightBrightness(SUNTEK.LIGHT_INFRARED));
```

```bash
adb logcat -s LIGHT
```

### 10.2 Reading the underlying nodes (debugging, requires root)

```bash
# Current white fill brightness (0-255)
adb shell "cat /sys/class/leds/led-white-pwm/brightness"

# Current infrared brightness
adb shell "cat /sys/class/leds/led-ir-pwm/brightness"

# Onboard indicator pin levels
adb shell "su 0 grep -E 'LIGHT_BOARD' /sys/kernel/debug/gpio"
```

### 10.3 Bypassing the application entirely

```bash
# White light to maximum
adb shell "echo 255 > /sys/class/leds/led-white-pwm/brightness"
# Off
adb shell "echo 0 > /sys/class/leds/led-white-pwm/brightness"

# Infrared on (observe the window through a phone camera)
adb shell "echo 255 > /sys/class/leds/led-ir-pwm/brightness"
adb shell "echo 0 > /sys/class/leds/led-ir-pwm/brightness"
```

If these commands light the LED but the SDK call does not, the issue is on the application side (missing initialization, wrong index, another app overriding it). If neither works, it is a hardware or firmware configuration issue.

---

## 11. FAQ

**Q1: I called `setLightBrightness` but nothing lights up.**
① Confirm the index is a fill light (15–19) and not an onboard indicator (24/28). ② Confirm the value is greater than 0. ③ Read the value back to see whether another app has overwritten it. ④ Check whether a hardware switch or fill-light mode has disabled it.

**Q2: The brightness will not change.**
That channel is probably on/off only (red, green). Use `isDimmable()` to check — a read-back of 255 means dimming is not supported.

**Q3: Red or green does not light up, even though the call succeeds.**
This is the behaviour we observed on our test unit: the API returns normally and the enable pin goes high, but no light is emitted. Confirm whether your hardware revision has red/green emitters fitted. Do not report this as a software defect without checking the light window first.

**Q4: The top indicator does not light up.**
Onboard LEDs require `setGpioState` with `HIGH`/`LOW`; `setLightBrightness` has no effect on them. Also confirm `getGpioMode()` returns `OUTPUT`.

**Q5: Infrared is on, but I see no light.**
This is expected — IR is invisible. Verify with a phone camera. If the camera shows nothing either, the unit has no IR emitter fitted; the API will still report success. Contact us to confirm the hardware configuration.

**Q6: `getGpioState` returns `UNKNOWN`.**
This means the index has no corresponding GPIO on this model (not registered, or not wired). It is not a call error. Index 29 (external IR enable) returns `UNKNOWN` on this model, for example.

**Q7: Lights revert after a reboot.**
This is by design. Light state is not persisted; re-apply it when the application starts.

---

## 12. Appendix: Full Constant Table

| Constant | Value | Constant | Value |
|---|---|---|---|
| `LIGHT_RED` | 15 | `LIGHT_BOARD_BLUE` | 24 |
| `LIGHT_GREEN` | 16 | `LIGHT_BOARD_RED` | 28 |
| `LIGHT_BLUE` | 17 | `LIGHT_CAMERA_EXTERNAL_INFRARED` | 29 |
| `LIGHT_WHITE` | 18 | `LIGHT_BOARD_YELLOW` | 30 |
| `LIGHT_INFRARED` | 19 | `PCIE_NET_POWER` | 31 |

---

*This document is based on API measurements and a visual inspection of a production FA8 unit on 2026-11-26. Only the white fill light was confirmed to emit light; the other colours are documented as control channels only. For hardware batches with a different configuration, the self-check described in Section 9 takes precedence.*
