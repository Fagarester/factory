#include <jni.h>
#include "sndcompress.h"

/* com.factorynative.SoundCompressor.shrinkOgg(String src, String dst, boolean strong) */
JNIEXPORT jint JNICALL
Java_com_factorynative_SoundCompressor_shrinkOgg(JNIEnv *env, jclass clazz, jstring src, jstring dst, jboolean strong) {
    (void)clazz;
    const char *s = (*env)->GetStringUTFChars(env, src, NULL);
    const char *d = (*env)->GetStringUTFChars(env, dst, NULL);
    int rc = s && d ? snd_ogg_shrink(s, d, strong ? 1 : 0) : -1;
    if (s) (*env)->ReleaseStringUTFChars(env, src, s);
    if (d) (*env)->ReleaseStringUTFChars(env, dst, d);
    return rc;
}
