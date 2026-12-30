# Keep JNI bridge entry points and native methods for libyawave_audio.so
-keep class com.yawave.audio.nativeengine.NativeAudioJni {
    native <methods>;
}

-keep class com.yawave.audio.nativeengine.OkHttpRangeStream {
    public static com.yawave.audio.nativeengine.OkHttpRangeStream$RangeResult readRange(long, java.lang.String, java.lang.String, long, long);
    public static void cancelRequest(long);
}

-keep class com.yawave.audio.nativeengine.OkHttpRangeStream$RangeResult {
    <fields>;
    <methods>;
}

-keep interface com.yawave.audio.nativeengine.NativePcmCallback {
    public boolean onPcmChunk(short[], int);
}
