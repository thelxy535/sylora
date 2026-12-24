#include <jni.h>

// Keep a matching native library in 32-bit APKs so the remote app remains installable.
extern "C" JNIEXPORT jlong JNICALL
Java_com_companion_cc_data_local_inference_NativeLlama_create(JNIEnv *env, jobject) {
    jclass cls = env->FindClass("java/lang/IllegalStateException");
    if (cls) env->ThrowNew(cls, "本地模型需要 64 位 Android 系统，请在此设备上使用在线模式。");
    return 0;
}
