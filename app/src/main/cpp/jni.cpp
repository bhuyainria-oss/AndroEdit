#include <jni.h>

#include <algorithm>
#include <cstring>
#include <exception>

#include "region_fill.h"

using regionfill::Engine;

namespace {
uint8_t* ptr(JNIEnv* env, jobject buffer) { return static_cast<uint8_t*>(env->GetDirectBufferAddress(buffer)); }
void raise(JNIEnv* env, const char* message) {
  env->ThrowNew(env->FindClass("java/lang/IllegalStateException"), message);
}
}  // namespace

#define NATIVE(ret, name) extern "C" JNIEXPORT ret JNICALL Java_com_androedit_media_NativeFill_##name

NATIVE(jlong, create)(JNIEnv* env, jobject, jint w, jint h, jbyteArray mask, jint window) {
  if (w <= 0 || h <= 0 || (w & 1) || (h & 1) || env->GetArrayLength(mask) < w * h) {
    raise(env, "Bad region size");
    return 0;
  }
  jbyte* m = env->GetByteArrayElements(mask, nullptr);
  jlong handle = 0;
  try {
    handle = reinterpret_cast<jlong>(new Engine(w, h, reinterpret_cast<uint8_t*>(m), window));
  } catch (const std::exception& e) { raise(env, e.what()); }
  env->ReleaseByteArrayElements(mask, m, JNI_ABORT);
  return handle;
}

NATIVE(void, destroy)(JNIEnv*, jobject, jlong handle) { delete reinterpret_cast<Engine*>(handle); }

NATIVE(void, push)(JNIEnv* env, jobject, jlong handle, jobject i420, jboolean active) {
  try { reinterpret_cast<Engine*>(handle)->push(ptr(env, i420), active); }
  catch (const std::exception& e) { raise(env, e.what()); }
}

NATIVE(void, finish)(JNIEnv*, jobject, jlong handle) { reinterpret_cast<Engine*>(handle)->finish(); }

NATIVE(jboolean, pop)(JNIEnv* env, jobject, jlong handle, jobject i420) {
  try { return reinterpret_cast<Engine*>(handle)->pop(ptr(env, i420)); }
  catch (const std::exception& e) { raise(env, e.what()); return false; }
}

// Copies between a tightly packed I420 frame and strided planes (either direction).
NATIVE(void, copyPlanes)(JNIEnv* env, jobject, jobject packed, jint w, jint h, jobject yb, jint ys, jobject ub, jobject vb,
                         jint uvStride, jint uvPixel, jint cropX, jint cropY, jboolean toPacked) {
  uint8_t *p = ptr(env, packed), *y = ptr(env, yb), *u = ptr(env, ub), *v = ptr(env, vb);
  if (!p || !y || !u || !v) { raise(env, "Buffers must be direct"); return; }
  for (int r = 0; r < h; r++) {
    uint8_t *a = p + size_t(r) * w, *b = y + size_t(r + cropY) * ys + cropX;
    if (toPacked) std::memcpy(a, b, size_t(w)); else std::memcpy(b, a, size_t(w));
  }
  int cw = w / 2, ch = h / 2;
  uint8_t *pu = p + size_t(w) * h, *pv = pu + size_t(cw) * ch;
  for (int r = 0; r < ch; r++) {
    size_t o = size_t(r + cropY / 2) * uvStride + size_t(cropX / 2) * uvPixel;
    uint8_t *su = u + o, *sv = v + o, *du = pu + size_t(r) * cw, *dv = pv + size_t(r) * cw;
    if (toPacked) for (int c = 0; c < cw; c++) { du[c] = su[size_t(c) * uvPixel]; dv[c] = sv[size_t(c) * uvPixel]; }
    else for (int c = 0; c < cw; c++) { su[size_t(c) * uvPixel] = du[c]; sv[size_t(c) * uvPixel] = dv[c]; }
  }
}

// Copies a rectangle out of a full I420 frame.
NATIVE(void, cropOut)(JNIEnv* env, jobject, jobject full, jint fw, jint fh, jobject part, jint x, jint y, jint w, jint h) {
  const uint8_t* f = ptr(env, full);
  uint8_t* p = ptr(env, part);
  for (int r = 0; r < h; r++) std::memcpy(p + size_t(r) * w, f + size_t(y + r) * fw + x, size_t(w));
  const uint8_t* fu = f + size_t(fw) * fh;
  uint8_t* pu = p + size_t(w) * h;
  for (int k = 0; k < 2; k++) {
    for (int r = 0; r < h / 2; r++) std::memcpy(pu + size_t(r) * (w / 2), fu + size_t(y / 2 + r) * (fw / 2) + x / 2, size_t(w / 2));
    fu += size_t(fw / 2) * (fh / 2);
    pu += size_t(w / 2) * (h / 2);
  }
}

// Writes back only the pixels that the mask marks as filled.
NATIVE(void, pasteIn)(JNIEnv* env, jobject, jobject full, jint fw, jint fh, jobject part, jbyteArray mask, jint x, jint y, jint w, jint h) {
  uint8_t* f = ptr(env, full);
  const uint8_t* p = ptr(env, part);
  jbyte* raw = env->GetByteArrayElements(mask, nullptr);
  const uint8_t* m = reinterpret_cast<uint8_t*>(raw);
  for (int r = 0; r < h; r++) for (int c = 0; c < w; c++)
    if (m[size_t(r) * w + c] == regionfill::kFill) f[size_t(y + r) * fw + x + c] = p[size_t(r) * w + c];
  uint8_t* fu = f + size_t(fw) * fh;
  const uint8_t* pu = p + size_t(w) * h;
  for (int k = 0; k < 2; k++) {
    for (int r = 0; r < h / 2; r++) for (int c = 0; c < w / 2; c++) {
      size_t i = size_t(2 * r) * w + size_t(2 * c);
      if (m[i] == regionfill::kFill || m[i + 1] == regionfill::kFill || m[i + w] == regionfill::kFill || m[i + w + 1] == regionfill::kFill)
        fu[size_t(y / 2 + r) * (fw / 2) + x / 2 + c] = pu[size_t(r) * (w / 2) + c];
    }
    fu += size_t(fw / 2) * (fh / 2);
    pu += size_t(w / 2) * (h / 2);
  }
  env->ReleaseByteArrayElements(mask, raw, JNI_ABORT);
}

// Fills the marked pixels of one RGBA image.
NATIVE(void, fillImage)(JNIEnv* env, jobject, jobject rgba, jint w, jint h, jbyteArray mask) {
  jbyte* m = env->GetByteArrayElements(mask, nullptr);
  try { regionfill::fillImage(ptr(env, rgba), w, h, w * 4, reinterpret_cast<uint8_t*>(m)); }
  catch (const std::exception& e) { raise(env, e.what()); }
  env->ReleaseByteArrayElements(mask, m, JNI_ABORT);
}
