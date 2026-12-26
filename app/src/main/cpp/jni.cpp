#include <android/asset_manager_jni.h>
#include <jni.h>

#include <algorithm>
#include <cstring>
#include <exception>
#include <vector>

#include "mark.h"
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

// Lets the engine ask the finder for single filled-in frames. Both must outlive the engine.
NATIVE(void, setGuesser)(JNIEnv*, jobject, jlong handle, jlong finder, jlong net, jint workers, jint every) {
  auto* f = reinterpret_cast<mark::Finder*>(finder); auto* n = reinterpret_cast<mark::Net*>(net);
  reinterpret_cast<Engine*>(handle)->setGuesser([f, n](const uint8_t* yuv, uint8_t* out) { return f->guess(n, yuv, out); }, workers, every);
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

// Copies a rectangle out of a full I420 frame. Parts that lie outside repeat the frame's edge.
NATIVE(void, cropOut)(JNIEnv* env, jobject, jobject full, jint fw, jint fh, jobject part, jint x, jint y, jint w, jint h) {
  const uint8_t* f = ptr(env, full);
  uint8_t* p = ptr(env, part);
  auto plane = [](const uint8_t* s, int sw, int sh, uint8_t* d, int x0, int y0, int dw, int dh) {
    int a = std::clamp(-x0, 0, dw), b = std::clamp(sw - x0, a, dw);
    for (int r = 0; r < dh; r++) {
      const uint8_t* q = s + size_t(std::clamp(y0 + r, 0, sh - 1)) * sw; uint8_t* o = d + size_t(r) * dw;
      if (a) std::memset(o, q[0], size_t(a));
      if (b > a) std::memcpy(o + a, q + x0 + a, size_t(b - a));
      if (dw > b) std::memset(o + b, q[sw - 1], size_t(dw - b));
    }
  };
  plane(f, fw, fh, p, x, y, w, h);
  const uint8_t* fu = f + size_t(fw) * fh; uint8_t* pu = p + size_t(w) * h;
  for (int k = 0; k < 2; k++) {
    plane(fu, fw / 2, fh / 2, pu, x / 2, y / 2, w / 2, h / 2);
    fu += size_t(fw / 2) * (fh / 2); pu += size_t(w / 2) * (h / 2);
  }
}

// Writes back only the pixels that the mask marks as filled, and only those inside the frame.
NATIVE(void, pasteIn)(JNIEnv* env, jobject, jobject full, jint fw, jint fh, jobject part, jbyteArray mask, jint x, jint y, jint w, jint h) {
  uint8_t* f = ptr(env, full);
  const uint8_t* p = ptr(env, part);
  jbyte* raw = env->GetByteArrayElements(mask, nullptr);
  const uint8_t* m = reinterpret_cast<uint8_t*>(raw);
  for (int r = std::max(0, -y); r < std::min<int>(h, fh - y); r++) for (int c = std::max(0, -x); c < std::min<int>(w, fw - x); c++)
    if (m[size_t(r) * w + c] == regionfill::kFill) f[size_t(y + r) * fw + x + c] = p[size_t(r) * w + c];
  uint8_t* fu = f + size_t(fw) * fh;
  const uint8_t* pu = p + size_t(w) * h;
  int cx = x / 2, cy = y / 2, cw = fw / 2, ch = fh / 2;
  for (int k = 0; k < 2; k++) {
    for (int r = std::max(0, -cy); r < std::min(h / 2, ch - cy); r++) for (int c = std::max(0, -cx); c < std::min(w / 2, cw - cx); c++) {
      size_t i = size_t(2 * r) * w + size_t(2 * c);
      if (m[i] == regionfill::kFill || m[i + 1] == regionfill::kFill || m[i + w] == regionfill::kFill || m[i + w + 1] == regionfill::kFill)
        fu[size_t(cy + r) * cw + cx + c] = pu[size_t(r) * (w / 2) + c];
    }
    fu += size_t(cw) * ch;
    pu += size_t(w / 2) * (h / 2);
  }
  env->ReleaseByteArrayElements(mask, raw, JNI_ABORT);
}

// ---- The picture model, and finding the shape of a mark ---------------------------------------

NATIVE(jlong, netLoad)(JNIEnv* env, jobject, jobject assets, jint threads) {
  auto* n = new mark::Net();
  if (n->loadAssets(AAssetManager_fromJava(env, assets), "eraser", threads)) return reinterpret_cast<jlong>(n);
  delete n;
  return 0;
}
NATIVE(void, netThreads)(JNIEnv*, jobject, jlong net, jint threads) { if (net) reinterpret_cast<mark::Net*>(net)->setThreads(threads); }
NATIVE(void, netFree)(JNIEnv*, jobject, jlong net) { delete reinterpret_cast<mark::Net*>(net); }

NATIVE(jlong, finderCreate)(JNIEnv* env, jobject, jint w, jint h, jbyteArray mask, jfloat scale) {
  jbyte* m = env->GetByteArrayElements(mask, nullptr);
  auto* f = new mark::Finder(w, h, reinterpret_cast<uint8_t*>(m), scale);
  env->ReleaseByteArrayElements(mask, m, JNI_ABORT);
  return reinterpret_cast<jlong>(f);
}
NATIVE(void, finderFree)(JNIEnv*, jobject, jlong finder) { delete reinterpret_cast<mark::Finder*>(finder); }
NATIVE(void, finderSample)(JNIEnv* env, jobject, jlong finder, jobject i420, jint w, jint h) {
  try {
    std::vector<uint8_t> v(size_t(w) * h * 3);
    mark::toYuv444(ptr(env, i420), w, h, v.data());
    reinterpret_cast<mark::Finder*>(finder)->sample(v.data());
  } catch (const std::exception& e) { raise(env, e.what()); }
}
NATIVE(jboolean, finderAnalyse)(JNIEnv* env, jobject, jlong finder, jlong net) {
  try { return reinterpret_cast<mark::Finder*>(finder)->analyse(reinterpret_cast<mark::Net*>(net)); }
  catch (const std::exception& e) { raise(env, e.what()); return false; }
}
NATIVE(jfloat, finderOpacity)(JNIEnv*, jobject, jlong finder) { return reinterpret_cast<mark::Finder*>(finder)->opacity(); }
NATIVE(jbyteArray, finderShape)(JNIEnv* env, jobject, jlong finder) {
  const auto& s = reinterpret_cast<mark::Finder*>(finder)->shape();
  std::vector<jbyte> v(s.size());
  for (size_t i = 0; i < s.size(); i++) v[i] = s[i] ? jbyte(-1) : jbyte(0);
  jbyteArray a = env->NewByteArray(jsize(v.size()));
  env->SetByteArrayRegion(a, 0, jsize(v.size()), v.data());
  return a;
}
// The frame with the mark filled in on its own, as interleaved Y U V. `i420` gets it too when `back` is set.
NATIVE(jboolean, finderGuess)(JNIEnv* env, jobject, jlong finder, jlong net, jobject i420, jint w, jint h, jobject out, jboolean back) {
  try {
    std::vector<uint8_t> v(size_t(w) * h * 3);
    uint8_t* p = ptr(env, i420);
    mark::toYuv444(p, w, h, v.data());
    uint8_t* o = ptr(env, out);
    if (!reinterpret_cast<mark::Finder*>(finder)->guess(reinterpret_cast<mark::Net*>(net), v.data(), o)) return false;
    if (back) {
      uint8_t *U = p + size_t(w) * h, *V = U + size_t(w / 2) * (h / 2);
      for (size_t i = 0; i < size_t(w) * h; i++) p[i] = o[i * 3];
      for (int y = 0; y < h / 2; y++) for (int x = 0; x < w / 2; x++) {
        int su = 2, sv = 2;
        for (int j = 0; j < 2; j++) for (int k = 0; k < 2; k++) { const uint8_t* q = o + (size_t(2 * y + j) * w + 2 * x + k) * 3; su += q[1]; sv += q[2]; }
        U[size_t(y) * (w / 2) + x] = uint8_t(su / 4); V[size_t(y) * (w / 2) + x] = uint8_t(sv / 4);
      }
    }
    return true;
  } catch (const std::exception& e) { raise(env, e.what()); return false; }
}

NATIVE(void, toRgba)(JNIEnv* env, jobject, jobject i420, jint w, jint h, jobject rgba, jboolean hd) {
  const uint8_t *Y = ptr(env, i420), *U = Y + size_t(w) * h, *V = U + size_t(w / 2) * (h / 2);
  uint8_t* o = ptr(env, rgba);
  const float rv = hd ? 1.793f : 1.596f, gu = hd ? 0.213f : 0.392f, gv = hd ? 0.533f : 0.813f, bu = hd ? 2.112f : 2.017f;
  auto u8 = [](float v) { return uint8_t(v < 0 ? 0 : v > 255 ? 255 : v + 0.5f); };
  for (int y = 0; y < h; y++) for (int x = 0; x < w; x++, o += 4) {
    size_t c = size_t(y / 2) * (w / 2) + x / 2; float a = 1.164f * (float(Y[size_t(y) * w + x]) - 16), u = float(U[c]) - 128, v = float(V[c]) - 128;
    o[0] = u8(a + rv * v); o[1] = u8(a - gu * u - gv * v); o[2] = u8(a + bu * u); o[3] = 255;
  }
}

// Fills the marked pixels of one RGBA picture with the model.
NATIVE(jboolean, fillPicture)(JNIEnv* env, jobject, jlong net, jobject rgba, jint w, jint h, jbyteArray mask) {
  uint8_t* p = ptr(env, rgba);
  size_t n = size_t(w) * h;
  std::vector<uint8_t> hole(n), v(n * 3), o(n * 3);
  env->GetByteArrayRegion(mask, 0, jsize(n), reinterpret_cast<jbyte*>(hole.data()));
  auto u8 = [](float x) { return uint8_t(x < 0 ? 0 : x > 255 ? 255 : x + 0.5f); };
  for (size_t i = 0; i < n; i++) {
    float r = p[i * 4], g = p[i * 4 + 1], b = p[i * 4 + 2];
    v[i * 3] = u8(16 + 0.183f * r + 0.614f * g + 0.062f * b); v[i * 3 + 1] = u8(128 - 0.101f * r - 0.339f * g + 0.439f * b); v[i * 3 + 2] = u8(128 + 0.439f * r - 0.399f * g - 0.040f * b);
  }
  if (!reinterpret_cast<mark::Net*>(net)->fill(v.data(), w, h, hole.data(), o.data())) return false;
  for (size_t i = 0; i < n; i++) if (hole[i] == regionfill::kFill) {
    float y = 1.164f * (float(o[i * 3]) - 16), u = float(o[i * 3 + 1]) - 128, q = float(o[i * 3 + 2]) - 128;
    p[i * 4] = u8(y + 1.793f * q); p[i * 4 + 1] = u8(y - 0.213f * u - 0.533f * q); p[i * 4 + 2] = u8(y + 2.112f * u);
  }
  return true;
}

// Fills the marked pixels of one RGBA image.
NATIVE(void, fillImage)(JNIEnv* env, jobject, jobject rgba, jint w, jint h, jbyteArray mask) {
  jbyte* m = env->GetByteArrayElements(mask, nullptr);
  try { regionfill::fillImage(ptr(env, rgba), w, h, w * 4, reinterpret_cast<uint8_t*>(m)); }
  catch (const std::exception& e) { raise(env, e.what()); }
  env->ReleaseByteArrayElements(mask, m, JNI_ABORT);
}
