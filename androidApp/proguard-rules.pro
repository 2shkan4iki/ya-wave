# Add project specific ProGuard rules here.
# You can control the set of applied configuration files using the
# proguardFiles setting in build.gradle.
#
# For more details, see
#   http://developer.android.com/guide/developing/tools/proguard.html

# If your project uses WebView with JS, uncomment the following
# and specify the fully qualified class name to the JavaScript interface
# class:
#-keepclassmembers class fqcn.of.javascript.interface.for.webview {
#   public *;
#}

# Uncomment this to preserve the line number information for
# debugging stack traces.
#-keepattributes SourceFile,LineNumberTable

# If you keep the line number information, uncomment this to
# hide the original source file name.
#-renamesourcefileattribute SourceFile

# Ktor's IntellijIdeaDebugDetector references java.lang.management APIs that do not
# exist on Android, guarded by a catch (Throwable) returning false.
-dontwarn java.lang.management.ManagementFactory
-dontwarn java.lang.management.RuntimeMXBean

# Keep home screen widget providers and action receiver instantiated by Android framework
-keep class com.yawave.app.widget.YaWaveWidgetLargeProvider {
    public <init>();
}
-keep class com.yawave.app.widget.YaWaveWidgetMediumProvider {
    public <init>();
}
-keep class com.yawave.app.widget.YaWaveWidgetSmallProvider {
    public <init>();
}
-keep class com.yawave.app.widget.WidgetActionReceiver {
    public <init>();
}

# Keep ONNX Runtime classes and members accessed via JNI from libonnxruntime4j_jni.so
# (onnxruntime-android's bundled proguard.txt only keeps telemetry classes).
-keep class ai.onnxruntime.** { *; }
-dontwarn ai.onnxruntime.platform.Fp16Conversions

# Strip verbose, debug, and info logging from release builds
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
    public static int i(...);
}
