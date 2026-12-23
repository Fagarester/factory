/* FNative: the .xz decoder of the game archive for Java (com.factorynative.NativeXz), on liblzma (0BSD).
 *
 * Written for FNative from liblzma's API (lzma/base.h, lzma/container.h) and its example doc/examples/02_decompress.c.
 *
 * A decoder is a handle (0: none). One call of step() runs liblzma once over a piece of compressed input and a piece
 * of output space, both Java byte arrays; it reports how much input it took and how much output it made. The caller
 * gives the rest of the input again and drains the output. The decoder takes concatenated .xz streams (one after
 * another in a file) and decodes with several threads when the file has several blocks. */
#include <jni.h>
#include <lzma.h>
#include <stdint.h>
#include <stdlib.h>

#define FN(name) Java_com_factorynative_NativeXz_##name

/* step(): what came of the call (else a negative lzma_ret: the error) */
#define GOING_ON 0
#define AT_END 1

typedef struct {
    lzma_stream strm;
} Decoder;

/* A new decoder: threads (1: one), memlimit (bytes the threads may use together; one thread is always allowed). */
JNIEXPORT jlong JNICALL FN(nOpen)(JNIEnv *env, jclass cls, jint threads, jlong memlimit) {
    (void)env;
    (void)cls;
    Decoder *d = calloc(1, sizeof *d);
    if (!d) return 0;
    lzma_stream fresh = LZMA_STREAM_INIT;
    d->strm = fresh;
    lzma_ret r = LZMA_OPTIONS_ERROR;
    if (threads > 1) {
        lzma_mt mt = {0};
        mt.flags = LZMA_CONCATENATED;
        mt.threads = (uint32_t)threads;
        mt.timeout = 300;  /* ms: a call returns now and then, so a closing reader is not kept waiting */
        mt.memlimit_threading = memlimit > 0 ? (uint64_t)memlimit : UINT64_MAX;
        mt.memlimit_stop = UINT64_MAX;
        r = lzma_stream_decoder_mt(&d->strm, &mt);
    }
    if (r != LZMA_OK) {  /* one thread (asked so, or the threaded decoder is not there) */
        lzma_end(&d->strm);
        d->strm = fresh;
        r = lzma_stream_decoder(&d->strm, UINT64_MAX, LZMA_CONCATENATED);
    }
    if (r != LZMA_OK) {
        lzma_end(&d->strm);
        free(d);
        return 0;
    }
    return (jlong)(intptr_t)d;
}

/* Runs the decoder once: input in[inOff .. inOff + inLen) (last: no input comes after it), output into
 * out[outOff .. outOff + outLen). counts[0] = input bytes taken, counts[1] = output bytes made.
 * Returns GOING_ON, AT_END (all streams decoded) or -lzma_ret (an error). */
JNIEXPORT jint JNICALL FN(nStep)(JNIEnv *env, jclass cls, jlong handle, jbyteArray in, jint inOff, jint inLen, jboolean last,
                                 jbyteArray out, jint outOff, jint outLen, jintArray counts) {
    (void)cls;
    Decoder *d = (Decoder *)(intptr_t)handle;
    if (!d) return -(jint)LZMA_PROG_ERROR;
    /* critical regions: no JNI call and no waiting on Java inside them; lzma_code() is plain C */
    jbyte *src = inLen > 0 ? (*env)->GetPrimitiveArrayCritical(env, in, NULL) : NULL;
    if (inLen > 0 && !src) return -(jint)LZMA_MEM_ERROR;
    jbyte *dst = (*env)->GetPrimitiveArrayCritical(env, out, NULL);
    if (!dst) {
        if (src) (*env)->ReleasePrimitiveArrayCritical(env, in, src, JNI_ABORT);
        return -(jint)LZMA_MEM_ERROR;
    }
    d->strm.next_in = src ? (const uint8_t *)src + inOff : NULL;
    d->strm.avail_in = (size_t)inLen;
    d->strm.next_out = (uint8_t *)dst + outOff;
    d->strm.avail_out = (size_t)outLen;
    lzma_ret r = lzma_code(&d->strm, last ? LZMA_FINISH : LZMA_RUN);
    jint took = inLen - (jint)d->strm.avail_in, made = outLen - (jint)d->strm.avail_out;
    /* the arrays are given back: the stream must keep no pointer into them */
    d->strm.next_in = NULL;
    d->strm.avail_in = 0;
    d->strm.next_out = NULL;
    d->strm.avail_out = 0;
    (*env)->ReleasePrimitiveArrayCritical(env, out, dst, 0);
    if (src) (*env)->ReleasePrimitiveArrayCritical(env, in, src, JNI_ABORT);
    jint result[2] = {took, made};
    (*env)->SetIntArrayRegion(env, counts, 0, 2, result);
    if (r == LZMA_OK) return GOING_ON;
    if (r == LZMA_STREAM_END) return AT_END;
    return -(jint)r;
}

/* Frees the decoder (its threads end with it). */
JNIEXPORT void JNICALL FN(nClose)(JNIEnv *env, jclass cls, jlong handle) {
    (void)env;
    (void)cls;
    Decoder *d = (Decoder *)(intptr_t)handle;
    if (!d) return;
    lzma_end(&d->strm);
    free(d);
}

/* One raw LZMA stream (a piece of a Steam download: com.factorynative.SteamPieces) in one call: in[inOff .. inOff + inLen)
 * into the first `size` bytes of out. props: the properties byte (lc, lp, pb). Returns 0 or -lzma_ret. */
JNIEXPORT jint JNICALL FN(nLzma)(JNIEnv *env, jclass cls, jbyteArray in, jint inOff, jint inLen, jint props, jint window,
                                 jbyteArray out, jint size) {
    (void)cls;
    lzma_options_lzma o = {0};
    if (props < 0 || props >= 9 * 5 * 5) return -(jint)LZMA_OPTIONS_ERROR;
    o.lc = (uint32_t)props % 9;
    o.lp = (uint32_t)props / 9 % 5;
    o.pb = (uint32_t)props / 45;
    o.dict_size = (uint32_t)window;
    o.ext_flags = LZMA_LZMA1EXT_ALLOW_EOPM;
    lzma_set_ext_size(o, (uint64_t)size);
    lzma_filter filters[2] = {{LZMA_FILTER_LZMA1EXT, &o}, {LZMA_VLI_UNKNOWN, NULL}};
    /* not critical regions: this takes tens of milliseconds on several threads, the collector would wait. Arrays this
     * big are not moved by Android, so nothing is copied */
    jbyte *src = (*env)->GetByteArrayElements(env, in, NULL);
    if (!src) return -(jint)LZMA_MEM_ERROR;
    jbyte *dst = (*env)->GetByteArrayElements(env, out, NULL);
    if (!dst) {
        (*env)->ReleaseByteArrayElements(env, in, src, JNI_ABORT);
        return -(jint)LZMA_MEM_ERROR;
    }
    size_t took = 0, made = 0;
    lzma_ret r = lzma_raw_buffer_decode(filters, NULL, (const uint8_t *)src + inOff, &took, (size_t)inLen, (uint8_t *)dst, &made, (size_t)size);
    (*env)->ReleaseByteArrayElements(env, out, dst, 0);
    (*env)->ReleaseByteArrayElements(env, in, src, JNI_ABORT);
    return r == LZMA_OK && made == (size_t)size ? 0 : -(jint)(r == LZMA_OK ? LZMA_DATA_ERROR : r);
}
