#include <jni.h>
#include <pthread.h>

#include <algorithm>
#include <atomic>
#include <cstdint>
#include <cstring>
#include <string>
#include <vector>

#include "android_audio_engine.h"
#include "yawave_audio.h"

namespace {

std::atomic<JavaVM*> g_vm{nullptr};
pthread_key_t g_jni_detach_key{};
bool g_jni_detach_key_created = false;

jclass g_http_stream_cls = nullptr;
jmethodID g_read_range_mid = nullptr;
jmethodID g_cancel_request_mid = nullptr;

jclass g_range_result_cls = nullptr;
jfieldID g_rr_http_status_fid = nullptr;
jfieldID g_rr_total_length_fid = nullptr;
jfieldID g_rr_bytes_read_fid = nullptr;
jfieldID g_rr_accept_ranges_fid = nullptr;
jfieldID g_rr_error_code_fid = nullptr;
jfieldID g_rr_data_fid = nullptr;

jclass g_pcm_callback_cls = nullptr;
jmethodID g_pcm_on_chunk_mid = nullptr;

void detach_thread_on_exit(void* value) {
    auto* vm = static_cast<JavaVM*>(value);
    if (vm != nullptr && g_vm.load(std::memory_order_acquire) == vm) {
        vm->DetachCurrentThread();
    }
}

JNIEnv* get_jni_env() {
    JavaVM* vm = g_vm.load(std::memory_order_acquire);
    if (vm == nullptr) {
        return nullptr;
    }
    JNIEnv* env = nullptr;
    const jint status = vm->GetEnv(reinterpret_cast<void**>(&env), JNI_VERSION_1_6);
    if (status == JNI_OK && env != nullptr) {
        return env;
    }
    if (status == JNI_EDETACHED) {
        JavaVMAttachArgs args{};
        args.version = JNI_VERSION_1_6;
        args.name = "YaWave-NativeHttp";
        args.group = nullptr;
        if (vm->AttachCurrentThread(&env, &args) == JNI_OK && env != nullptr) {
            if (g_jni_detach_key_created) {
                pthread_setspecific(g_jni_detach_key, vm);
            }
            return env;
        }
    }
    return nullptr;
}

std::string jstring_to_utf8(JNIEnv* env, jstring jstr) {
    if (env == nullptr || jstr == nullptr) {
        return {};
    }
    const char* chars = env->GetStringUTFChars(jstr, nullptr);
    if (env->ExceptionCheck()) {
        env->ExceptionClear();
        if (chars != nullptr) {
            env->ReleaseStringUTFChars(jstr, chars);
        }
        return {};
    }
    if (chars == nullptr) {
        return {};
    }
    std::string out(chars);
    env->ReleaseStringUTFChars(jstr, chars);
    return out;
}

yw::android::AndroidAudioEngine* from_handle(jlong handle) {
    return reinterpret_cast<yw::android::AndroidAudioEngine*>(handle);
}

yw_http_response_t jni_http_read_range(
    void* /*user_data*/,
    uint64_t cancel_token_id,
    const char* url,
    const char* user_agent,
    int64_t offset,
    int64_t length,
    uint8_t* dst_buf
) {
    yw_http_response_t resp{};
    resp.http_status = 0;
    resp.total_length = -1;
    resp.bytes_read = 0;
    resp.accept_ranges = false;
    resp.error_code = YW_HTTP_TRANSIENT_IO;

    JNIEnv* env = get_jni_env();
    if (!env || !g_http_stream_cls || !g_read_range_mid) {
        return resp;
    }
    if (env->PushLocalFrame(16) != JNI_OK) {
        if (env->ExceptionCheck()) {
            env->ExceptionClear();
        }
        return resp;
    }

    jstring j_url = env->NewStringUTF(url ? url : "");
    jstring j_ua = env->NewStringUTF(user_agent ? user_agent : "");
    if (env->ExceptionCheck() || j_url == nullptr || j_ua == nullptr) {
        if (env->ExceptionCheck()) {
            env->ExceptionClear();
        }
        env->PopLocalFrame(nullptr);
        return resp;
    }

    jobject result = env->CallStaticObjectMethod(
        g_http_stream_cls,
        g_read_range_mid,
        static_cast<jlong>(cancel_token_id),
        j_url,
        j_ua,
        static_cast<jlong>(offset),
        static_cast<jlong>(length)
    );

    if (env->ExceptionCheck()) {
        env->ExceptionClear();
        env->PopLocalFrame(nullptr);
        return resp;
    }

    if (result != nullptr) {
        resp.http_status = env->GetIntField(result, g_rr_http_status_fid);
        resp.total_length = env->GetLongField(result, g_rr_total_length_fid);
        const int64_t reported_bytes = env->GetLongField(result, g_rr_bytes_read_fid);
        resp.accept_ranges = env->GetBooleanField(result, g_rr_accept_ranges_fid) == JNI_TRUE;
        resp.error_code = env->GetIntField(result, g_rr_error_code_fid);

        auto data = static_cast<jbyteArray>(env->GetObjectField(result, g_rr_data_fid));
        if (!env->ExceptionCheck() && data != nullptr && dst_buf != nullptr &&
            reported_bytes > 0 && length > 0) {
            const jsize arr_len = env->GetArrayLength(data);
            const int64_t clamped = std::min<int64_t>(
                reported_bytes,
                std::min<int64_t>(length, static_cast<int64_t>(arr_len))
            );
            if (clamped > 0) {
                env->GetByteArrayRegion(
                    data,
                    0,
                    static_cast<jsize>(clamped),
                    reinterpret_cast<jbyte*>(dst_buf)
                );
                if (!env->ExceptionCheck()) {
                    resp.bytes_read = clamped;
                }
            }
        }
        if (env->ExceptionCheck()) {
            env->ExceptionClear();
            resp.bytes_read = 0;
            resp.error_code = YW_HTTP_TRANSIENT_IO;
        }
    }

    env->PopLocalFrame(nullptr);
    return resp;
}

void jni_http_cancel_request(void* /*user_data*/, uint64_t cancel_token_id) {
    JNIEnv* env = get_jni_env();
    if (!env || !g_http_stream_cls || !g_cancel_request_mid) {
        return;
    }
    if (env->PushLocalFrame(8) != JNI_OK) {
        if (env->ExceptionCheck()) {
            env->ExceptionClear();
        }
        return;
    }
    env->CallStaticVoidMethod(
        g_http_stream_cls,
        g_cancel_request_mid,
        static_cast<jlong>(cancel_token_id)
    );
    if (env->ExceptionCheck()) {
        env->ExceptionClear();
    }
    env->PopLocalFrame(nullptr);
}

struct AnalyzePcmContext {
    JNIEnv* env = nullptr;
    jobject callback = nullptr;
    jmethodID on_pcm_mid = nullptr;
    jshortArray reusable_buf = nullptr;
    jsize reusable_cap = 0;
};

bool jni_analyze_pcm_callback(
    void* user_data,
    const int16_t* samples,
    int32_t sample_count
) {
    auto* ctx = static_cast<AnalyzePcmContext*>(user_data);
    if (!ctx || !ctx->env || !ctx->callback || !ctx->on_pcm_mid) {
        return false;
    }
    if (samples == nullptr || sample_count <= 0) {
        return true;
    }

    JNIEnv* env = ctx->env;
    if (ctx->reusable_buf == nullptr || static_cast<jsize>(sample_count) > ctx->reusable_cap) {
        if (ctx->reusable_buf != nullptr) {
            env->DeleteLocalRef(ctx->reusable_buf);
            ctx->reusable_buf = nullptr;
            ctx->reusable_cap = 0;
        }
        ctx->reusable_buf = env->NewShortArray(static_cast<jsize>(sample_count));
        if (env->ExceptionCheck() || ctx->reusable_buf == nullptr) {
            if (env->ExceptionCheck()) {
                env->ExceptionClear();
            }
            return false;
        }
        ctx->reusable_cap = static_cast<jsize>(sample_count);
    }

    env->SetShortArrayRegion(
        ctx->reusable_buf,
        0,
        static_cast<jsize>(sample_count),
        reinterpret_cast<const jshort*>(samples)
    );
    if (env->ExceptionCheck()) {
        env->ExceptionClear();
        return false;
    }

    if (env->PushLocalFrame(8) != JNI_OK) {
        if (env->ExceptionCheck()) {
            env->ExceptionClear();
        }
        return false;
    }

    const jboolean cont = env->CallBooleanMethod(
        ctx->callback,
        ctx->on_pcm_mid,
        ctx->reusable_buf,
        static_cast<jint>(sample_count)
    );
    if (env->ExceptionCheck()) {
        env->ExceptionClear();
        env->PopLocalFrame(nullptr);
        return false;
    }

    env->PopLocalFrame(nullptr);
    return cont == JNI_TRUE;
}

void set_string_element_if_non_empty(JNIEnv* env, jobjectArray arr, jsize idx, const char* cstr) {
    if (cstr != nullptr && cstr[0] != '\0') {
        jstring jstr = env->NewStringUTF(cstr);
        if (env->ExceptionCheck() || jstr == nullptr) {
            if (env->ExceptionCheck()) {
                env->ExceptionClear();
            }
            env->SetObjectArrayElement(arr, idx, nullptr);
            if (env->ExceptionCheck()) {
                env->ExceptionClear();
            }
            return;
        }
        env->SetObjectArrayElement(arr, idx, jstr);
        if (env->ExceptionCheck()) {
            env->ExceptionClear();
        }
        env->DeleteLocalRef(jstr);
    } else {
        env->SetObjectArrayElement(arr, idx, nullptr);
        if (env->ExceptionCheck()) {
            env->ExceptionClear();
        }
    }
}

}  // namespace

extern "C" {

JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM* vm, void* /*reserved*/) {
    g_vm.store(vm, std::memory_order_release);
    JNIEnv* env = nullptr;
    if (vm->GetEnv(reinterpret_cast<void**>(&env), JNI_VERSION_1_6) != JNI_OK || env == nullptr) {
        g_vm.store(nullptr, std::memory_order_release);
        return JNI_ERR;
    }

    auto clear_and_fail = [env]() -> jint {
        if (env->ExceptionCheck()) {
            env->ExceptionClear();
        }
        if (g_http_stream_cls != nullptr) {
            env->DeleteGlobalRef(g_http_stream_cls);
            g_http_stream_cls = nullptr;
        }
        if (g_range_result_cls != nullptr) {
            env->DeleteGlobalRef(g_range_result_cls);
            g_range_result_cls = nullptr;
        }
        if (g_pcm_callback_cls != nullptr) {
            env->DeleteGlobalRef(g_pcm_callback_cls);
            g_pcm_callback_cls = nullptr;
        }
        g_pcm_on_chunk_mid = nullptr;
        if (g_jni_detach_key_created) {
            pthread_key_delete(g_jni_detach_key);
            g_jni_detach_key_created = false;
        }
        g_vm.store(nullptr, std::memory_order_release);
        return JNI_ERR;
    };

    if (pthread_key_create(&g_jni_detach_key, detach_thread_on_exit) == 0) {
        g_jni_detach_key_created = true;
    }

    jclass local_http_cls = env->FindClass("com/yawave/audio/nativeengine/OkHttpRangeStream");
    if (env->ExceptionCheck() || local_http_cls == nullptr) {
        return clear_and_fail();
    }
    g_http_stream_cls = static_cast<jclass>(env->NewGlobalRef(local_http_cls));
    env->DeleteLocalRef(local_http_cls);
    if (g_http_stream_cls == nullptr) {
        return clear_and_fail();
    }

    g_read_range_mid = env->GetStaticMethodID(
        g_http_stream_cls,
        "readRange",
        "(JLjava/lang/String;Ljava/lang/String;JJ)Lcom/yawave/audio/nativeengine/OkHttpRangeStream$RangeResult;"
    );
    if (env->ExceptionCheck() || g_read_range_mid == nullptr) {
        return clear_and_fail();
    }

    g_cancel_request_mid = env->GetStaticMethodID(
        g_http_stream_cls,
        "cancelRequest",
        "(J)V"
    );
    if (env->ExceptionCheck() || g_cancel_request_mid == nullptr) {
        return clear_and_fail();
    }

    jclass local_rr_cls = env->FindClass("com/yawave/audio/nativeengine/OkHttpRangeStream$RangeResult");
    if (env->ExceptionCheck() || local_rr_cls == nullptr) {
        return clear_and_fail();
    }
    g_range_result_cls = static_cast<jclass>(env->NewGlobalRef(local_rr_cls));
    env->DeleteLocalRef(local_rr_cls);
    if (g_range_result_cls == nullptr) {
        return clear_and_fail();
    }

    g_rr_http_status_fid = env->GetFieldID(g_range_result_cls, "httpStatus", "I");
    g_rr_total_length_fid = env->GetFieldID(g_range_result_cls, "totalLength", "J");
    g_rr_bytes_read_fid = env->GetFieldID(g_range_result_cls, "bytesRead", "J");
    g_rr_accept_ranges_fid = env->GetFieldID(g_range_result_cls, "acceptRanges", "Z");
    g_rr_error_code_fid = env->GetFieldID(g_range_result_cls, "errorCode", "I");
    g_rr_data_fid = env->GetFieldID(g_range_result_cls, "data", "[B");

    if (env->ExceptionCheck() || !g_rr_http_status_fid || !g_rr_total_length_fid ||
        !g_rr_bytes_read_fid || !g_rr_accept_ranges_fid || !g_rr_error_code_fid ||
        !g_rr_data_fid) {
        return clear_and_fail();
    }

    jclass local_pcm_cls = env->FindClass("com/yawave/audio/nativeengine/NativePcmCallback");
    if (env->ExceptionCheck() || local_pcm_cls == nullptr) {
        if (env->ExceptionCheck()) {
            env->ExceptionClear();
        }
    } else {
        g_pcm_callback_cls = static_cast<jclass>(env->NewGlobalRef(local_pcm_cls));
        env->DeleteLocalRef(local_pcm_cls);
        if (g_pcm_callback_cls != nullptr) {
            g_pcm_on_chunk_mid = env->GetMethodID(g_pcm_callback_cls, "onPcmChunk", "([SI)Z");
            if (env->ExceptionCheck() || g_pcm_on_chunk_mid == nullptr) {
                if (env->ExceptionCheck()) {
                    env->ExceptionClear();
                }
                env->DeleteGlobalRef(g_pcm_callback_cls);
                g_pcm_callback_cls = nullptr;
                g_pcm_on_chunk_mid = nullptr;
            }
        }
    }

    return JNI_VERSION_1_6;
}

JNIEXPORT void JNICALL JNI_OnUnload(JavaVM* vm, void* /*reserved*/) {
    JNIEnv* env = nullptr;
    if (vm->GetEnv(reinterpret_cast<void**>(&env), JNI_VERSION_1_6) == JNI_OK && env != nullptr) {
        if (g_http_stream_cls != nullptr) {
            env->DeleteGlobalRef(g_http_stream_cls);
            g_http_stream_cls = nullptr;
        }
        if (g_range_result_cls != nullptr) {
            env->DeleteGlobalRef(g_range_result_cls);
            g_range_result_cls = nullptr;
        }
        if (g_pcm_callback_cls != nullptr) {
            env->DeleteGlobalRef(g_pcm_callback_cls);
            g_pcm_callback_cls = nullptr;
        }
        g_pcm_on_chunk_mid = nullptr;
    }
    if (g_jni_detach_key_created) {
        pthread_key_delete(g_jni_detach_key);
        g_jni_detach_key_created = false;
    }
    g_vm.store(nullptr, std::memory_order_release);
}

JNIEXPORT jlong JNICALL
Java_com_yawave_audio_nativeengine_NativeAudioJni_nativeCreate(JNIEnv* /*env*/, jobject /*thiz*/) {
    yw_http_callbacks_t cb{};
    cb.user_data = nullptr;
    cb.read_range = jni_http_read_range;
    cb.cancel_request = jni_http_cancel_request;
    auto* engine = new yw::android::AndroidAudioEngine(&cb);
    return reinterpret_cast<jlong>(engine);
}

JNIEXPORT void JNICALL
Java_com_yawave_audio_nativeengine_NativeAudioJni_nativeDestroy(
    JNIEnv* /*env*/,
    jobject /*thiz*/,
    jlong handle
) {
    delete from_handle(handle);
}

JNIEXPORT void JNICALL
Java_com_yawave_audio_nativeengine_NativeAudioJni_nativeLoad(
    JNIEnv* env,
    jobject /*thiz*/,
    jlong handle,
    jstring url,
    jstring userAgent,
    jboolean autoPlay,
    jboolean expectFlac,
    jfloat normalizationDb,
    jfloat startPositionSec,
    jlong genId,
    jfloat retireFadeOutMs
) {
    auto* eng = from_handle(handle);
    if (!eng || !eng->core()) return;
    const std::string url_str = jstring_to_utf8(env, url);
    const std::string ua_str = jstring_to_utf8(env, userAgent);
    yw_engine_load(
        eng->core(),
        url_str.c_str(),
        ua_str.c_str(),
        autoPlay == JNI_TRUE,
        expectFlac == JNI_TRUE,
        normalizationDb,
        startPositionSec,
        static_cast<int64_t>(genId),
        retireFadeOutMs
    );
}

JNIEXPORT void JNICALL
Java_com_yawave_audio_nativeengine_NativeAudioJni_nativePreloadNext(
    JNIEnv* env,
    jobject /*thiz*/,
    jlong handle,
    jstring url,
    jstring userAgent,
    jboolean expectFlac,
    jfloat normalizationDb,
    jfloat startPositionSec
) {
    auto* eng = from_handle(handle);
    if (!eng || !eng->core()) return;
    const std::string url_str = jstring_to_utf8(env, url);
    const std::string ua_str = jstring_to_utf8(env, userAgent);
    yw_engine_preload_next(
        eng->core(),
        url_str.c_str(),
        ua_str.c_str(),
        expectFlac == JNI_TRUE,
        normalizationDb,
        startPositionSec
    );
}

JNIEXPORT void JNICALL
Java_com_yawave_audio_nativeengine_NativeAudioJni_nativeClearPreload(
    JNIEnv* /*env*/,
    jobject /*thiz*/,
    jlong handle
) {
    auto* eng = from_handle(handle);
    if (!eng || !eng->core()) return;
    yw_engine_clear_preload(eng->core());
}

JNIEXPORT void JNICALL
Java_com_yawave_audio_nativeengine_NativeAudioJni_nativePrepareCrossfade(
    JNIEnv* env,
    jobject /*thiz*/,
    jlong handle,
    jstring url,
    jstring userAgent,
    jboolean expectFlac,
    jfloat normalizationDb,
    jfloat startPositionSec
) {
    auto* eng = from_handle(handle);
    if (!eng || !eng->core()) return;
    const std::string url_str = jstring_to_utf8(env, url);
    const std::string ua_str = jstring_to_utf8(env, userAgent);
    yw_engine_prepare_crossfade(
        eng->core(),
        url_str.c_str(),
        ua_str.c_str(),
        expectFlac == JNI_TRUE,
        normalizationDb,
        startPositionSec
    );
}

JNIEXPORT jboolean JNICALL
Java_com_yawave_audio_nativeengine_NativeAudioJni_nativeCommitCrossfadeIfReady(
    JNIEnv* /*env*/,
    jobject /*thiz*/,
    jlong handle,
    jlong newGenId
) {
    auto* eng = from_handle(handle);
    if (!eng || !eng->core()) return JNI_FALSE;
    return yw_engine_commit_crossfade_if_ready(eng->core(), static_cast<int64_t>(newGenId))
        ? JNI_TRUE
        : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_com_yawave_audio_nativeengine_NativeAudioJni_nativeFinishCrossfade(
    JNIEnv* /*env*/,
    jobject /*thiz*/,
    jlong handle
) {
    auto* eng = from_handle(handle);
    if (!eng || !eng->core()) return;
    yw_engine_finish_crossfade(eng->core());
}

JNIEXPORT void JNICALL
Java_com_yawave_audio_nativeengine_NativeAudioJni_nativePlay(
    JNIEnv* /*env*/,
    jobject /*thiz*/,
    jlong handle
) {
    auto* eng = from_handle(handle);
    if (!eng || !eng->core()) return;
    yw_engine_play(eng->core());
}

JNIEXPORT void JNICALL
Java_com_yawave_audio_nativeengine_NativeAudioJni_nativePause(
    JNIEnv* /*env*/,
    jobject /*thiz*/,
    jlong handle
) {
    auto* eng = from_handle(handle);
    if (!eng || !eng->core()) return;
    yw_engine_pause(eng->core());
}

JNIEXPORT void JNICALL
Java_com_yawave_audio_nativeengine_NativeAudioJni_nativeStop(
    JNIEnv* /*env*/,
    jobject /*thiz*/,
    jlong handle
) {
    auto* eng = from_handle(handle);
    if (!eng || !eng->core()) return;
    yw_engine_stop(eng->core());
}

JNIEXPORT void JNICALL
Java_com_yawave_audio_nativeengine_NativeAudioJni_nativeSeekTo(
    JNIEnv* /*env*/,
    jobject /*thiz*/,
    jlong handle,
    jfloat positionSec
) {
    auto* eng = from_handle(handle);
    if (!eng || !eng->core()) return;
    yw_engine_seek_to(eng->core(), positionSec);
}

JNIEXPORT void JNICALL
Java_com_yawave_audio_nativeengine_NativeAudioJni_nativeSetVolume(
    JNIEnv* /*env*/,
    jobject /*thiz*/,
    jlong handle,
    jfloat volume
) {
    auto* eng = from_handle(handle);
    if (!eng || !eng->core()) return;
    yw_engine_set_volume(eng->core(), volume);
}

JNIEXPORT void JNICALL
Java_com_yawave_audio_nativeengine_NativeAudioJni_nativeSetMuted(
    JNIEnv* /*env*/,
    jobject /*thiz*/,
    jlong handle,
    jboolean muted
) {
    auto* eng = from_handle(handle);
    if (!eng || !eng->core()) return;
    yw_engine_set_muted(eng->core(), muted == JNI_TRUE);
}

JNIEXPORT void JNICALL
Java_com_yawave_audio_nativeengine_NativeAudioJni_nativeSetDuckGain(
    JNIEnv* /*env*/,
    jobject /*thiz*/,
    jlong handle,
    jfloat duckGain
) {
    auto* eng = from_handle(handle);
    if (!eng || !eng->core()) return;
    yw_engine_set_duck_gain(eng->core(), duckGain);
}

JNIEXPORT void JNICALL
Java_com_yawave_audio_nativeengine_NativeAudioJni_nativeSetNormalizeEnabled(
    JNIEnv* /*env*/,
    jobject /*thiz*/,
    jlong handle,
    jboolean enabled
) {
    auto* eng = from_handle(handle);
    if (!eng || !eng->core()) return;
    yw_engine_set_normalize_enabled(eng->core(), enabled == JNI_TRUE);
}

JNIEXPORT void JNICALL
Java_com_yawave_audio_nativeengine_NativeAudioJni_nativeSetTrackNormalizationDb(
    JNIEnv* /*env*/,
    jobject /*thiz*/,
    jlong handle,
    jfloat gainDb
) {
    auto* eng = from_handle(handle);
    if (!eng || !eng->core()) return;
    yw_engine_set_track_normalization_db(eng->core(), gainDb);
}

JNIEXPORT void JNICALL
Java_com_yawave_audio_nativeengine_NativeAudioJni_nativeSetPlaybackRate(
    JNIEnv* /*env*/,
    jobject /*thiz*/,
    jlong handle,
    jfloat rate,
    jboolean preservePitch
) {
    auto* eng = from_handle(handle);
    if (!eng || !eng->core()) return;
    yw_engine_set_playback_rate(eng->core(), rate, preservePitch == JNI_TRUE);
}

JNIEXPORT void JNICALL
Java_com_yawave_audio_nativeengine_NativeAudioJni_nativeSetEqualizer(
    JNIEnv* env,
    jobject /*thiz*/,
    jlong handle,
    jboolean enabled,
    jfloat preamp,
    jfloatArray gainsDb
) {
    auto* eng = from_handle(handle);
    if (!eng || !eng->core()) return;
    yw_eq_settings_t eq{};
    eq.enabled = (enabled == JNI_TRUE);
    eq.preamp = preamp;
    if (gainsDb != nullptr) {
        const jsize len = std::min<jsize>(env->GetArrayLength(gainsDb), 10);
        if (len > 0) {
            env->GetFloatArrayRegion(gainsDb, 0, len, eq.gains_db);
            if (env->ExceptionCheck()) {
                env->ExceptionClear();
                return;
            }
        }
    }
    yw_engine_set_equalizer(eng->core(), &eq);
}

JNIEXPORT void JNICALL
Java_com_yawave_audio_nativeengine_NativeAudioJni_nativeSetDeckDspFrame(
    JNIEnv* /*env*/,
    jobject /*thiz*/,
    jlong handle,
    jint role,
    jboolean enabled,
    jfloat volume,
    jfloat lowGain,
    jfloat midGain,
    jfloat highGain,
    jfloat lowCrossHz,
    jfloat highCrossHz,
    jboolean filterOrder24Db,
    jint filterMode,
    jfloat filterCutoffHz,
    jfloat filterQ,
    jfloat playbackRate,
    jboolean preservePitch,
    jfloat echoWet,
    jfloat echoFeedback,
    jfloat echoDelayMs,
    jint limiterMode,
    jfloat limiterCeilingLinear
) {
    auto* eng = from_handle(handle);
    if (!eng || !eng->core()) return;
    yw_deck_dsp_frame_t frame{};
    frame.enabled = (enabled == JNI_TRUE);
    frame.volume = volume;
    frame.low_gain = lowGain;
    frame.mid_gain = midGain;
    frame.high_gain = highGain;
    frame.low_cross_hz = lowCrossHz;
    frame.high_cross_hz = highCrossHz;
    frame.filter_order_24db = (filterOrder24Db == JNI_TRUE);
    frame.filter_mode = static_cast<yw_filter_mode_t>(filterMode);
    frame.filter_cutoff_hz = filterCutoffHz;
    frame.filter_q = filterQ;
    frame.playback_rate = playbackRate;
    frame.preserve_pitch = (preservePitch == JNI_TRUE);
    frame.echo_wet = echoWet;
    frame.echo_feedback = echoFeedback;
    frame.echo_delay_ms = echoDelayMs;
    frame.limiter_mode = static_cast<yw_limiter_mode_t>(limiterMode);
    frame.limiter_ceiling_linear = limiterCeilingLinear;
    yw_engine_set_deck_dsp_frame(eng->core(), static_cast<yw_deck_role_t>(role), &frame);
}

JNIEXPORT void JNICALL
Java_com_yawave_audio_nativeengine_NativeAudioJni_nativeClearDeckDspFrame(
    JNIEnv* /*env*/,
    jobject /*thiz*/,
    jlong handle,
    jint role
) {
    auto* eng = from_handle(handle);
    if (!eng || !eng->core()) return;
    yw_engine_set_deck_dsp_frame(eng->core(), static_cast<yw_deck_role_t>(role), nullptr);
}

JNIEXPORT void JNICALL
Java_com_yawave_audio_nativeengine_NativeAudioJni_nativeSetPairHeadroom(
    JNIEnv* /*env*/,
    jobject /*thiz*/,
    jlong handle,
    jfloat headroomLinear
) {
    auto* eng = from_handle(handle);
    if (!eng || !eng->core()) return;
    yw_engine_set_pair_headroom(eng->core(), headroomLinear);
}

JNIEXPORT void JNICALL
Java_com_yawave_audio_nativeengine_NativeAudioJni_nativeSetBassTapEnabled(
    JNIEnv* /*env*/,
    jobject /*thiz*/,
    jlong handle,
    jboolean enabled
) {
    auto* eng = from_handle(handle);
    if (!eng || !eng->core()) return;
    yw_engine_set_bass_tap_enabled(eng->core(), enabled == JNI_TRUE);
}

JNIEXPORT void JNICALL
Java_com_yawave_audio_nativeengine_NativeAudioJni_nativeSetKaraokeStem(
    JNIEnv* env,
    jobject /*thiz*/,
    jlong handle,
    jstring instWavPath,
    jfloat vocalLevel
) {
    auto* eng = from_handle(handle);
    if (!eng || !eng->core()) return;
    const std::string path_str = jstring_to_utf8(env, instWavPath);
    yw_engine_set_karaoke_stem(
        eng->core(),
        path_str.empty() ? nullptr : path_str.c_str(),
        vocalLevel
    );
}

JNIEXPORT void JNICALL
Java_com_yawave_audio_nativeengine_NativeAudioJni_nativeSetKaraokeVocalLevel(
    JNIEnv* /*env*/,
    jobject /*thiz*/,
    jlong handle,
    jfloat vocalLevel
) {
    auto* eng = from_handle(handle);
    if (!eng || !eng->core()) return;
    yw_engine_set_karaoke_vocal_level(eng->core(), vocalLevel);
}

JNIEXPORT void JNICALL
Java_com_yawave_audio_nativeengine_NativeAudioJni_nativeGetSnapshot(
    JNIEnv* env,
    jobject /*thiz*/,
    jlong handle,
    jintArray intFields,
    jlongArray longFields,
    jfloatArray floatFields,
    jobjectArray stringFields
) {
    auto* eng = from_handle(handle);
    if (!eng || !eng->core()) return;

    yw_engine_snapshot_t snap{};
    yw_engine_get_snapshot(eng->core(), &snap);

    if (intFields != nullptr && env->GetArrayLength(intFields) >= 6) {
        const jint ints[6] = {
            static_cast<jint>(snap.status),
            snap.buffering ? 1 : 0,
            snap.has_audible_output ? 1 : 0,
            snap.outgoing_active ? 1 : 0,
            snap.preload_ready ? 1 : 0,
            snap.preload_failed ? 1 : 0,
        };
        env->SetIntArrayRegion(intFields, 0, 6, ints);
        if (env->ExceptionCheck()) {
            env->ExceptionClear();
        }
    }

    if (longFields != nullptr && env->GetArrayLength(longFields) >= 5) {
        const jlong longs[5] = {
            static_cast<jlong>(snap.active_gen_id),
            static_cast<jlong>(snap.position_ms),
            static_cast<jlong>(snap.duration_ms),
            static_cast<jlong>(snap.buffered_ms),
            static_cast<jlong>(snap.preload_duration_ms),
        };
        env->SetLongArrayRegion(longFields, 0, 5, longs);
        if (env->ExceptionCheck()) {
            env->ExceptionClear();
        }
    }

    if (floatFields != nullptr && env->GetArrayLength(floatFields) >= 1) {
        const jfloat floats[1] = {snap.playback_rate};
        env->SetFloatArrayRegion(floatFields, 0, 1, floats);
        if (env->ExceptionCheck()) {
            env->ExceptionClear();
        }
    }

    if (stringFields != nullptr && env->GetArrayLength(stringFields) >= 4) {
        set_string_element_if_non_empty(env, stringFields, 0, snap.audio_codec);
        set_string_element_if_non_empty(env, stringFields, 1, snap.error_message);
        set_string_element_if_non_empty(env, stringFields, 2, snap.preload_codec);
        set_string_element_if_non_empty(env, stringFields, 3, snap.preload_error);
    }
}

JNIEXPORT jlong JNICALL
Java_com_yawave_audio_nativeengine_NativeAudioJni_nativeExactPositionMs(
    JNIEnv* /*env*/,
    jobject /*thiz*/,
    jlong handle
) {
    auto* eng = from_handle(handle);
    if (!eng || !eng->core()) return 0;
    return static_cast<jlong>(yw_engine_exact_position_ms(eng->core()));
}

JNIEXPORT jint JNICALL
Java_com_yawave_audio_nativeengine_NativeAudioJni_nativeDrainBassSamples(
    JNIEnv* env,
    jobject /*thiz*/,
    jlong handle,
    jfloatArray outTriples,
    jint maxCount
) {
    auto* eng = from_handle(handle);
    if (!eng || !eng->core() || outTriples == nullptr || maxCount <= 0) return 0;

    const jsize arr_len = env->GetArrayLength(outTriples);
    const int32_t capacity = std::min<int32_t>(maxCount, static_cast<int32_t>(arr_len / 3));
    if (capacity <= 0) return 0;

    static constexpr int32_t kStackCap = 64;
    yw_bass_sample_t stack_buf[kStackCap];
    std::vector<yw_bass_sample_t> heap_buf;
    yw_bass_sample_t* samples = stack_buf;
    if (capacity > kStackCap) {
        heap_buf.resize(static_cast<size_t>(capacity));
        samples = heap_buf.data();
    }

    const int32_t count = yw_engine_drain_bass_samples(eng->core(), samples, capacity);
    if (count <= 0) return 0;

    jfloat stack_floats[kStackCap * 3];
    std::vector<jfloat> heap_floats;
    jfloat* flat = stack_floats;
    if (count > kStackCap) {
        heap_floats.resize(static_cast<size_t>(count) * 3);
        flat = heap_floats.data();
    }

    for (int32_t i = 0; i < count; ++i) {
        flat[i * 3] = samples[i].rms_low;
        flat[i * 3 + 1] = samples[i].rms_mid;
        flat[i * 3 + 2] = samples[i].dt_sec;
    }

    env->SetFloatArrayRegion(outTriples, 0, count * 3, flat);
    if (env->ExceptionCheck()) {
        env->ExceptionClear();
        return 0;
    }
    return count;
}

JNIEXPORT void JNICALL
Java_com_yawave_audio_nativeengine_NativeAudioJni_nativeEnsureOutputStarted(
    JNIEnv* /*env*/,
    jobject /*thiz*/,
    jlong handle
) {
    auto* eng = from_handle(handle);
    if (!eng) return;
    eng->ensureStarted();
}

JNIEXPORT void JNICALL
Java_com_yawave_audio_nativeengine_NativeAudioJni_nativeAllowOutputIdleSleep(
    JNIEnv* /*env*/,
    jobject /*thiz*/,
    jlong handle
) {
    auto* eng = from_handle(handle);
    if (!eng) return;
    eng->allowIdleSleep();
}

JNIEXPORT jlong JNICALL
Java_com_yawave_audio_nativeengine_NativeAudioJni_nativeEstimatedOutputLatencyMs(
    JNIEnv* /*env*/,
    jobject /*thiz*/,
    jlong handle
) {
    auto* eng = from_handle(handle);
    if (!eng) return 0;
    return static_cast<jlong>(eng->estimatedLatencyMs());
}

JNIEXPORT jlong JNICALL
Java_com_yawave_audio_nativeengine_NativeAudioJni_nativeCreateCancelToken(
    JNIEnv* /*env*/,
    jclass /*clazz*/
) {
    return static_cast<jlong>(reinterpret_cast<intptr_t>(yw_cancel_token_create()));
}

JNIEXPORT void JNICALL
Java_com_yawave_audio_nativeengine_NativeAudioJni_nativeTriggerCancelToken(
    JNIEnv* /*env*/,
    jclass /*clazz*/,
    jlong token
) {
    if (token == 0) return;
    yw_cancel_token_cancel(reinterpret_cast<yw_cancel_token_t*>(static_cast<intptr_t>(token)));
}

JNIEXPORT void JNICALL
Java_com_yawave_audio_nativeengine_NativeAudioJni_nativeDestroyCancelToken(
    JNIEnv* /*env*/,
    jclass /*clazz*/,
    jlong token
) {
    if (token == 0) return;
    yw_cancel_token_destroy(reinterpret_cast<yw_cancel_token_t*>(static_cast<intptr_t>(token)));
}

JNIEXPORT jint JNICALL
Java_com_yawave_audio_nativeengine_NativeAudioJni_nativeAnalyzeAudioMonoS16le(
    JNIEnv* env,
    jclass /*clazz*/,
    jstring url,
    jstring userAgent,
    jint targetSampleRate,
    jobject callback,
    jlong cancelToken
) {
    if (env == nullptr || url == nullptr || callback == nullptr || targetSampleRate <= 0 ||
        g_pcm_on_chunk_mid == nullptr) {
        return -1;
    }

    const std::string url_str = jstring_to_utf8(env, url);
    if (url_str.empty()) {
        return -1;
    }
    const std::string ua_str = jstring_to_utf8(env, userAgent);

    yw_http_callbacks_t cb{};
    cb.user_data = nullptr;
    cb.read_range = jni_http_read_range;
    cb.cancel_request = jni_http_cancel_request;

    AnalyzePcmContext ctx{};
    ctx.env = env;
    ctx.callback = callback;
    ctx.on_pcm_mid = g_pcm_on_chunk_mid;

    auto* token_ptr = cancelToken != 0
        ? reinterpret_cast<yw_cancel_token_t*>(static_cast<intptr_t>(cancelToken))
        : nullptr;

    char err_buf[256] = {};
    const int32_t rc = yw_analyze_audio_mono_s16le(
        url_str.c_str(),
        ua_str.c_str(),
        static_cast<int32_t>(targetSampleRate),
        &cb,
        jni_analyze_pcm_callback,
        &ctx,
        token_ptr,
        err_buf,
        sizeof(err_buf)
    );

    if (ctx.reusable_buf != nullptr) {
        env->DeleteLocalRef(ctx.reusable_buf);
        ctx.reusable_buf = nullptr;
    }

    return static_cast<jint>(rc);
}

JNIEXPORT jint JNICALL
Java_com_yawave_audio_nativeengine_NativeAudioJni_nativeAnalyzeAudioStereoS16le(
    JNIEnv* env,
    jclass /*clazz*/,
    jstring url,
    jstring userAgent,
    jint targetSampleRate,
    jobject callback,
    jlong cancelToken
) {
    if (env == nullptr || url == nullptr || callback == nullptr || targetSampleRate <= 0 ||
        g_pcm_on_chunk_mid == nullptr) {
        return -1;
    }

    const std::string url_str = jstring_to_utf8(env, url);
    if (url_str.empty()) {
        return -1;
    }
    const std::string ua_str = jstring_to_utf8(env, userAgent);

    yw_http_callbacks_t cb{};
    cb.user_data = nullptr;
    cb.read_range = jni_http_read_range;
    cb.cancel_request = jni_http_cancel_request;

    AnalyzePcmContext ctx{};
    ctx.env = env;
    ctx.callback = callback;
    ctx.on_pcm_mid = g_pcm_on_chunk_mid;

    auto* token_ptr = cancelToken != 0
        ? reinterpret_cast<yw_cancel_token_t*>(static_cast<intptr_t>(cancelToken))
        : nullptr;

    char err_buf[256] = {};
    const int32_t rc = yw_analyze_audio_stereo_s16le(
        url_str.c_str(),
        ua_str.c_str(),
        static_cast<int32_t>(targetSampleRate),
        &cb,
        jni_analyze_pcm_callback,
        &ctx,
        token_ptr,
        err_buf,
        sizeof(err_buf)
    );

    if (ctx.reusable_buf != nullptr) {
        env->DeleteLocalRef(ctx.reusable_buf);
        ctx.reusable_buf = nullptr;
    }

    return static_cast<jint>(rc);
}

}  // extern "C"
