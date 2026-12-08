# Consumer ProGuard/R8 rules for SUNTEK Face Terminal SDK are automatically merged from
# META-INF/proguard/suntek-face-sdk.pro inside sdk/suntek-face-sdk-v2.1.0.jar.
-dontwarn android.hardware.camera2.**

# Preserve JNI bridge class for optional USB/UART NFC reader driver in sample-android.
-keep class lc.comproCall { *; }
-keep class lc.comproCall$* { *; }
