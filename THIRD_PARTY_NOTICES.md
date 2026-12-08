# Third-Party Software Notices

Copyright (c) 2026 SUNTEK Technology Co., Ltd.

This repository distributes official **SUNTEK Technology Co., Ltd.** documentation, Java SDK artifacts, and first-party sample code, and bundles no third-party open-source source packages directly in `sdk/`.

## Included SDK Artifacts (v2.1.0)

- `sdk/suntek-face-sdk-v2.1.0.jar` — Unified SUNTEK FA8 / FA10 Android system SDK (`com.suntek.face.sdk.*`), built on Java 8 bytecode with embedded R8/ProGuard consumer rules (`META-INF/proguard/suntek-face-sdk.pro`).

## Legacy Artifacts (v1.0.0 / `legacy/v1` Branch)

- Archived on the `legacy/v1` branch and GitHub Release `v1.0.0` for terminals running pre-migration firmware (`FA8API-SUNTEK.jar` and `SdkApiJar_V1.250915.0914.aar`).

## Optional Sample Peripheral Driver (`sample-android/` Only)

- `sample-android/app/libs/lc.jar` and `sample-android/app/src/main/jniLibs/{arm64-v8a,armeabi-v7a}/libcomPro.so` — Third-party USB/UART contactless NFC reader JNI library used solely by the `NfcScanPanel` diagnostics tab in `sample-android/`. Not bundled inside `sdk/suntek-face-sdk-v2.1.0.jar`.
