# Compose's default rules already preserve Skiko JNI bindings and Kotlin serializers.
# The desktop plugin does not load consumer rules embedded in dependency JARs.

# JNA resolves native entry points and its own JNI bindings by name.
-keep class com.sun.jna.** { *; }
-keep interface * extends com.sun.jna.Library { *; }
-keep interface * extends com.sun.jna.Callback { <methods>; }
-keep class * implements com.sun.jna.Callback { <methods>; }
-keep class * extends com.sun.jna.Structure { *; }

# OkHttp 5.5.1 selects these optional TLS providers only when explicitly installed.
# The bundled JDK uses its built-in Jdk9Platform; Graal classes are native-image tooling.
-dontwarn org.bouncycastle.**
-dontwarn org.conscrypt.**
-dontwarn org.openjsse.**
-dontwarn com.oracle.svm.core.annotate.**
-dontwarn org.graalvm.nativeimage.**

# Ktor 3.6.2: META-INF/proguard/ktor.pro.
-keepclassmembers class io.ktor.** {
    volatile <fields>;
}
-keepclassmembernames class io.ktor.** {
    volatile <fields>;
}
-keep class io.ktor.client.engine.** implements io.ktor.client.HttpClientEngineContainer { *; }

# Provider named by ktor-serialization-kotlinx-json's META-INF/services entry.
-keep class * implements io.ktor.serialization.kotlinx.KotlinxSerializationExtensionProvider { *; }

# Coil 3.6.3: META-INF/proguard/proguard-rules.pro.
-keep class coil3.util.DecoderServiceLoaderTarget { *; }
-keep class coil3.util.FetcherServiceLoaderTarget { *; }
-keep class coil3.util.ServiceLoaderComponentRegistry { *; }
-keep class * implements coil3.util.DecoderServiceLoaderTarget { *; }
-keep class * implements coil3.util.FetcherServiceLoaderTarget { *; }
-keepclassmembers class coil3.** { volatile <fields>; }

# Coroutines 1.11.0 GC anchors, in addition to Compose's default coroutines rules.
-keepclassmembers class kotlinx.coroutines.flow.ReadonlySharedFlow {
    kotlinx.coroutines.Job job;
}
-keepclassmembers class kotlinx.coroutines.flow.ReadonlyStateFlow {
    kotlinx.coroutines.Job job;
}

# Preserve enum values()/valueOf() for reflection (e.g. EnumMap in JmDNS ServiceInfo$Fields,
# Ktor, OkHttp, and app enums).
-keepclassmembers enum * {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}

# JmDNS resolves ServiceInfo$Fields via EnumMap and performs internal mDNS state/record lookups.
-keep class javax.jmdns.** { *; }

# Desktop native audio engine JNI bridge (native-audio-desktop).
-keep class com.yawave.app.audio.JvmNativeAudioJni {
    native <methods>;
    *;
}
-keep class com.yawave.app.audio.JvmOkHttpRangeStream {
    public static *** readRange(long, java.lang.String, java.lang.String, long, long);
    public static void cancelRequest(long);
}
-keep class com.yawave.app.audio.JvmOkHttpRangeStream$RangeResult {
    public <fields>;
    public <init>(...);
}
-keep interface com.yawave.app.audio.JvmNativePcmCallback {
    public boolean onPcmChunk(short[], int);
}
-keep class * implements com.yawave.app.audio.JvmNativePcmCallback {
    public boolean onPcmChunk(short[], int);
}

# ONNX Runtime JNI bindings and callbacks invoked from native code.
# Fp16Conversions uses signature-polymorphic MethodHandle.invokeExact(short)/(float),
# which ProGuard flags as an unresolved library member on java.lang.invoke.MethodHandle.
-keep class ai.onnxruntime.** { *; }
-dontwarn ai.onnxruntime.platform.Fp16Conversions
