#include <jni.h>

#include "motion.h"

using namespace motion;

namespace {
uint8_t* ptr(JNIEnv* env, jobject b) { return static_cast<uint8_t*>(env->GetDirectBufferAddress(b)); }
}

#define NATIVE(ret, name) extern "C" JNIEXPORT ret JNICALL Java_com_androedit_media_NativeMotion_##name

NATIVE(jlong, steadyNew)(JNIEnv*, jobject, jint w, jint h) { return reinterpret_cast<jlong>(new Stabiliser(w, h)); }
NATIVE(void, steadyAdd)(JNIEnv* env, jobject, jlong s, jobject frame) { reinterpret_cast<Stabiliser*>(s)->add(ptr(env, frame)); }
NATIVE(jfloat, steadySolve)(JNIEnv*, jobject, jlong s, jfloat budget) { auto* k = reinterpret_cast<Stabiliser*>(s); k->solve(budget); return k->zoom(); }
NATIVE(void, steadyWarp)(JNIEnv* env, jobject, jlong s, jint i, jobject in, jobject out) { reinterpret_cast<Stabiliser*>(s)->warp(i, ptr(env, in), ptr(env, out)); }
NATIVE(void, steadyFree)(JNIEnv*, jobject, jlong s) { delete reinterpret_cast<Stabiliser*>(s); }

NATIVE(jlong, followNew)(JNIEnv* env, jobject, jobject frame, jint w, jint h, jfloat cx, jfloat cy, jfloat bw, jfloat bh) {
  return reinterpret_cast<jlong>(new Follower(ptr(env, frame), w, h, Box{cx, cy, bw, bh}));
}
NATIVE(jfloat, followNext)(JNIEnv* env, jobject, jlong f, jobject frame, jfloatArray box) {
  Box b;
  float sure = reinterpret_cast<Follower*>(f)->next(ptr(env, frame), b);
  jfloat v[4] = {b.cx, b.cy, b.w, b.h};
  env->SetFloatArrayRegion(box, 0, 4, v);
  return sure;
}
NATIVE(void, followFree)(JNIEnv*, jobject, jlong f) { delete reinterpret_cast<Follower*>(f); }

NATIVE(jlong, betweenNew)(JNIEnv*, jobject, jint w, jint h) { return reinterpret_cast<jlong>(new InBetween(w, h)); }
NATIVE(void, betweenPair)(JNIEnv* env, jobject, jlong b, jobject first, jobject second) { reinterpret_cast<InBetween*>(b)->pair(ptr(env, first), ptr(env, second)); }
NATIVE(void, betweenMake)(JNIEnv* env, jobject, jlong b, jfloat t, jobject out) { reinterpret_cast<InBetween*>(b)->make(t, ptr(env, out)); }
NATIVE(void, betweenFree)(JNIEnv*, jobject, jlong b) { delete reinterpret_cast<InBetween*>(b); }

// Shrinks the brightness plane, for keeping many frames in memory.
NATIVE(void, small)(JNIEnv* env, jobject, jobject frame, jint w, jint h, jobject out, jint ow, jint oh) {
  const uint8_t* s = ptr(env, frame);
  uint8_t* d = ptr(env, out);
  for (int y = 0; y < oh; y++) {
    int y0 = int(int64_t(y) * h / oh), y1 = y0 + 1 > int(int64_t(y + 1) * h / oh) ? y0 + 1 : int(int64_t(y + 1) * h / oh);
    for (int x = 0; x < ow; x++) {
      int x0 = int(int64_t(x) * w / ow), x1 = x0 + 1 > int(int64_t(x + 1) * w / ow) ? x0 + 1 : int(int64_t(x + 1) * w / ow);
      int sum = 0;
      for (int j = y0; j < y1; j++) for (int i = x0; i < x1; i++) sum += s[size_t(j) * w + i];
      d[size_t(y) * ow + x] = uint8_t(sum / ((y1 - y0) * (x1 - x0)));
    }
  }
}
