#include <jni.h>
#include <pthread.h>
#include "_cgo_export.h"

// Only a service holding the engine ownership lock can install a protector.
// A calling Go thread keeps its own local reference until protect returns.
static JavaVM *vm;
static pthread_mutex_t lock = PTHREAD_MUTEX_INITIALIZER;
static jobject protector;
static jmethodID protect_method;

static void clear_protector(JNIEnv *env) {
    pthread_mutex_lock(&lock);
    if (protector) (*env)->DeleteGlobalRef(env, protector);
    protector = NULL;
    pthread_mutex_unlock(&lock);
}

int protect_socket(int fd) {
    JNIEnv *env = NULL;
    int attach = (*vm)->GetEnv(vm, (void **)&env, JNI_VERSION_1_6) == JNI_EDETACHED;
    if (attach && (*vm)->AttachCurrentThread(vm, &env, NULL) != JNI_OK) return 0;
    if (!env) return 0;
    pthread_mutex_lock(&lock);
    jobject service = protector ? (*env)->NewLocalRef(env, protector) : NULL;
    jmethodID method = protect_method;
    pthread_mutex_unlock(&lock);
    int ok = service && (*env)->CallBooleanMethod(env, service, method, fd);
    if ((*env)->ExceptionCheck(env)) {
        (*env)->ExceptionClear(env);
        ok = 0;
    }
    if (service) (*env)->DeleteLocalRef(env, service);
    if (attach) (*vm)->DetachCurrentThread(vm);
    return ok;
}

JNIEXPORT jint JNICALL Java_io_awgroute_NativeBox_validate(JNIEnv *env, jobject self, jbyteArray config) {
    jbyte *data = (*env)->GetByteArrayElements(env, config, NULL);
    if (!data) return -1;
    int result = validateBox(data, (*env)->GetArrayLength(env, config));
    (*env)->ReleaseByteArrayElements(env, config, data, JNI_ABORT);
    return result;
}

JNIEXPORT jint JNICALL Java_io_awgroute_NativeBox_start(
        JNIEnv *env, jobject self, jobject service, jint fd, jbyteArray config) {
    if (!vm && (*env)->GetJavaVM(env, &vm) != JNI_OK) return -1;
    jclass cls = (*env)->GetObjectClass(env, service);
    jmethodID method = (*env)->GetMethodID(env, cls, "protect", "(I)Z");
    if (!method) return -1;
    jsize size = (*env)->GetArrayLength(env, config);
    jbyte *data = (*env)->GetByteArrayElements(env, config, NULL);
    if (!data) return -1;
    pthread_mutex_lock(&lock);
    if (protector) {
        pthread_mutex_unlock(&lock);
        (*env)->ReleaseByteArrayElements(env, config, data, JNI_ABORT);
        return 1;
    }
    protector = (*env)->NewGlobalRef(env, service);
    protect_method = method;
    int installed = protector != NULL;
    pthread_mutex_unlock(&lock);
    int result = installed ? startBox(fd, data, size) : -1;
    (*env)->ReleaseByteArrayElements(env, config, data, JNI_ABORT);
    if (result != 0) clear_protector(env);
    return result;
}

JNIEXPORT jint JNICALL Java_io_awgroute_NativeBox_stop(JNIEnv *env, jobject self) {
    int result = stopBox();
    clear_protector(env);
    return result;
}

JNIEXPORT void JNICALL Java_io_awgroute_NativeBox_cancelStart(JNIEnv *env, jobject self) {
    cancelStart();
}

JNIEXPORT jlongArray JNICALL Java_io_awgroute_NativeBox_peerStats(JNIEnv *env, jobject self) {
    jlong values[64 * 3];
    int count = peerStats((long long *)values, 64 * 3);
    jlongArray result = (*env)->NewLongArray(env, count);
    if (result && count) (*env)->SetLongArrayRegion(env, result, 0, count, values);
    return result;
}

JNIEXPORT jboolean JNICALL Java_io_awgroute_NativeBox_updateInterface(
        JNIEnv *env, jobject self, jstring name, jint index, jint mtu, jboolean notify) {
    const char *chars = (*env)->GetStringUTFChars(env, name, NULL);
    if (!chars) return JNI_FALSE;
    int changed = updateInterface((char *)chars, index, mtu, notify);
    (*env)->ReleaseStringUTFChars(env, name, chars);
    return changed != 0;
}

JNIEXPORT jboolean JNICALL Java_io_awgroute_NativeBox_refresh(
        JNIEnv *env, jobject self, jint rebind, jlong mask) {
    return refreshTransport(rebind, (unsigned long long)mask) != 0;
}
