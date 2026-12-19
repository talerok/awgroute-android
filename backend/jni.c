#include <jni.h>
#include "_cgo_export.h"

JNIEXPORT jint JNICALL Java_io_awgroute_NativeBox_start(
        JNIEnv *env, jobject self, jint fd, jbyteArray config) {
    jsize size = (*env)->GetArrayLength(env, config);
    jbyte *data = (*env)->GetByteArrayElements(env, config, NULL);
    if (!data) return -1;
    int result = startBox(fd, data, size);
    (*env)->ReleaseByteArrayElements(env, config, data, JNI_ABORT);
    return result;
}

JNIEXPORT void JNICALL Java_io_awgroute_NativeBox_stop(JNIEnv *env, jobject self) {
    stopBox();
}

JNIEXPORT void JNICALL Java_io_awgroute_NativeBox_cancelStart(JNIEnv *env, jobject self) {
    cancelStart();
}

JNIEXPORT jlong JNICALL Java_io_awgroute_NativeBox_lastHandshake(JNIEnv *env, jobject self) {
    return lastHandshake();
}
