#include <jni.h>
#include <lc3.h>
#include <stdint.h>

#define API(method) Java_net_jeonghyeon_g2_AudioLc3_##method
enum { DT = 10000, RATE = 16000, FRAMES = 5, BYTES = 40, SAMPLES = 160 };

JNIEXPORT jint JNICALL API(stateSize)(JNIEnv *env, jclass cls) {
    return (jint)lc3_decoder_size(DT, RATE);
}

// The decoder's internal pointers must remain valid across notifications.
// Java owns this direct buffer; no raw address or manual free crosses JNI.
static void *state(JNIEnv *env, jobject mem) {
    if (!mem || (*env)->GetDirectBufferCapacity(env, mem) != lc3_decoder_size(DT, RATE))
        return NULL;
    void *ptr = (*env)->GetDirectBufferAddress(env, mem);
    return (uintptr_t)ptr % sizeof(void *) == 0 ? ptr : NULL;
}

JNIEXPORT jboolean JNICALL API(init)(JNIEnv *env, jclass cls, jobject mem) {
    void *ptr = state(env, mem);
    return ptr && lc3_setup_decoder(DT, RATE, 0, ptr) == ptr;
}

JNIEXPORT jint JNICALL API(decodePacket)(JNIEnv *env, jclass cls, jobject mem,
                                        jbyteArray packet, jshortArray out) {
    lc3_decoder_t decoder = state(env, mem);
    if (!decoder || !out || (*env)->GetArrayLength(env, out) != FRAMES * SAMPLES)
        return -1;
    jbyte bytes[FRAMES * BYTES];
    if (packet) {
        if ((*env)->GetArrayLength(env, packet) < sizeof bytes) return -1;
        (*env)->GetByteArrayRegion(env, packet, 0, sizeof bytes, bytes);
        if ((*env)->ExceptionCheck(env)) return -1;
    }
    jshort samples[FRAMES * SAMPLES];
    int valid = 0;
    for (int i = 0; i < FRAMES; ++i) {
        int rc = lc3_decode(decoder, packet ? bytes + i * BYTES : NULL, BYTES,
                            LC3_PCM_FORMAT_S16, samples + i * SAMPLES, 1);
        if (rc < 0) return -1;
        valid += rc == 0;
    }
    (*env)->SetShortArrayRegion(env, out, 0, FRAMES * SAMPLES, samples);
    return valid;
}
