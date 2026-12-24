#include <jni.h>

extern "C" {
#include "rnnoise.h"
}

#define NATIVE(ret, name) extern "C" JNIEXPORT ret JNICALL Java_com_androedit_media_NativeDenoise_##name

NATIVE(jlong, create)(JNIEnv*, jobject) { return reinterpret_cast<jlong>(rnnoise_create()); }
NATIVE(void, destroy)(JNIEnv*, jobject, jlong handle) { rnnoise_destroy(reinterpret_cast<DenoiseState*>(handle)); }

// Cleans 480 samples at 48 kHz in place. The result lags the input by one frame.
NATIVE(void, frame)(JNIEnv* env, jobject, jlong handle, jfloatArray samples) {
  float x[480];
  env->GetFloatArrayRegion(samples, 0, 480, x);
  rnnoise_process_frame(reinterpret_cast<DenoiseState*>(handle), x, x);
  env->SetFloatArrayRegion(samples, 0, 480, x);
}
