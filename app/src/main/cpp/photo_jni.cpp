#include <android/bitmap.h>
#include <jni.h>

#include <algorithm>
#include <vector>

#include "photo.h"

#define NATIVE(ret, name) extern "C" JNIEXPORT ret JNICALL Java_com_androedit_media_NativePhoto_##name

namespace {
// Gives access to a bitmap's own memory for as long as this lives.
struct Locked {
  JNIEnv* env; jobject bitmap; photo::Picture p{nullptr, 0, 0, 0};
  Locked(JNIEnv* e, jobject b) : env(e), bitmap(b) {
    AndroidBitmapInfo i; void* px = nullptr;
    if (AndroidBitmap_getInfo(env, b, &i) == 0 && i.format == ANDROID_BITMAP_FORMAT_RGBA_8888 && AndroidBitmap_lockPixels(env, b, &px) == 0) p = {static_cast<uint8_t*>(px), int(i.width), int(i.height), int(i.stride)};
    else env->ThrowNew(env->FindClass("java/lang/IllegalStateException"), "This picture can't be edited in place");
  }
  ~Locked() { if (p.px) AndroidBitmap_unlockPixels(env, bitmap); }
  explicit operator bool() const { return p.px != nullptr; }
};
struct Bytes {
  JNIEnv* env; jbyteArray a; jbyte* v; int mode;
  Bytes(JNIEnv* e, jbyteArray x, int m) : env(e), a(x), v(e->GetByteArrayElements(x, nullptr)), mode(m) {}
  ~Bytes() { env->ReleaseByteArrayElements(a, v, mode); }
  uint8_t* get() const { return reinterpret_cast<uint8_t*>(v); }
};
struct Floats {
  JNIEnv* env; jfloatArray a; jfloat* v;
  Floats(JNIEnv* e, jfloatArray x) : env(e), a(x), v(e->GetFloatArrayElements(x, nullptr)) {}
  ~Floats() { env->ReleaseFloatArrayElements(a, v, JNI_ABORT); }
};
bool fits(JNIEnv* env, jbyteArray m, const photo::Picture& p) {
  if (env->GetArrayLength(m) >= p.w * p.h) return true;
  env->ThrowNew(env->FindClass("java/lang/IllegalArgumentException"), "The mask is too small");
  return false;
}
}  // namespace

NATIVE(void, colours)(JNIEnv* env, jobject, jobject b, jfloatArray table, jint n, jfloat sharpen, jfloat vignette) { Locked l(env, b); if (!l) return; Floats t(env, table); photo::colours(l.p, t.v, n, sharpen, vignette); }
NATIVE(void, detail)(JNIEnv* env, jobject, jobject b, jfloat clarity, jfloat texture, jfloat dehaze, jfloat hdr, jfloat smooth) {
  Locked l(env, b); if (!l) return;
  photo::Detail d; d.clarity = clarity; d.texture = texture; d.dehaze = dehaze; d.hdr = hdr; d.smooth = smooth;
  photo::detail(l.p, d);
}
NATIVE(void, finish)(JNIEnv* env, jobject, jobject b, jfloat glow, jfloat halation, jfloat grain, jfloat size) { Locked l(env, b); if (l) photo::finish(l.p, glow, halation, grain, size); }
NATIVE(void, lens)(JNIEnv* env, jobject, jobject b, jbyteArray keep, jfloat radius, jfloat lights) { Locked l(env, b); if (!l || !fits(env, keep, l.p)) return; Bytes m(env, keep, JNI_ABORT); photo::lens(l.p, m.get(), radius, lights); }
NATIVE(void, skin)(JNIEnv* env, jobject, jobject b, jbyteArray where, jfloat amount, jfloat face) { Locked l(env, b); if (!l || !fits(env, where, l.p)) return; Bytes m(env, where, JNI_ABORT); photo::skin(l.p, m.get(), amount, face); }
NATIVE(void, mix)(JNIEnv* env, jobject, jobject onto, jobject from, jbyteArray mask, jfloat amount) {
  Locked o(env, onto), f(env, from); if (!o || !f || !fits(env, mask, o.p) || o.p.w != f.p.w || o.p.h != f.p.h) return;
  Bytes m(env, mask, JNI_ABORT); photo::mix(o.p, f.p, m.get(), amount);
}
NATIVE(void, follow)(JNIEnv* env, jobject, jobject b, jbyteArray mask, jfloat radius) { Locked l(env, b); if (!l || !fits(env, mask, l.p)) return; Bytes m(env, mask, 0); photo::follow(l.p, m.get(), radius); }
NATIVE(void, feather)(JNIEnv* env, jobject, jbyteArray mask, jint w, jint h, jfloat radius) { if (env->GetArrayLength(mask) < w * h) return; Bytes m(env, mask, 0); photo::feather(m.get(), w, h, radius); }
NATIVE(void, warp)(JNIEnv* env, jobject, jobject out, jobject in, jfloatArray grid, jint gw, jint gh) {
  Locked o(env, out), i(env, in); if (!o || !i || o.p.w != i.p.w || o.p.h != i.p.h || env->GetArrayLength(grid) < gw * gh * 2) return;
  Floats g(env, grid); photo::warp(o.p, i.p, g.v, gw, gh);
}

// Averages a handful of samples for each small pixel, which looks as good as averaging all of them and touches far less memory.
NATIVE(void, small)(JNIEnv* env, jobject, jobject yb, jint yRow, jint yStep, jobject ub, jobject vb, jint uvRow, jint uvStep, jint left, jint top, jint w, jint h, jobject b, jboolean hd, jboolean full) {
  Locked l(env, b); if (!l || w < 2 || h < 2) return;
  const auto* Y = static_cast<const uint8_t*>(env->GetDirectBufferAddress(yb));
  const auto* U = static_cast<const uint8_t*>(env->GetDirectBufferAddress(ub));
  const auto* V = static_cast<const uint8_t*>(env->GetDirectBufferAddress(vb));
  if (!Y || !U || !V) return;
  const jlong yMax = env->GetDirectBufferCapacity(yb), uMax = env->GetDirectBufferCapacity(ub), vMax = env->GetDirectBufferCapacity(vb);
  // Nothing outside the buffers is read, whatever sizes the decoder claims.
  if (jlong(top + h - 1) * yRow + jlong(left + w - 1) * yStep >= yMax) return;
  const int cw = (left + w - 1) / 2, ch = (top + h - 1) / 2;
  const float kr = hd ? 1.5748f : 1.402f, kb = hd ? 1.8556f : 1.772f, kgu = hd ? 0.1873f : 0.3441f, kgv = hd ? 0.4681f : 0.7141f;
  const float ys = full ? 1.f : 255.f / 219.f, cs = full ? 1.f : 255.f / 224.f, y0 = full ? 0.f : 16.f;
  auto put = [](float v) { return uint8_t(v <= 0 ? 0 : v >= 255 ? 255 : v + 0.5f); };
  for (int oy = 0; oy < l.p.h; oy++) {
    uint8_t* o = l.p.px + size_t(oy) * l.p.stride;
    for (int ox = 0; ox < l.p.w; ox++, o += 4) {
      int sum = 0;
      for (int j = 0; j < 4; j++) for (int i = 0; i < 4; i++) {
        const int sx = left + int((ox * 4 + i + 0.5f) * w / (l.p.w * 4)), sy = top + int((oy * 4 + j + 0.5f) * h / (l.p.h * 4));
        sum += Y[size_t(sy) * yRow + size_t(sx) * yStep];
      }
      int su = 0, sv = 0;
      for (int j = 0; j < 2; j++) for (int i = 0; i < 2; i++) {
        const int sx = std::min(cw, (left + int((ox * 2 + i + 0.5f) * w / (l.p.w * 2))) / 2), sy = std::min(ch, (top + int((oy * 2 + j + 0.5f) * h / (l.p.h * 2))) / 2);
        const jlong at = jlong(sy) * uvRow + jlong(sx) * uvStep;
        su += at < uMax ? U[at] : 128; sv += at < vMax ? V[at] : 128;
      }
      const float y = (sum / 16.f - y0) * ys, u = (su / 4.f - 128) * cs, v = (sv / 4.f - 128) * cs;
      o[0] = put(y + kr * v); o[1] = put(y - kgu * u - kgv * v); o[2] = put(y + kb * u); o[3] = 255;
    }
  }
}
