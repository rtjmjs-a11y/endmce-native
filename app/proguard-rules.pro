# Keep JNI entry points and their class name.
-keep class com.endmce.app.core.NativeBridge { *; }

# Wireless-debugging ADB client (LibADB) + its certificate/TLS helpers.
-keep class io.github.muntashirakon.adb.** { *; }
-keep class android.sun.security.** { *; }
-keep class android.sun.misc.** { *; }
-keep class org.lsposed.hiddenapibypass.** { *; }
-keep class org.bouncycastle.** { *; }
-keep class com.android.org.conscrypt.** { *; }
-dontwarn io.github.muntashirakon.adb.**
-dontwarn android.sun.**
-dontwarn org.bouncycastle.**
-dontwarn org.conscrypt.**
-dontwarn com.android.org.conscrypt.**
