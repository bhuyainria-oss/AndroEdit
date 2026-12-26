#include <android/bitmap.h>
#include <jni.h>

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
