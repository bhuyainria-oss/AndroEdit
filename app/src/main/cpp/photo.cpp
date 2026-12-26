#include "photo.h"

#include <algorithm>
#include <cmath>
#include <cstring>
#include <vector>

#include "pool.h"

namespace photo {
namespace {

using pool::spread;
typedef float F4 __attribute__((vector_size(16)));
inline float cl(float v, float lo, float hi) { return v < lo ? lo : v > hi ? hi : v; }
inline uint8_t u8(float v) { return uint8_t(cl(v + 0.5f, 0, 255)); }
inline float smooth01(float a, float b, float v) { float t = cl((v - a) / (b - a), 0, 1); return t * t * (3 - 2 * t); }
inline float lumaOf(const uint8_t* p) { return 0.2126f * p[0] + 0.7152f * p[1] + 0.0722f * p[2]; }

struct Plane {
  int w = 0, h = 0; std::vector<float> v;
  Plane() = default;
  Plane(int w_, int h_) : w(w_), h(h_), v(size_t(w_) * h_) {}
  float* row(int y) { return &v[size_t(y) * w]; }
  const float* row(int y) const { return &v[size_t(y) * w]; }
};

// Mean over a square, whatever its size, in one pass each way.
void boxBlur(Plane& p, int r) {
  if (r < 1) return;
  int w = p.w, h = p.h; r = std::min(r, std::max(1, std::min(w, h) / 2 - 1));
  Plane t(w, h); float k = 1.f / float(2 * r + 1);
  spread(0, h, [&](int a, int b) {
    for (int y = a; y < b; y++) {
      const float* s = p.row(y); float* o = t.row(y); float sum = s[0] * float(r + 1);
      for (int i = 1; i <= r; i++) sum += s[std::min(i, w - 1)];
      for (int x = 0; x < w; x++) { o[x] = sum * k; sum += s[std::min(x + r + 1, w - 1)] - s[std::max(x - r, 0)]; }
    }
  });
  spread(0, (w + 63) / 64, [&](int a, int b) {
    for (int c = a; c < b; c++) {
      int x0 = c * 64, n = std::min(64, w - x0); float sum[64];
      const float* s0 = t.row(0) + x0;
      for (int x = 0; x < n; x++) sum[x] = s0[x] * float(r + 1);
      for (int i = 1; i <= r; i++) { const float* s = t.row(std::min(i, h - 1)) + x0; for (int x = 0; x < n; x++) sum[x] += s[x]; }
      for (int y = 0; y < h; y++) {
        float* o = p.row(y) + x0; const float *in = t.row(std::min(y + r + 1, h - 1)) + x0, *out = t.row(std::max(y - r, 0)) + x0;
        for (int x = 0; x < n; x++) { o[x] = sum[x] * k; sum[x] += in[x] - out[x]; }
      }
    }
  });
}
void softBlur(Plane& p, float sigma) {  // three squares are close to a bell curve
  int r = std::max(1, int(sigma * 0.98f + 0.5f)); for (int i = 0; i < 3; i++) boxBlur(p, r);
}

Plane shrink(const Plane& p, int f) {
  if (f <= 1) return p;
  Plane o(std::max(1, p.w / f), std::max(1, p.h / f));
  spread(0, o.h, [&](int a, int b) {
    for (int y = a; y < b; y++) for (int x = 0; x < o.w; x++) {
      float s = 0; for (int j = 0; j < f; j++) { const float* q = p.row(y * f + j) + x * f; for (int i = 0; i < f; i++) s += q[i]; }
      o.row(y)[x] = s / float(f * f);
    }
  });
  return o;
}
// Reads a small plane as if it had the full size. `out` gets one row.
struct Enlarge {
  const Plane& p; std::vector<int> ix; std::vector<float> fx; float sy;
  Enlarge(const Plane& p_, int w, int h) : p(p_), ix(size_t(w)), fx(size_t(w)), sy(float(p_.h) / float(h)) {
    float sx = float(p.w) / float(w);
    for (int x = 0; x < w; x++) { float X = cl((float(x) + 0.5f) * sx - 0.5f, 0, std::max(0.f, float(p.w) - 1.001f)); ix[size_t(x)] = int(X); fx[size_t(x)] = X - float(int(X)); }
  }
  void row(int y, float* out) const {
    float Y = cl((float(y) + 0.5f) * sy - 0.5f, 0, std::max(0.f, float(p.h) - 1.001f)); int iy = int(Y); float f = Y - float(iy);
    const float *a = p.row(iy), *b = p.row(std::min(iy + 1, p.h - 1)); int far = p.w > 1 ? 1 : 0;
    for (size_t x = 0; x < ix.size(); x++) { int i = ix[x]; float k = fx[x]; out[x] = (a[i] * (1 - k) + a[i + far] * k) * (1 - f) + (b[i] * (1 - k) + b[i + far] * k) * f; }
  }
};

// Smooths a plane but keeps its edges (guided filter, worked out at a smaller size). Values run from 0 to 1.
struct Guided {
  Plane a, b;
  Guided(const Plane& full, int radius, float eps) {
    int f = std::clamp(radius / 4, 1, 8);
    Plane s = shrink(full, f); int r = std::max(1, radius / f);
    Plane mean = s, sq = s; for (auto& v : sq.v) v *= v;
    boxBlur(mean, r); boxBlur(sq, r);
    a = Plane(s.w, s.h); b = Plane(s.w, s.h);
    for (size_t i = 0; i < s.v.size(); i++) { float var = std::max(0.f, sq.v[i] - mean.v[i] * mean.v[i]); a.v[i] = var / (var + eps); b.v[i] = mean.v[i] * (1 - a.v[i]); }
    boxBlur(a, r); boxBlur(b, r);
  }
};

// Smooths `v` along the edges of `guide`. Both have the same size.
void follow(Plane& v, const Plane& guide, int r, float eps) {
  Plane mg = guide, mv = v, gg = guide, gv = v;
  for (size_t i = 0; i < v.v.size(); i++) { gg.v[i] = guide.v[i] * guide.v[i]; gv.v[i] = guide.v[i] * v.v[i]; }
  for (Plane* q : {&mg, &mv, &gg, &gv}) boxBlur(*q, r);
  Plane a(v.w, v.h), b(v.w, v.h);
  for (size_t i = 0; i < v.v.size(); i++) { a.v[i] = (gv.v[i] - mg.v[i] * mv.v[i]) / (std::max(0.f, gg.v[i] - mg.v[i] * mg.v[i]) + eps); b.v[i] = mv.v[i] - a.v[i] * mg.v[i]; }
  boxBlur(a, r); boxBlur(b, r);
  for (size_t i = 0; i < v.v.size(); i++) v.v[i] = a.v[i] * guide.v[i] + b.v[i];
}

Plane lumaPlane(const Picture& p) {
  Plane y(p.w, p.h);
  spread(0, p.h, [&](int a, int b) { for (int j = a; j < b; j++) { const uint8_t* s = p.px + size_t(j) * p.step; float* o = y.row(j); for (int x = 0; x < p.w; x++, s += 4) o[x] = lumaOf(s) * (1 / 255.f); } });
  return y;
}

// The same noise for the same place, every time.
inline float noiseAt(int x, int y) {
  uint32_t h = uint32_t(x) * 374761393u + uint32_t(y) * 668265263u; h = (h ^ (h >> 13)) * 1274126177u; h ^= h >> 16;
  uint32_t g = h * 2654435761u; g ^= g >> 15;
  return (float(h & 0xFFFF) + float(h >> 16) + float(g & 0xFFFF) + float(g >> 16)) * (1.f / 65535.f) - 2.f;  // roughly a bell curve
}

float srgbToLight[256]; uint8_t lightToSrgb[4097];
struct Tables { Tables() {
  for (int i = 0; i < 256; i++) srgbToLight[i] = std::pow(float(i) / 255.f, 2.2f);
  for (int i = 0; i <= 4096; i++) lightToSrgb[i] = u8(255.f * std::pow(float(i) / 4096.f, 1 / 2.2f));
} } tables;
inline uint8_t toSrgb(float v) {
  // The darkest tones need finer steps than the table has.
  return v < 0.004f ? u8(255.f * std::pow(std::max(0.f, v), 1 / 2.2f)) : lightToSrgb[int(cl(v, 0, 1) * 4096.f + 0.5f)];
}

}  // namespace

void colours(Picture p, const float* table, int n, float sharpen, float vignette) {
  std::vector<F4> t(size_t(n) * n * n);
  for (size_t i = 0; i < t.size(); i++) t[i] = F4{table[i * 3], table[i * 3 + 1], table[i * 3 + 2], 0} * 255.f;
  const int w = p.w, h = p.h; const float shape = float(w) / float(h);
  std::vector<uint8_t> copy;
  if (sharpen > 0) { copy.resize(size_t(h) * p.step); std::memcpy(copy.data(), p.px, copy.size()); }
  int at[256]; float part[256];
  for (int i = 0; i < 256; i++) { float v = float(i) / 255.f * float(n - 1); at[i] = std::min(n - 2, int(v)); part[i] = v - float(at[i]); }
  const int G = n, B = n * n;
  spread(0, h, [&](int a, int b) {
    for (int y = a; y < b; y++) {
      uint8_t* o = p.px + size_t(y) * p.step;
      const uint8_t *c = nullptr, *u = nullptr, *d = nullptr;
      if (sharpen > 0) { c = &copy[size_t(y) * p.step]; u = &copy[size_t(std::max(0, y - 1)) * p.step]; d = &copy[size_t(std::min(h - 1, y + 1)) * p.step]; }
      for (int x = 0; x < w; x++, o += 4) {
        uint8_t in[3] = {o[0], o[1], o[2]};
        if (sharpen > 0) {
          int l = std::max(0, x - 1) * 4, r = std::min(w - 1, x + 1) * 4, m = x * 4;
          for (int k = 0; k < 3; k++) in[k] = u8(float(c[m + k]) + (float(c[m + k]) - 0.25f * float(c[l + k] + c[r + k] + u[m + k] + d[m + k])) * sharpen);
        }
        const F4* q = &t[size_t(at[in[2]] * B + at[in[1]] * G + at[in[0]])];
        float fr = part[in[0]], fg = part[in[1]], fb = part[in[2]];
        F4 v = ((q[0] * (1 - fr) + q[1] * fr) * (1 - fg) + (q[G] * (1 - fr) + q[G + 1] * fr) * fg) * (1 - fb) +
               ((q[B] * (1 - fr) + q[B + 1] * fr) * (1 - fg) + (q[B + G] * (1 - fr) + q[B + G + 1] * fr) * fg) * fb;
        if (vignette > 0) {
          float dx = ((float(x) + 0.5f) / float(w) - 0.5f) * std::min(shape, 1.f), dy = ((float(y) + 0.5f) / float(h) - 0.5f) * std::min(1 / shape, 1.f);
          float s = cl((std::sqrt(dx * dx + dy * dy) * 1.25f - 0.18f) / 0.57f, 0, 1); v *= 1 - vignette * s * s * (3 - 2 * s);
        }
        o[0] = u8(v[0]); o[1] = u8(v[1]); o[2] = u8(v[2]);
      }
    }
  });
}

void detail(Picture p, const Detail& d) {
  const int w = p.w, h = p.h, side = std::min(w, h);
  if (d.dehaze != 0) {
    // Haze lifts the darkest channel. How much it does so, area by area, is how much of it there is.
    int f = std::max(1, side / 240); Plane dark(w / f, h / f);
    Plane y = lumaPlane(p); std::vector<float> top = shrink(y, f).v; std::nth_element(top.begin(), top.begin() + long(top.size() * 99 / 100), top.end());
    float air = cl(top[top.size() * 99 / 100], 0.55f, 1) * 255.f;
    spread(0, dark.h, [&](int a, int b) { for (int j = a; j < b; j++) for (int x = 0; x < dark.w; x++) {
      float m = 255; for (int k = 0; k < f; k++) { const uint8_t* q = p.px + size_t(j * f + k) * p.step + size_t(x) * f * 4; for (int i = 0; i < f; i++, q += 4) m = std::min(m, float(std::min({q[0], q[1], q[2]}))); }
      dark.row(j)[x] = m / air;
    } });
    { Plane c = dark; int r = 3; spread(0, dark.h, [&](int a, int b) { for (int j = a; j < b; j++) for (int x = 0; x < dark.w; x++) { float m = 1; for (int q = std::max(0, j - r); q <= std::min(dark.h - 1, j + r); q++) for (int i = std::max(0, x - r); i <= std::min(dark.w - 1, x + r); i++) m = std::min(m, c.row(q)[i]); dark.row(j)[x] = m; } }); }
    Plane g = shrink(y, f); g.w = std::min(g.w, dark.w); follow(dark, g, 14, 0.0015f);
    Enlarge big(dark, w, h); float k = d.dehaze;
    spread(0, h, [&](int a, int b) {
      std::vector<float> r(static_cast<size_t>(w));
      for (int j = a; j < b; j++) {
        big.row(j, r.data()); uint8_t* q = p.px + size_t(j) * p.step;
        for (int x = 0; x < w; x++, q += 4) {
          float t = k > 0 ? std::max(0.28f, 1 - 0.85f * k * cl(r[size_t(x)], 0, 1)) : 1.f, thick = k < 0 ? -0.55f * k : 0.f;
          for (int c = 0; c < 3; c++) { float v = (float(q[c]) - air) / t + air; q[c] = u8(v + (air * 0.94f - v) * thick); }
        }
      }
    });
  }
  if (d.smooth > 0) {
    // Colour noise is smoothed more than brightness, because nobody misses it.
    Plane y = lumaPlane(p), cb(w, h), cr(w, h);
    spread(0, h, [&](int a, int b) { for (int j = a; j < b; j++) { const uint8_t* q = p.px + size_t(j) * p.step; for (int x = 0; x < w; x++, q += 4) { cb.row(j)[x] = float(q[2]) / 255.f - y.row(j)[x]; cr.row(j)[x] = float(q[0]) / 255.f - y.row(j)[x]; } } });
    int r = std::max(2, side / 450); float e = 0.0004f + 0.004f * d.smooth * d.smooth;
    Guided gy(y, r, e), gb(cb, r * 2, e * 3), gr(cr, r * 2, e * 3);
    Enlarge ay(gy.a, w, h), by(gy.b, w, h), ab(gb.a, w, h), bb(gb.b, w, h), ar(gr.a, w, h), br(gr.b, w, h);
    spread(0, h, [&](int a, int b) {
      std::vector<float> m(size_t(w) * 6); float* v[6]; for (int i = 0; i < 6; i++) v[i] = &m[size_t(w) * size_t(i)];
      for (int j = a; j < b; j++) {
        ay.row(j, v[0]); by.row(j, v[1]); ab.row(j, v[2]); bb.row(j, v[3]); ar.row(j, v[4]); br.row(j, v[5]);
        uint8_t* q = p.px + size_t(j) * p.step; float k = std::min(1.f, d.smooth * 1.6f);
        for (int x = 0; x < w; x++, q += 4) {
          float Y = y.row(j)[x], U = cb.row(j)[x], V = cr.row(j)[x]; Y += k * (v[0][x] * Y + v[1][x] - Y); U += k * (v[2][x] * U + v[3][x] - U); V += k * (v[4][x] * V + v[5][x] - V);
          float R = Y + V, B = Y + U; q[0] = u8(R * 255); q[2] = u8(B * 255); q[1] = u8((Y - 0.2126f * R - 0.0722f * B) / 0.7152f * 255);
        }
      }
    });
  }
  if (d.clarity == 0 && d.texture == 0 && d.hdr == 0) return;
  Plane y = lumaPlane(p);
  Guided wide(y, std::max(4, side / 28), 0.012f), fine(y, std::max(2, side / 260), 0.0012f);
  Enlarge wa(wide.a, w, h), wb(wide.b, w, h), fa(fine.a, w, h), fb(fine.b, w, h);
  spread(0, h, [&](int a, int b) {
    std::vector<float> m(size_t(w) * 4); float* v[4]; for (int i = 0; i < 4; i++) v[i] = &m[size_t(w) * size_t(i)];
    for (int j = a; j < b; j++) {
      wa.row(j, v[0]); wb.row(j, v[1]); fa.row(j, v[2]); fb.row(j, v[3]);
      uint8_t* q = p.px + size_t(j) * p.step; const float* Y = y.row(j);
      for (int x = 0; x < w; x++, q += 4) {
        float was = Y[x], base = v[0][x] * was + v[1][x], small = v[2][x] * was + v[3][x], now = was;
        float middle = 1 - (2 * was - 1) * (2 * was - 1) * 0.6f;  // the extremes would only clip
        now += (small - base) * (d.clarity > 0 ? 1.5f : 0.8f) * d.clarity * middle;
        now += (was - small) * (d.texture > 0 ? 2.2f : 0.9f) * d.texture * middle;
        if (d.hdr > 0) {
          // Dark areas are opened and bright ones held back, and what stands out within them is kept.
          float dark = 1 - smooth01(0.0f, 0.55f, base), light = smooth01(0.5f, 1.f, base);
          now += d.hdr * (0.30f * dark * std::sqrt(std::max(0.f, base)) * (1 - base) - 0.10f * light * base * base + 0.9f * (was - base) * middle);
        }
        now = cl(now, 0, 1); float gain = was > 0.004f ? std::min(now / was, 4.f) : 1.f, add = (now - was) * 255.f;
        for (int c = 0; c < 3; c++) { float o = float(q[c]); q[c] = u8(0.55f * o * gain + 0.45f * (o + add)); }
      }
    }
  });
}

void finish(Picture p, float glow, float halation, float grain, float size) {
  const int w = p.w, h = p.h, side = std::min(w, h);
  if (glow > 0 || halation > 0) {
    int f = std::max(1, side / 360); Plane c[3], hot(w / f, h / f);
    for (auto& q : c) q = Plane(w / f, h / f);
    spread(0, hot.h, [&](int a, int b) { for (int j = a; j < b; j++) for (int x = 0; x < hot.w; x++) {
      float s[3] = {0, 0, 0}; for (int k = 0; k < f; k++) { const uint8_t* q = p.px + size_t(j * f + k) * p.step + size_t(x) * f * 4; for (int i = 0; i < f; i++, q += 4) for (int e = 0; e < 3; e++) s[e] += srgbToLight[q[e]]; }
      float n = 1.f / float(f * f), y = (0.2126f * s[0] + 0.7152f * s[1] + 0.0722f * s[2]) * n, bright = smooth01(0.35f, 0.9f, y);
      for (int e = 0; e < 3; e++) c[e].row(j)[x] = s[e] * n * (0.18f + 0.82f * bright);
      hot.row(j)[x] = smooth01(0.45f, 0.9f, y);
    } });
    if (glow > 0) for (auto& q : c) softBlur(q, 9.f);
    Plane ring = hot; if (halation > 0) { softBlur(ring, 4.f); }
    Enlarge g0(c[0], w, h), g1(c[1], w, h), g2(c[2], w, h), rr(ring, w, h), hh(hot, w, h);
    spread(0, h, [&](int a, int b) {
      std::vector<float> m(size_t(w) * 5); float* v[5]; for (int i = 0; i < 5; i++) v[i] = &m[size_t(w) * size_t(i)];
      for (int j = a; j < b; j++) {
        g0.row(j, v[0]); g1.row(j, v[1]); g2.row(j, v[2]); rr.row(j, v[3]); hh.row(j, v[4]);
        uint8_t* q = p.px + size_t(j) * p.step;
        for (int x = 0; x < w; x++, q += 4) {
          float o[3]; for (int e = 0; e < 3; e++) { float l = srgbToLight[q[e]]; o[e] = 1 - (1 - l) * (1 - glow * 0.75f * std::min(1.f, v[e][x])); }
          // Light that bounced off the back of the film: a red edge around the brightest things, not on them.
          float r = halation * std::max(0.f, v[3][x] - v[4][x] * 0.75f); o[0] += r * 1.5f; o[1] += r * 0.32f; o[2] += r * 0.04f;
          for (int e = 0; e < 3; e++) q[e] = toSrgb(o[e]);
        }
      }
    });
  }
  if (grain > 0) {
    float cell = std::max(1.f, float(side) / 1080.f * (0.8f + 2.4f * size)), inv = 1 / cell;
    // Grain is as wide as `cell`, so on a small preview it has to be fainter to look the same.
    float fade = std::min(1.f, float(side) / 1080.f * (0.8f + 2.4f * size)); fade = 0.35f + 0.65f * fade;
    int gw = int(float(w) * inv) + 3;
    spread(0, h, [&](int a, int b) {
      std::vector<float> r0(static_cast<size_t>(gw)), r1(static_cast<size_t>(gw)); int have = -10;
      for (int j = a; j < b; j++) {
        float Y = float(j) * inv; int iy = int(Y); float fy = Y - float(iy);
        if (iy != have) { for (int i = 0; i < gw; i++) { r0[size_t(i)] = noiseAt(i, iy); r1[size_t(i)] = noiseAt(i, iy + 1); } have = iy; }
        uint8_t* q = p.px + size_t(j) * p.step;
        for (int x = 0; x < w; x++, q += 4) {
          float X = float(x) * inv; int i = int(X); float fx = X - float(i); size_t s = size_t(i);
          float n = (r0[s] * (1 - fx) + r0[s + 1] * fx) * (1 - fy) + (r1[s] * (1 - fx) + r1[s + 1] * fx) * fy;
          float y = lumaOf(q) / 255.f, k = grain * fade * 34.f * (0.35f + 2.6f * y * (1 - y)) * n;
          for (int c = 0; c < 3; c++) q[c] = u8(float(q[c]) + k);
        }
      }
    });
  }
}

void lens(Picture p, const uint8_t* keep, float radius, float lights) {
  const int w = p.w, h = p.h, side = std::min(w, h); float R = radius * float(side);
  if (R < 0.7f) return;
  int f = std::max(1, int(R / 11.f + 0.5f)); int sw = w / f, sh = h / f; float r = R / float(f);
  // Light, weighted by how blurred each spot is meant to be, so that sharp things don't smear outwards.
  std::vector<F4> s(size_t(sw) * sh);
  spread(0, sh, [&](int a, int b) { for (int j = a; j < b; j++) for (int x = 0; x < sw; x++) {
    F4 t = {}; for (int k = 0; k < f; k++) { const uint8_t* q = p.px + size_t(j * f + k) * p.step + size_t(x) * f * 4; const uint8_t* m = keep + size_t(j * f + k) * w + x * f; for (int i = 0; i < f; i++, q += 4) {
      float g = 1.004f - float(m[i]) / 255.f, y = lumaOf(q) / 255.f, e = g * (1 + lights * 5.f * smooth01(0.72f, 1.f, y));
      t += F4{srgbToLight[q[0]] * e, srgbToLight[q[1]] * e, srgbToLight[q[2]] * e, e}; } }
    s[size_t(j) * sw + x] = t;
  } });
  auto disc = [&](float rad) {
    std::vector<F4> o(s.size()); int n = int(rad + 0.999f); std::vector<int> half(size_t(2 * n + 1)); std::vector<float> edge(size_t(2 * n + 1));
    for (int j = -n; j <= n; j++) { float q = rad * rad - float(j * j); float e = q > 0 ? std::sqrt(q) : 0; half[size_t(j + n)] = q > 0 ? int(e) : -1; edge[size_t(j + n)] = e - float(int(e)); }
    // Running totals along each row make the cost depend on the height of the disc only.
    std::vector<F4> run(size_t(sw + 1) * sh);
    spread(0, sh, [&](int a, int b) { for (int j = a; j < b; j++) { F4 t = {}; F4* q = &run[size_t(j) * (sw + 1)]; q[0] = t; for (int x = 0; x < sw; x++) { t += s[size_t(j) * sw + x]; q[x + 1] = t; } } });
    spread(0, sh, [&](int a, int b) { for (int j = a; j < b; j++) for (int x = 0; x < sw; x++) {
      F4 t = {};
      for (int k = -n; k <= n; k++) { int hw = half[size_t(k + n)]; if (hw < 0) continue; int y = std::clamp(j + k, 0, sh - 1); const F4* q = &run[size_t(y) * (sw + 1)]; int x0 = std::max(0, x - hw), x1 = std::min(sw, x + hw + 1);
        t += q[x1] - q[x0]; float e = edge[size_t(k + n)]; if (x0 > 0) t += s[size_t(y) * sw + x0 - 1] * e; if (x1 < sw) t += s[size_t(y) * sw + x1] * e; }
      o[size_t(j) * sw + x] = t / std::max(1e-6f, t[3]);
    } });
    return o;
  };
  std::vector<F4> full = disc(r), some = disc(r * 0.45f);
  spread(0, h, [&](int a, int b) { for (int y = a; y < b; y++) {
    float Y = cl((float(y) + 0.5f) / float(f) - 0.5f, 0, float(sh) - 1.001f); int iy = int(Y); float fy = Y - float(iy);
    uint8_t* q = p.px + size_t(y) * p.step; const uint8_t* m = keep + size_t(y) * w;
    for (int x = 0; x < w; x++, q += 4) {
      float g = 1 - float(m[x]) / 255.f; if (g <= 0.004f) continue;
      float X = cl((float(x) + 0.5f) / float(f) - 0.5f, 0, float(sw) - 1.001f); int ix = int(X); float fx = X - float(ix); size_t i = size_t(iy) * sw + ix;
      auto at = [&](const std::vector<F4>& o) { return (o[i] * (1 - fx) + o[i + 1] * fx) * (1 - fy) + (o[i + sw] * (1 - fx) + o[i + sw + 1] * fx) * fy; };
      F4 v = F4{srgbToLight[q[0]], srgbToLight[q[1]], srgbToLight[q[2]], 0};
      if (g < 0.5f) { F4 u = at(some); float k = g * 2; v = v * (1 - k) + u * k; } else { F4 u = at(some), z = at(full); float k = g * 2 - 1; v = u * (1 - k) + z * k; }
      q[0] = toSrgb(v[0]); q[1] = toSrgb(v[1]); q[2] = toSrgb(v[2]);
    }
  } });
}

void skin(Picture p, const uint8_t* where, float amount, float faceSize) {
  const int w = p.w, h = p.h; if (amount <= 0) return;
  // The person's own skin tone, whatever it is.
  std::vector<float> U, V;
  for (int y = 0; y < h; y += std::max(1, h / 300)) for (int x = 0; x < w; x += std::max(1, w / 300)) if (where[size_t(y) * w + x] > 200) {
    const uint8_t* q = p.px + size_t(y) * p.step + size_t(x) * 4; float l = lumaOf(q); if (l < 12) continue; U.push_back((q[2] - l) / (l + 40)); V.push_back((q[0] - l) / (l + 40)); }
  if (U.size() < 20) return;
  auto mid = [](std::vector<float>& v) { auto m = v.begin() + long(v.size() / 2); std::nth_element(v.begin(), m, v.end()); return *m; };
  float u0 = mid(U), v0 = mid(V);
  int r = std::max(2, int(faceSize * float(std::min(w, h)) * 0.045f)); float eps = 0.0025f + 0.006f * amount;
  Plane c[3]; for (auto& q : c) q = Plane(w, h);
  spread(0, h, [&](int a, int b) { for (int j = a; j < b; j++) { const uint8_t* q = p.px + size_t(j) * p.step; for (int x = 0; x < w; x++, q += 4) for (int e = 0; e < 3; e++) c[e].row(j)[x] = float(q[e]) / 255.f; } });
  // Whether a spot is skin is judged from its surroundings, so that blemishes count and lips and eyes don't.
  int f = std::clamp(r / 3, 1, 8); Plane near[3]; for (int e = 0; e < 3; e++) { near[e] = shrink(c[e], f); boxBlur(near[e], std::max(1, r / f)); }
  Plane isSkin(near[0].w, near[0].h);
  for (size_t i = 0; i < isSkin.v.size(); i++) {
    float R = near[0].v[i], G = near[1].v[i], B = near[2].v[i], l = 0.2126f * R + 0.7152f * G + 0.0722f * B, k = 1.f / (l + 40 / 255.f), du = (B - l) * k - u0, dv = (R - l) * k - v0;
    isSkin.v[i] = 1 - smooth01(0.09f, 0.20f, std::sqrt(du * du + dv * dv));
  }
  Enlarge skinAt(isSkin, w, h);
  for (int e = 0; e < 3; e++) {
    Guided g(c[e], r, eps); Plane soft = c[e]; boxBlur(soft, std::max(1, r / 6));
    Enlarge A(g.a, w, h), B(g.b, w, h);
    spread(0, h, [&](int a, int b) {
      std::vector<float> va(static_cast<size_t>(w)), vb(static_cast<size_t>(w)), vs(static_cast<size_t>(w));
      for (int j = a; j < b; j++) {
        skinAt.row(j, vs.data()); A.row(j, va.data()); B.row(j, vb.data()); const uint8_t* m = where + size_t(j) * w; uint8_t* q = p.px + size_t(j) * p.step + e;
        for (int x = 0; x < w; x++, q += 4) {
          if (!m[x]) continue;
          float was = c[e].row(j)[x], even = va[size_t(x)] * was + vb[size_t(x)], pores = was - soft.row(j)[x];
          float to = even + pores * 0.55f; *q = u8((was + (to - was) * amount * vs[size_t(x)] * float(m[x]) / 255.f) * 255.f);
        }
      }
    });
  }
}

void mix(Picture o, Picture f, const uint8_t* mask, float amount) {
  int k = int(cl(amount, 0, 1) * 256.f + 0.5f);
  spread(0, o.h, [&](int a, int b) { for (int y = a; y < b; y++) { uint8_t* q = o.px + size_t(y) * o.step; const uint8_t* s = f.px + size_t(y) * f.step; const uint8_t* m = mask + size_t(y) * o.w;
    for (int x = 0; x < o.w; x++, q += 4, s += 4) { int e = m[x] * k; if (e) for (int c = 0; c < 4; c++) q[c] = uint8_t(q[c] + ((int(s[c]) - q[c]) * e + (1 << 15)) / (1 << 16)); } } });
}

void follow(Picture p, uint8_t* mask, float radius) {
  Plane g = lumaPlane(p), m(p.w, p.h);
  for (size_t i = 0; i < m.v.size(); i++) m.v[i] = float(mask[i]) / 255.f;
  Plane was = m;
  follow(m, g, std::max(2, int(radius * float(std::min(p.w, p.h)))), 0.0006f);
  // Where the mask was certain it stays certain; only its edge is redrawn.
  spread(0, p.h, [&](int a, int b) { for (int y = a; y < b; y++) for (int x = 0; x < p.w; x++) {
    size_t i = size_t(y) * p.w + x; float v = smooth01(0.28f, 0.72f, m.v[i]), o = was.v[i]; float sure = std::fabs(o - 0.5f) * 2; sure = smooth01(0.96f, 1.0f, sure) * 0.6f; mask[i] = u8((v + (o - v) * sure) * 255.f);
  } });
}

void feather(uint8_t* mask, int w, int h, float radius) {
  if (radius < 0.6f) return;
  int f = std::max(1, int(radius / 6)); Plane p(w, h); for (size_t i = 0; i < p.v.size(); i++) p.v[i] = mask[i];
  Plane s = shrink(p, f); softBlur(s, radius / float(f)); Enlarge e(s, w, h);
  spread(0, h, [&](int a, int b) { std::vector<float> r(static_cast<size_t>(w)); for (int y = a; y < b; y++) { e.row(y, r.data()); for (int x = 0; x < w; x++) mask[size_t(y) * w + x] = u8(r[size_t(x)]); } });
}

void warp(Picture o, Picture in, const float* grid, int gw, int gh) {
  const int w = o.w, h = o.h;
  auto cubic = [](float t, float* k) { float t2 = t * t, t3 = t2 * t; k[0] = -0.5f * t3 + t2 - 0.5f * t; k[1] = 1.5f * t3 - 2.5f * t2 + 1; k[2] = -1.5f * t3 + 2 * t2 + 0.5f * t; k[3] = 0.5f * t3 - 0.5f * t2; };
  spread(0, h, [&](int a, int b) { for (int y = a; y < b; y++) {
    float gy = float(y) / float(h - 1) * float(gh - 1); int iy = std::min(int(gy), gh - 2); float fy = gy - float(iy); uint8_t* q = o.px + size_t(y) * o.step;
    for (int x = 0; x < w; x++, q += 4) {
      float gx = float(x) / float(w - 1) * float(gw - 1); int ix = std::min(int(gx), gw - 2); float fx = gx - float(ix); const float *g0 = grid + (size_t(iy) * gw + ix) * 2, *g1 = g0 + size_t(gw) * 2;
      float dx = ((g0[0] * (1 - fx) + g0[2] * fx) * (1 - fy) + (g1[0] * (1 - fx) + g1[2] * fx) * fy) * float(w), dy = ((g0[1] * (1 - fx) + g0[3] * fx) * (1 - fy) + (g1[1] * (1 - fx) + g1[3] * fx) * fy) * float(w);
      if (std::fabs(dx) < 0.02f && std::fabs(dy) < 0.02f) { std::memcpy(q, in.px + size_t(y) * in.step + size_t(x) * 4, 4); continue; }
      float X = cl(float(x) + dx, 0, float(w - 1)), Y = cl(float(y) + dy, 0, float(h - 1)); int X0 = int(X), Y0 = int(Y); float kx[4], ky[4]; cubic(X - float(X0), kx); cubic(Y - float(Y0), ky);
      F4 t = {}; for (int j = 0; j < 4; j++) { const uint8_t* s = in.px + size_t(std::clamp(Y0 + j - 1, 0, h - 1)) * in.step; F4 r = {}; for (int i = 0; i < 4; i++) { const uint8_t* e = s + size_t(std::clamp(X0 + i - 1, 0, w - 1)) * 4; r += F4{float(e[0]), float(e[1]), float(e[2]), float(e[3])} * kx[i]; } t += r * ky[j]; }
      for (int c = 0; c < 4; c++) q[c] = u8(t[c]);
    }
  } });
}

}  // namespace photo
