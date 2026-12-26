#include "region_fill.h"

#include <algorithm>
#include <atomic>
#include <cmath>
#include <cstring>
#include <functional>

#include "pool.h"

namespace regionfill {
namespace {

constexpr int kGrid = 8;        // spacing of motion nodes
constexpr int kLevels = 4;      // pyramid levels for motion
constexpr int kHalfWin = 7;     // half size of a motion window
constexpr int kPatch = 3;       // half size of a synthesis patch
float kSteady = 5.5f;           // how far the surroundings may drift before a frame is looked at afresh

inline float clampf(float v, float lo, float hi) { return v < lo ? lo : (v > hi ? hi : v); }

// Four large pieces whatever the phone, because what the texture search finds depends on where they meet.
void parallelFor(int begin, int end, const std::function<void(int, int)>& body) {
  int n = end - begin, pieces = n < 8 ? 1 : 4;
  if (n <= 0) return;
  pool::Pool::get().run(pieces, [&](int i) { body(begin + int(int64_t(n) * i / pieces), begin + int(int64_t(n) * (i + 1) / pieces)); });
}
using pool::spread;

// Four numbers at a time. Every phone processor and compiler this is built for has these.
typedef float F4 __attribute__((vector_size(16)));
inline F4 load4(const float* p) { F4 v; std::memcpy(&v, p, 16); return v; }
inline void store4(float* p, F4 v) { std::memcpy(p, &v, 16); }
inline float sum4(F4 v) { return v[0] + v[1] + v[2] + v[3]; }

struct Plane {
  int w = 0, h = 0;
  std::vector<float> v;
  void reset(int w_, int h_) { w = w_; h = h_; v.assign(size_t(w) * h, 0.f); }
  float& at(int x, int y) { return v[size_t(y) * w + x]; }
  float at(int x, int y) const { return v[size_t(y) * w + x]; }
  float nearest(float x, float y) const { return v[size_t(int(y + 0.5f)) * w + int(x + 0.5f)]; }
  float sample(float x, float y) const {
    x = clampf(x, 0, w - 1.001f); y = clampf(y, 0, h - 1.001f);
    int ix = int(x), iy = int(y);
    float fx = x - ix, fy = y - iy;
    const float* p = &v[size_t(iy) * w + ix];
    return (p[0] * (1 - fx) + p[1] * fx) * (1 - fy) + (p[w] * (1 - fx) + p[w + 1] * fx) * fy;
  }
};

// Halves an image with a [1 3 3 1] filter, counting only valid pixels.
void downsample(const Plane& in, const Plane& valid, Plane& out, Plane& outValid) {
  static const float k[4] = {1, 3, 3, 1};
  out.reset(std::max(1, in.w / 2), std::max(1, in.h / 2));
  outValid.reset(out.w, out.h);
  for (int y = 0; y < out.h; y++)
    for (int x = 0; x < out.w; x++) {
      float s = 0, sw = 0, plain = 0;
      for (int j = 0; j < 4; j++)
        for (int i = 0; i < 4; i++) {
          int sx = std::clamp(2 * x + i - 1, 0, in.w - 1), sy = std::clamp(2 * y + j - 1, 0, in.h - 1);
          float w = k[i] * k[j], m = valid.at(sx, sy);
          s += w * m * in.at(sx, sy); sw += w * m; plain += w * in.at(sx, sy);
        }
      out.at(x, y) = sw > 0 ? s / sw : plain / 64.f;
      outValid.at(x, y) = sw >= 40.f ? 1.f : 0.f;
    }
}

struct Pyramid { std::vector<Plane> img, valid; };

struct Flow {
  int gw = 0, gh = 0;
  std::vector<float> dx, dy;
  bool cut = false;  // no usable motion between these frames (scene change)
  void sample(float x, float y, float& ox, float& oy) const {
    float gx = clampf(x / kGrid, 0, gw - 1.001f), gy = clampf(y / kGrid, 0, gh - 1.001f);
    int ix = int(gx), iy = int(gy);
    float fx = gx - ix, fy = gy - iy;
    size_t i = size_t(iy) * gw + ix;
    float a = (1 - fx) * (1 - fy), b = fx * (1 - fy), c = (1 - fx) * fy, d = fx * fy;
    ox = dx[i] * a + dx[i + 1] * b + dx[i + gw] * c + dx[i + gw + 1] * d;
    oy = dy[i] * a + dy[i + 1] * b + dy[i + gw] * c + dy[i + gw + 1] * d;
  }
};

struct Frame {
  std::vector<uint8_t> px;  // interleaved Y U V
  std::vector<uint8_t> raw; // the I420 input, returned untouched outside the region
  std::vector<uint8_t> guess; // the same picture with the region filled in by itself, once `state` says so
  std::atomic<int> state{0};  // 0 = has none of its own, 1 = being made, 2 = ready, 3 = could not be made
  bool active = true;
  Flow toNext, toPrev;
};

// ---- Motion -------------------------------------------------------------------------------

struct NodeResult { float dx = 0, dy = 0; bool ok = false; };

constexpr int kSide = 2 * kHalfWin + 1, kRow = kSide + 1;  // windows are handled in rows of 16, the last one unused

// A window of a plane as plain rows. Most lie inside and are read in place; the others are copied with the edge repeated.
struct Patch {
  const float* p; int step;
  float copy[(kSide + 3) * (kSide + 6)];
  Patch(const Plane& m, int x, int y, int w, int h) {
    if (x >= 0 && y >= 0 && x + w <= m.w && y + h <= m.h) { p = &m.v[size_t(y) * m.w + x]; step = m.w; return; }
    for (int j = 0; j < h; j++) {
      const float* row = &m.v[size_t(std::clamp(y + j, 0, m.h - 1)) * m.w];
      for (int i = 0; i < w; i++) copy[j * w + i] = row[std::clamp(x + i, 0, m.w - 1)];
    }
    p = copy; step = w;
  }
};

inline int floorInt(float v) { int i = int(v); return float(i) > v ? i - 1 : i; }

// Reads `rows` rows of n numbers (a multiple of four) at a position between the pixels.
inline void readBetween(const Plane& m, float x, float y, int n, int rows, float* out, int outStep) {
  int ix = floorInt(x), iy = floorInt(y); float fx = x - float(ix), fy = y - float(iy);
  Patch q(m, ix, iy, n + 1, rows + 1);
  F4 a = {fx, fx, fx, fx}, b = 1.f - a, c = {fy, fy, fy, fy}, d = 1.f - c;
  for (int j = 0; j < rows; j++) {
    const float *u = q.p + j * q.step, *v = u + q.step;
    for (int i = 0; i < n; i += 4) store4(out + j * outStep + i, (load4(u + i) * b + load4(u + i + 1) * a) * d + (load4(v + i) * b + load4(v + i + 1) * a) * c);
  }
}

// Which pixels of a window at (x, y) are usable: inside the given limits and marked valid. 1 or 0 for each.
inline void usable(const Plane& valid, float x, float y, float lo, float hiX, float hiY, float* out) {
  int X = floorInt(x + 0.5f), Y = floorInt(y + 0.5f);
  Patch q(valid, X, Y, kRow, kSide);
  float col[kRow]; for (int i = 0; i < kRow; i++) { float px = x + float(i); col[i] = i < kSide && px >= lo && px <= hiX ? 1.f : 0.f; }
  for (int j = 0; j < kSide; j++) {
    float py = y + float(j); float on = py >= lo && py <= hiY ? 1.f : 0.f; F4 r = {on, on, on, on};
    for (int i = 0; i < kRow; i += 4) store4(out + j * kRow + i, load4(q.p + j * q.step + i) * load4(col + i) * r);
  }
}

NodeResult trackNode(const Pyramid& a, const Pyramid& b, float x, float y, float ix, float iy) {
  NodeResult r;
  int levels = int(a.img.size());
  float scale0 = 1.f / float(1 << (levels - 1));
  float dx = ix * scale0, dy = iy * scale0;
  bool good = false;
  constexpr int N = kSide * kRow;
  alignas(16) float W[N], V[N], T[N], GX[N], GY[N], D[N], wide[(kSide + 2) * (kSide + 5)];
  constexpr int WS = kSide + 5;
  for (int l = levels - 1; l >= 0; l--) {
    const Plane &A = a.img[l], &B = b.img[l], &VA = a.valid[l], &VB = b.valid[l];
    float s = 1.f / float(1 << l);
    float cx = (x + 0.5f) * s - 0.5f - kHalfWin, cy = (y + 0.5f) * s - 0.5f - kHalfWin;  // the window's first corner
    good = false;
    usable(VA, cx, cy, 1, float(A.w - 2), float(A.h - 2), W);
    F4 cnt4 = {}; for (int n = 0; n < N; n += 4) cnt4 += load4(W + n);
    float cnt = sum4(cnt4);
    if (cnt >= float(kSide * kSide / 4)) {
      readBetween(A, cx - 1, cy - 1, WS, kSide + 2, wide, WS);
      F4 g11 = {}, g12 = {}, g22 = {};
      for (int j = 0; j < kSide; j++) {
        const float* m = wide + (j + 1) * WS + 1;
        for (int i = 0; i < kRow; i += 4) {
          int n = j * kRow + i; F4 w = load4(W + n);
          F4 gx = 0.5f * (load4(m + i + 1) - load4(m + i - 1)) * w, gy = 0.5f * (load4(m + i + WS) - load4(m + i - WS)) * w;
          store4(T + n, load4(m + i)); store4(GX + n, gx); store4(GY + n, gy);
          g11 += gx * gx; g12 += gx * gy; g22 += gy * gy;
        }
      }
      float G11 = sum4(g11), G12 = sum4(g12), G22 = sum4(g22), gt = G11 + G22, gd = G11 * G22 - G12 * G12;
      bool flat = 0.5f * (gt - std::sqrt(std::max(0.f, gt * gt - 4 * gd))) < 0.6f * cnt;
      for (int it = 0; it < (flat ? 0 : 6); it++) {
        float bx = cx + dx, by = cy + dy;
        if (!(std::fabs(bx) < 1e5f && std::fabs(by) < 1e5f)) break;
        usable(VB, bx, by, 0, float(B.w) - 1.01f, float(B.h) - 1.01f, V);
        readBetween(B, bx, by, kRow, kSide, D, kRow);
        F4 ws4 = {}, mean4 = {};
        for (int n = 0; n < N; n += 4) { F4 v = load4(V + n) * load4(W + n), d = load4(T + n) - load4(D + n); store4(V + n, v); store4(D + n, d); ws4 += v; mean4 += v * d; }
        float ws = sum4(ws4);
        if (ws < float(kSide * kSide) / 4.f) break;
        float mean = sum4(mean4) / ws;  // ignores a brightness offset between the frames
        F4 m = {mean, mean, mean, mean}, a11 = {}, a12 = {}, a22 = {}, c1 = {}, c2 = {};
        for (int n = 0; n < N; n += 4) {
          F4 d = load4(D + n) - m, w = load4(V + n) / (1.f + d * d * 0.004f), gx = load4(GX + n), gy = load4(GY + n), wx = w * gx, wy = w * gy;
          a11 += wx * gx; a12 += wx * gy; a22 += wy * gy; c1 += wx * d; c2 += wy * d;
        }
        float h11 = sum4(a11), h12 = sum4(a12), h22 = sum4(a22), b1 = sum4(c1), b2 = sum4(c2);
        float tr = h11 + h22, det = h11 * h22 - h12 * h12;
        float minEig = 0.5f * (tr - std::sqrt(std::max(0.f, tr * tr - 4 * det)));
        if (minEig < 2.5f * ws * 0.25f) break;
        good = true;
        float ux = (h22 * b1 - h12 * b2) / det, uy = (h11 * b2 - h12 * b1) / det;
        ux = clampf(ux, -3, 3); uy = clampf(uy, -3, 3);
        dx += ux; dy += uy;
        if (ux * ux + uy * uy < (l == 0 ? 2e-4f : 4e-3f)) break;
      }
    }
    if (l > 0) { dx *= 2; dy *= 2; }
  }
  r.dx = dx; r.dy = dy;
  r.ok = good && std::fabs(dx) < 160 && std::fabs(dy) < 160;
  return r;
}

bool solve3(double m[3][4]) {
  for (int c = 0; c < 3; c++) {
    int p = c;
    for (int r = c + 1; r < 3; r++) if (std::fabs(m[r][c]) > std::fabs(m[p][c])) p = r;
    if (std::fabs(m[p][c]) < 1e-9) return false;
    if (p != c) for (int k = 0; k < 4; k++) std::swap(m[p][k], m[c][k]);
    for (int r = 0; r < 3; r++) if (r != c) {
      double f = m[r][c] / m[c][c];
      for (int k = c; k < 4; k++) m[r][k] -= f * m[c][k];
    }
  }
  for (int r = 0; r < 3; r++) m[r][3] /= m[r][r];
  return true;
}

// dx = ax + bx*x + cx*y, dy = ay + by*x + cy*y
struct Affine {
  double p[6] = {0, 0, 0, 0, 0, 0};
  void at(float x, float y, float& dx, float& dy) const {
    dx = float(p[0] + p[1] * x + p[2] * y); dy = float(p[3] + p[4] * x + p[5] * y);
  }
};

Affine fitAffine(const std::vector<NodeResult>& n, int gw, int gh, int w, int h) {
  Affine a;
  std::vector<float> xs, ys;
  for (auto& r : n) if (r.ok) { xs.push_back(r.dx); ys.push_back(r.dy); }
  if (xs.empty()) return a;
  std::nth_element(xs.begin(), xs.begin() + xs.size() / 2, xs.end());
  std::nth_element(ys.begin(), ys.begin() + ys.size() / 2, ys.end());
  a.p[0] = xs[xs.size() / 2]; a.p[3] = ys[ys.size() / 2];
  if (xs.size() < 12) return a;
  double scale = std::max(w, h), sigma = 3.0;
  for (int it = 0; it < 12; it++) {
    double M[3][3] = {{0}}, bx[3] = {0}, by[3] = {0};
    for (int gy = 0; gy < gh; gy++) for (int gx = 0; gx < gw; gx++) {
      const NodeResult& r = n[size_t(gy) * gw + gx];
      if (!r.ok) continue;
      float x = float(gx * kGrid), y = float(gy * kGrid), ex, ey;
      a.at(x, y, ex, ey);
      double e = ((r.dx - ex) * (r.dx - ex) + (r.dy - ey) * (r.dy - ey)) / (sigma * sigma);
      double wgt = 1.0 / ((1 + e) * (1 + e));
      double v[3] = {1, x / scale, y / scale};
      for (int i = 0; i < 3; i++) {
        for (int j = 0; j < 3; j++) M[i][j] += wgt * v[i] * v[j];
        bx[i] += wgt * v[i] * r.dx; by[i] += wgt * v[i] * r.dy;
      }
    }
    double X[3][4], Y[3][4];
    for (int i = 0; i < 3; i++) {
      for (int j = 0; j < 3; j++) X[i][j] = Y[i][j] = M[i][j] + (i == j && i > 0 ? 1e-3 : 0);
      X[i][3] = bx[i]; Y[i][3] = by[i];
    }
    if (!solve3(X) || !solve3(Y)) break;
    a.p[0] = X[0][3]; a.p[1] = X[1][3] / scale; a.p[2] = X[2][3] / scale;
    a.p[3] = Y[0][3]; a.p[4] = Y[1][3] / scale; a.p[5] = Y[2][3] / scale;
    sigma = std::max(0.25, sigma * 0.7);
  }
  return a;
}

// Turns tracked nodes into a full field: affine plus a smoothly completed residual.
void completeFlow(std::vector<NodeResult>& n, int gw, int gh, int w, int h, Flow& out) {
  Affine a = fitAffine(n, gw, gh, w, h);
  out.gw = gw; out.gh = gh;
  size_t total = size_t(gw) * gh;
  out.dx.assign(total, 0); out.dy.assign(total, 0);
  std::vector<float> rx(total, 0), ry(total, 0);
  for (int gy = 0; gy < gh; gy++) for (int gx = 0; gx < gw; gx++) {
    size_t i = size_t(gy) * gw + gx;
    if (!n[i].ok) continue;
    float ex, ey; a.at(float(gx * kGrid), float(gy * kGrid), ex, ey);
    rx[i] = n[i].dx - ex; ry[i] = n[i].dy - ey;
    float m2 = rx[i] * rx[i] + ry[i] * ry[i];
    if (m2 < 0.15f * 0.15f) { rx[i] = ry[i] = 0; }           // measurement noise
    else if (m2 > 40.f * 40.f) { n[i].ok = false; rx[i] = ry[i] = 0; }
  }
  // A lone node that disagrees with its neighbours is a tracking error.
  std::vector<uint8_t> keep(total);
  for (int gy = 0; gy < gh; gy++) for (int gx = 0; gx < gw; gx++) {
    size_t i = size_t(gy) * gw + gx;
    keep[i] = n[i].ok;
    if (!n[i].ok || (rx[i] == 0 && ry[i] == 0)) continue;
    int agree = 0;
    for (int j = -1; j <= 1; j++) for (int k = -1; k <= 1; k++) {
      int X = gx + k, Y = gy + j;
      if ((!j && !k) || X < 0 || Y < 0 || X >= gw || Y >= gh) continue;
      size_t q = size_t(Y) * gw + X;
      if (n[q].ok && std::hypot(rx[q] - rx[i], ry[q] - ry[i]) < 0.6f + 0.2f * std::hypot(rx[i], ry[i])) agree++;
    }
    if (agree < 2) keep[i] = 0;
  }
  for (size_t i = 0; i < total; i++) if (!keep[i]) rx[i] = ry[i] = 0;
  for (int it = 0; it < 80; it++)
    for (int gy = 0; gy < gh; gy++) for (int gx = 0; gx < gw; gx++) {
      size_t i = size_t(gy) * gw + gx;
      if (keep[i]) continue;
      float sx = 0, sy = 0, c = 0;
      auto add = [&](int X, int Y) {
        if (X < 0 || Y < 0 || X >= gw || Y >= gh) return;
        size_t q = size_t(Y) * gw + X; sx += rx[q]; sy += ry[q]; c += 1;
      };
      add(gx - 1, gy); add(gx + 1, gy); add(gx, gy - 1); add(gx, gy + 1);
      rx[i] += 1.6f * (sx / (c + 0.02f) - rx[i]); ry[i] += 1.6f * (sy / (c + 0.02f) - ry[i]);
    }
  for (int gy = 0; gy < gh; gy++) for (int gx = 0; gx < gw; gx++) {
    size_t i = size_t(gy) * gw + gx;
    float ex, ey; a.at(float(gx * kGrid), float(gy * kGrid), ex, ey);
    out.dx[i] = ex + rx[i]; out.dy[i] = ey + ry[i];
  }
}

// ---- Still-image synthesis (multi-scale PatchMatch) -----------------------------------------

struct Image3 {
  int w = 0, h = 0;
  std::vector<float> v;
  void reset(int w_, int h_) { w = w_; h = h_; v.assign(size_t(w) * h * 3, 0.f); }
  float* at(int x, int y) { return &v[(size_t(y) * w + x) * 3]; }
  const float* at(int x, int y) const { return &v[(size_t(y) * w + x) * 3]; }
};

struct Rng {
  uint32_t s;
  explicit Rng(uint32_t seed) : s(seed * 2654435761u + 1) {}
  uint32_t next() { s ^= s << 13; s ^= s >> 17; s ^= s << 5; return s; }
  int range(int n) { return n <= 1 ? 0 : int(next() % uint32_t(n)); }
};

void smoothFill(Image3& img, const std::vector<uint8_t>& hole) {
  int w = img.w, h = img.h;
  double mean[3] = {0, 0, 0}; size_t n = 0;
  for (size_t i = 0; i < hole.size(); i++) if (!hole[i]) { for (int c = 0; c < 3; c++) mean[c] += img.v[i * 3 + c]; n++; }
  for (size_t i = 0; i < hole.size(); i++) if (hole[i]) for (int c = 0; c < 3; c++) img.v[i * 3 + c] = n ? float(mean[c] / n) : 128.f;
  for (int it = 0; it < 200; it++)
    for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
      if (!hole[size_t(y) * w + x]) continue;
      float* p = img.at(x, y);
      const float *l = img.at(std::max(0, x - 1), y), *r = img.at(std::min(w - 1, x + 1), y);
      const float *u = img.at(x, std::max(0, y - 1)), *d = img.at(x, std::min(h - 1, y + 1));
      for (int c = 0; c < 3; c++) p[c] += 1.8f * (0.25f * (l[c] + r[c] + u[c] + d[c]) - p[c]);
    }
  for (auto& f : img.v) f = clampf(f, 0, 255);
}

// `hole` pixels are synthesised; `banned` pixels are never copied from. With `from` set, the hole already holds a first
// version, and work starts at that scale: its shapes stay, and its texture is replaced by real texture from around it.
void synthesise(Image3& full, const std::vector<uint8_t>& hole, const std::vector<uint8_t>& banned, int from = -1) {
  struct Level { Image3 img; std::vector<uint8_t> hole, banned; };
  std::vector<Level> pyr(1);
  pyr[0].img = full; pyr[0].hole = hole; pyr[0].banned = banned;
  while (int(pyr.size()) < (from >= 0 ? from + 1 : 7)) {
    const Level& s = pyr.back();
    if (std::min(s.img.w, s.img.h) < 40) break;
    Level d;
    d.img.reset(s.img.w / 2, s.img.h / 2);
    d.hole.assign(size_t(d.img.w) * d.img.h, 0); d.banned = d.hole;
    for (int y = 0; y < d.img.h; y++) for (int x = 0; x < d.img.w; x++) {
      float acc[3] = {0, 0, 0}; int n = 0, nh = 0, nb = 0;
      for (int j = 0; j < 2; j++) for (int i = 0; i < 2; i++) {
        size_t q = size_t(2 * y + j) * s.img.w + 2 * x + i;
        nh += s.hole[q]; nb += s.banned[q];
        if (!s.hole[q] || from >= 0) { for (int c = 0; c < 3; c++) acc[c] += s.img.v[q * 3 + c]; n++; }
      }
      size_t o = size_t(y) * d.img.w + x;
      for (int c = 0; c < 3; c++) d.img.v[o * 3 + c] = n ? acc[c] / n : 0;
      d.hole[o] = nh > 0; d.banned[o] = nb > 0 || nh > 0;
    }
    pyr.push_back(std::move(d));
  }

  std::vector<int> prevNN; int prevW = 0, prevH = 0;
  for (int L = int(pyr.size()) - 1; L >= 0; L--) {
    Level& lv = pyr[L];
    Image3& img = lv.img;
    int w = img.w, h = img.h;
    size_t total = size_t(w) * h;
    if (L == int(pyr.size()) - 1 && from < 0) smoothFill(img, lv.hole);

    std::vector<uint8_t> srcOk(total, 0), need(total, 0);
    std::vector<int> sources;
    {
      std::vector<int> bad((size_t(w) + 1) * (h + 1), 0), hol = bad;
      for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
        size_t o = size_t(y + 1) * (w + 1) + x + 1;
        bad[o] = bad[o - 1] + bad[o - w - 1] - bad[o - w - 2] + (lv.banned[size_t(y) * w + x] ? 1 : 0);
        hol[o] = hol[o - 1] + hol[o - w - 1] - hol[o - w - 2] + (lv.hole[size_t(y) * w + x] ? 1 : 0);
      }
      auto box = [&](const std::vector<int>& s, int x0, int y0, int x1, int y1) {
        x0 = std::max(0, x0); y0 = std::max(0, y0); x1 = std::min(w, x1); y1 = std::min(h, y1);
        return s[size_t(y1) * (w + 1) + x1] - s[size_t(y0) * (w + 1) + x1] - s[size_t(y1) * (w + 1) + x0] + s[size_t(y0) * (w + 1) + x0];
      };
      for (int y = kPatch; y < h - kPatch; y++) for (int x = kPatch; x < w - kPatch; x++)
        if (box(bad, x - kPatch, y - kPatch, x + kPatch + 1, y + kPatch + 1) == 0) { srcOk[size_t(y) * w + x] = 1; sources.push_back(y * w + x); }
      for (int y = 0; y < h; y++) for (int x = 0; x < w; x++)
        need[size_t(y) * w + x] = box(hol, x - kPatch, y - kPatch, x + kPatch + 1, y + kPatch + 1) > 0;
    }
    if (sources.size() < 16) {  // nothing to copy from at this scale
      if (L > 0) {
        Image3& up = pyr[L - 1].img;
        for (int y = 0; y < up.h; y++) for (int x = 0; x < up.w; x++) if (pyr[L - 1].hole[size_t(y) * up.w + x])
          std::memcpy(up.at(x, y), img.at(std::min(w - 1, x / 2), std::min(h - 1, y / 2)), 3 * sizeof(float));
        prevNN.clear();
        smoothFill(up, pyr[L - 1].hole);
      } else smoothFill(img, lv.hole);
      continue;
    }

    std::vector<int> nn(total, -1);
    std::vector<float> cost(total, 1e30f);
    // The patch around one pixel, laid out once and then held against many candidates.
    struct Target { float v[7 * 21], k[7 * 21]; int cnt; };
    static_assert(kPatch == 3);
    auto lift = [&](int x, int y, Target& t) {
      t.cnt = 0;
      for (int j = -kPatch, n = 0; j <= kPatch; j++) for (int i = -kPatch; i <= kPatch; i++, n += 3) {
        int tx = x + i, ty = y + j;
        if (tx < 0 || ty < 0 || tx >= w || ty >= h) { for (int c = 0; c < 3; c++) t.v[n + c] = t.k[n + c] = 0; continue; }
        const float* a = img.at(tx, ty); float k = lv.hole[size_t(ty) * w + tx] ? 1.f : 2.5f;
        for (int c = 0; c < 3; c++) { t.v[n + c] = a[c]; t.k[n + c] = k; }
        t.cnt++;
      }
    };
    auto dist = [&](const Target& t, int src, float best) {
      const float* b = img.at(src % w - kPatch, src / w - kPatch);
      float s = 0;
      for (int j = 0; j < 7; j++, b += size_t(w) * 3) {
        const float *v = t.v + j * 21, *k = t.k + j * 21; F4 r = {};
        for (int i = 0; i < 20; i += 4) { F4 d = load4(v + i) - load4(b + i); r += load4(k + i) * d * d; }
        float d = v[20] - b[20];
        s += sum4(r) + k[20] * d * d;
        if (s > best * 49.f) return 1e30f;
      }
      return s / float(t.cnt);
    };
    Rng seedRng(uint32_t(L + 7));
    for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
      size_t i = size_t(y) * w + x;
      if (!need[i]) continue;
      int c = -1;
      if (!prevNN.empty()) {
        int px = std::min(prevW - 1, x / 2), py = std::min(prevH - 1, y / 2), q = prevNN[size_t(py) * prevW + px];
        if (q >= 0) {
          int sx = std::min(w - 1, (q % prevW) * 2 + (x & 1)), sy = std::min(h - 1, (q / prevW) * 2 + (y & 1));
          if (srcOk[size_t(sy) * w + sx]) c = sy * w + sx;
        }
      }
      if (c < 0) c = sources[size_t(seedRng.range(int(sources.size())))];
      nn[i] = c;
    }
    // Start this scale from the coarser scale's matches.
    if (!prevNN.empty())
      for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
        size_t i = size_t(y) * w + x;
        if (lv.hole[i]) std::memcpy(img.at(x, y), &pyr[L].img.v[size_t(nn[i]) * 3], 3 * sizeof(float));
      }

    int rounds = L == 0 ? 3 : 6;
    for (int round = 0; round < rounds; round++) {
      parallelFor(0, h, [&](int y0, int y1) {
        for (int y = y0; y < y1; y++) for (int x = 0; x < w; x++) {
          size_t i = size_t(y) * w + x;
          if (need[i]) { Target tgt; lift(x, y, tgt); cost[i] = dist(tgt, nn[i], 1e30f); }
        }
      });
      for (int pass = 0; pass < 2; pass++) {
        bool rev = pass & 1;
        parallelFor(0, h, [&](int y0, int y1) {
          Rng rng(uint32_t(y0 * 131 + round * 17 + pass + L * 977));
          for (int yy = y0; yy < y1; yy++) for (int xx = 0; xx < w; xx++) {
            int y = rev ? y1 - 1 - (yy - y0) : yy, x = rev ? w - 1 - xx : xx;
            size_t i = size_t(y) * w + x;
            if (!need[i]) continue;
            int step = rev ? 1 : -1;
            Target tgt; lift(x, y, tgt);
            auto consider = [&](int cx, int cy) {
              if (cx < 0 || cy < 0 || cx >= w || cy >= h) return;
              int c = cy * w + cx;
              if (!srcOk[size_t(c)] || c == nn[i]) return;
              float d = dist(tgt, c, cost[i]);
              if (d < cost[i]) { cost[i] = d; nn[i] = c; }
            };
            int nx = x + step, ny = y + step;
            if (nx >= 0 && nx < w && need[size_t(y) * w + nx]) { int q = nn[size_t(y) * w + nx]; consider(q % w - step, q / w); }
            if (ny >= y0 && ny < y1 && need[size_t(ny) * w + x]) { int q = nn[size_t(ny) * w + x]; consider(q % w, q / w - step); }
            for (int r = std::max(w, h); r >= 1; r /= 2) {
              int q = nn[i];
              consider(q % w + rng.range(2 * r + 1) - r, q / w + rng.range(2 * r + 1) - r);
            }
          }
        });
      }
      // Vote: every patch covering a pixel proposes a colour for it.
      std::vector<float> cs;
      for (size_t i = 0; i < total; i++) if (need[i] && cost[i] < 1e29f) cs.push_back(cost[i]);
      if (cs.empty()) break;
      std::nth_element(cs.begin(), cs.begin() + cs.size() * 3 / 4, cs.end());
      float sigma2 = std::max(4.f, cs[cs.size() * 3 / 4]) * (round == rounds - 1 ? 0.12f : 0.6f);
      Image3 next = img;
      parallelFor(0, h, [&](int y0, int y1) {
        for (int y = y0; y < y1; y++) for (int x = 0; x < w; x++) {
          if (!lv.hole[size_t(y) * w + x]) continue;
          float acc[3] = {0, 0, 0}, sw = 0;
          float base = 1e30f;
          for (int j = -kPatch; j <= kPatch; j++) for (int i = -kPatch; i <= kPatch; i++) {
            int px = x + i, py = y + j;
            if (px >= 0 && py >= 0 && px < w && py < h) base = std::min(base, cost[size_t(py) * w + px]);
          }
          for (int j = -kPatch; j <= kPatch; j++) for (int i = -kPatch; i <= kPatch; i++) {
            int px = x + i, py = y + j;
            if (px < 0 || py < 0 || px >= w || py >= h) continue;
            size_t p = size_t(py) * w + px;
            if (nn[p] < 0) continue;
            const float* s = img.at(nn[p] % w - i, nn[p] / w - j);
            float k = std::exp(-(cost[p] - base) / (2 * sigma2)) / (1.f + 0.15f * (i * i + j * j));
            for (int c = 0; c < 3; c++) acc[c] += k * s[c];
            sw += k;
          }
          if (sw > 0) for (int c = 0; c < 3; c++) next.at(x, y)[c] = acc[c] / sw;
        }
      });
      img = std::move(next);
    }
    prevNN = nn; prevW = w; prevH = h;
  }
  full = pyr[0].img;
}

inline void sampleU8(const uint8_t* px, int w, int h, float x, float y, float out[3]) {
  x = clampf(x, 0, w - 1.001f); y = clampf(y, 0, h - 1.001f);
  int ix = int(x), iy = int(y);
  float fx = x - ix, fy = y - iy;
  const uint8_t* p = px + (size_t(iy) * w + ix) * 3;
  const uint8_t* q = p + size_t(w) * 3;
  float a = (1 - fx) * (1 - fy), b = fx * (1 - fy), c = (1 - fx) * fy, d = fx * fy;
  for (int k = 0; k < 3; k++) out[k] = p[k] * a + p[k + 3] * b + q[k] * c + q[k + 3] * d;
}

inline uint8_t toU8(float v) { return uint8_t(clampf(v + 0.5f, 0, 255)); }

}  // namespace

// ---- Engine -------------------------------------------------------------------------------

struct Engine::Impl {
  int w, h, window;
  std::vector<uint8_t> mask;     // as given
  std::vector<uint8_t> source;   // 1 where a pixel may be copied when the region is active
  std::vector<uint8_t> sourceIdle;
  std::vector<int> fill;         // indices of the pixels to replace
  std::vector<int> slot;         // pixel index -> position in `fill`, or -1
  std::deque<std::shared_ptr<Frame>> frames;
  int first = 0;                 // absolute index of frames.front()
  // What the frame being finished may look at. New frames can arrive in the meantime without disturbing it.
  std::vector<std::shared_ptr<Frame>> view;
  int viewFirst = 0, viewLast = -1;

  // Filling in single frames runs beside everything else.
  Guesser guesser; int pace = 1;
  std::vector<std::thread> helpers;
  std::deque<std::shared_ptr<Frame>> todo;
  std::mutex lock;
  std::condition_variable more, made;
  bool closing = false;
  std::vector<std::shared_ptr<Frame>> sinceKey;  // the last frame that got its own picture, and those after it
  std::vector<int> ring;                          // pixels around the region, thinned out
  int nextOut = 0, pushed = 0;
  bool finished = false;
  Pyramid lastPyr;

  // Synthesised content, carried along with the motion.
  bool haveAnchor = false;
  std::vector<uint8_t> anchorPx;
  std::vector<float> mapX, mapY;  // where each pixel sits in the anchor image, NaN if unknown
  int anchorAge = 0, fade = 0;
  float anchorMismatch = 0;
  std::vector<uint8_t> lastOut;
  Stats st; double revealedSum = 0; int activeFrames = 0;

  Impl(int w_, int h_, const uint8_t* m, int win) : w(w_), h(h_), window(std::max(1, win)), mask(m, m + size_t(w_) * h_) {
    size_t total = size_t(w) * h;
    source.assign(total, 0); sourceIdle.assign(total, 0); slot.assign(total, -1);
    for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
      size_t i = size_t(y) * w + x;
      if (mask[i] == kFill) { slot[i] = int(fill.size()); fill.push_back(int(i)); }
      // Bilinear sampling and codec ringing both reach past the edge of the region.
      bool ok = true, okIdle = true;
      for (int j = -2; j <= 2 && (ok || okIdle); j++) for (int k = -2; k <= 2; k++) {
        int X = std::clamp(x + k, 0, w - 1), Y = std::clamp(y + j, 0, h - 1);
        uint8_t v = mask[size_t(Y) * w + X];
        if (v != kKeep) ok = false;
        if (v == kAvoid) okIdle = false;
      }
      source[i] = ok; sourceIdle[i] = okIdle;
    }
  }

  Frame& frame(int abs) { return *view[size_t(abs - viewFirst)]; }

  ~Impl() {
    { std::lock_guard<std::mutex> l(lock); closing = true; }
    more.notify_all();
    for (auto& t : helpers) t.join();
  }

  void setGuesser(Guesser g, int workers, int every) {
    guesser = std::move(g); pace = std::max(1, every);
    std::vector<int> sum((size_t(w) + 1) * (h + 1), 0);
    for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) { size_t o = size_t(y + 1) * (w + 1) + x + 1; sum[o] = sum[o - 1] + sum[o - w - 1] - sum[o - w - 2] + (slot[size_t(y) * w + x] >= 0); }
    for (int y = 1; y < h - 1; y += 3) for (int x = 1; x < w - 1; x += 3) {
      if (!source[size_t(y) * w + x]) continue;
      int x0 = std::max(0, x - 14), y0 = std::max(0, y - 14), x1 = std::min(w, x + 15), y1 = std::min(h, y + 15);
      if (sum[size_t(y1) * (w + 1) + x1] - sum[size_t(y0) * (w + 1) + x1] - sum[size_t(y1) * (w + 1) + x0] + sum[size_t(y0) * (w + 1) + x0] > 0) ring.push_back(y * w + x);
    }
    for (int i = 0; i < std::max(1, workers); i++) helpers.emplace_back([this] {
      for (;;) {
        std::shared_ptr<Frame> f;
        { std::unique_lock<std::mutex> l(lock); more.wait(l, [&] { return closing || !todo.empty(); }); if (closing) return; f = todo.front(); todo.pop_front(); }
        std::vector<uint8_t> out(size_t(w) * h * 3); bool ok = false;
        try { ok = guesser(f->px.data(), out.data()); } catch (...) {}
        { std::lock_guard<std::mutex> l(lock); if (ok) { f->guess = std::move(out); guided = true; } f->state = ok ? 2 : 3; }
        made.notify_all();
      }
    });
  }

  // Whether the surroundings of the region still look as they did in the last frame with its own picture, once the motion
  // since then is taken out. If so, that picture still holds.
  bool steady() {
    if (sinceKey.empty() || ring.size() < 24) return false;
    const Frame& key = *sinceKey.front(); const Frame& now = *sinceKey.back();
    for (size_t k = 1; k < sinceKey.size(); k++) if (sinceKey[k]->toPrev.cut) return false;
    constexpr int kCell = 24; int cw = w / kCell + 1; size_t cells = size_t(cw) * (h / kCell + 1);
    std::vector<float> off(cells, 0), n(cells, 0);
    for (int i : ring) {
      float x = float(i % w), y = float(i / w), dx, dy;
      for (size_t k = sinceKey.size() - 1; k > 0; k--) { sinceKey[k]->toPrev.sample(x, y, dx, dy); x += dx; y += dy; }
      size_t c = size_t(i / w / kCell) * cw + i % w / kCell;
      if (x < 1 || y < 1 || x > w - 2 || y > h - 2 || !source[size_t(int(y)) * w + int(x)]) { off[c] += 6; n[c]++; continue; }
      float s[3]; sampleU8(key.px.data(), w, h, x, y, s); const uint8_t* q = &now.px[size_t(i) * 3];
      off[c] += std::fabs(s[0] - q[0]) + 0.7f * (std::fabs(s[1] - q[1]) + std::fabs(s[2] - q[2])); n[c]++;
    }
    for (size_t c = 0; c < cells; c++) if (n[c] >= 6 && off[c] / n[c] > kSteady) return false;
    return true;
  }

  // Decides whether the newest frame needs a picture of its own.
  void consider(const std::shared_ptr<Frame>& f, bool must) {
    if (!guesser) return;
    if (!f->active) { sinceKey.clear(); return; }
    if (f->state != 0) return;
    if (!must) sinceKey.push_back(f);
    int age = int(sinceKey.size()) - 1;
    if (!must && sinceKey.front()->state != 0 && (age < pace || (age < 8 * pace && age <= 10 && steady()))) return;
    f->state = 1; sinceKey.assign(1, f); keys++;
    { std::lock_guard<std::mutex> l(lock); todo.push_back(f); }
    more.notify_one();
  }
  int keys = 0;

  Pyramid buildPyramid(const Frame& f) {
    Pyramid p;
    p.img.resize(1); p.valid.resize(1);
    p.img[0].reset(w, h); p.valid[0].reset(w, h);
    const auto& ok = f.active ? source : sourceIdle;
    for (size_t i = 0; i < size_t(w) * h; i++) { p.img[0].v[i] = f.px[i * 3]; p.valid[0].v[i] = ok[i]; }
    while (int(p.img.size()) < kLevels && std::min(p.img.back().w, p.img.back().h) >= 40) {
      Plane a, b; downsample(p.img.back(), p.valid.back(), a, b);
      p.img.push_back(std::move(a)); p.valid.push_back(std::move(b));
    }
    return p;
  }

  std::atomic<bool> guided{false};

  void push(const uint8_t* i420, bool active) {
    auto f = std::make_shared<Frame>();
    f->active = active;
    f->raw.assign(i420, i420 + size_t(w) * h * 3 / 2);
    f->px.resize(size_t(w) * h * 3);
    int cw = w / 2, ch = h / 2;
    const uint8_t *Y = i420, *U = Y + size_t(w) * h, *V = U + size_t(cw) * ch;
    for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
      uint8_t* o = &f->px[(size_t(y) * w + x) * 3];
      size_t c = size_t(y / 2) * cw + x / 2;
      o[0] = Y[size_t(y) * w + x]; o[1] = U[c]; o[2] = V[c];
    }
    Pyramid pyr = buildPyramid(*f);
    std::shared_ptr<Frame> before;
    { std::lock_guard<std::mutex> l(lock); if (!frames.empty()) before = frames.back(); }
    if (before) {
      Frame& prev = *before;
      estimate(lastPyr, pyr, prev.toNext, f->toPrev);
      if (isCut(prev, *f, prev.toNext)) prev.toNext.cut = f->toPrev.cut = true;
    }
    lastPyr = std::move(pyr);
    consider(f, false);
    std::lock_guard<std::mutex> l(lock);
    frames.push_back(std::move(f));
    pushed++;
  }

  void finish() {
    std::shared_ptr<Frame> last;
    { std::lock_guard<std::mutex> l(lock); if (!frames.empty()) last = frames.back(); }
    if (last) consider(last, true);
    std::lock_guard<std::mutex> l(lock);
    finished = true;
  }

  void estimate(const Pyramid& a, const Pyramid& b, Flow& fwd, Flow& bwd) {
    int gw = (w + kGrid - 1) / kGrid + 1, gh = (h + kGrid - 1) / kGrid + 1;
    std::vector<NodeResult> f(size_t(gw) * gh), r(size_t(gw) * gh);
    spread(0, gh, [&](int y0, int y1) {
      for (int gy = y0; gy < y1; gy++) for (int gx = 0; gx < gw; gx++) {
        float x = std::min(float(gx * kGrid), float(w - 1)), y = std::min(float(gy * kGrid), float(h - 1));
        NodeResult p = trackNode(a, b, x, y, 0, 0);
        if (p.ok) {  // following the motion back must return to the start
          NodeResult q = trackNode(b, a, x + p.dx, y + p.dy, -p.dx, -p.dy);
          float e = std::hypot(p.dx + q.dx, p.dy + q.dy);
          p.ok = q.ok && e < 0.5f + 0.03f * std::hypot(p.dx, p.dy);
        }
        f[size_t(gy) * gw + gx] = p;
        NodeResult s = trackNode(b, a, x, y, 0, 0);
        if (s.ok) {
          NodeResult q = trackNode(a, b, x + s.dx, y + s.dy, -s.dx, -s.dy);
          s.ok = q.ok && std::hypot(s.dx + q.dx, s.dy + q.dy) < 0.5f + 0.03f * std::hypot(s.dx, s.dy);
        }
        r[size_t(gy) * gw + gx] = s;
      }
    });
    completeFlow(f, gw, gh, w, h, fwd);
    completeFlow(r, gw, gh, w, h, bwd);
  }

  bool isCut(const Frame& a, const Frame& b, const Flow& f) {
    double diff = 0, spread = 0, ma = 0, mb = 0; int n = 0;
    std::vector<std::pair<float, float>> v;
    for (int y = 2; y < h; y += 5) for (int x = 2; x < w; x += 5) {
      if (!source[size_t(y) * w + x]) continue;
      float dx, dy; f.sample(float(x), float(y), dx, dy);
      float X = x + dx, Yy = y + dy;
      if (X < 0 || Yy < 0 || X > w - 1 || Yy > h - 1 || !source[size_t(int(Yy)) * w + int(X)]) continue;
      float s[3]; sampleU8(b.px.data(), w, h, X, Yy, s);
      float p = a.px[(size_t(y) * w + x) * 3];
      v.push_back({p, s[0]}); ma += p; mb += s[0]; n++;
    }
    if (n < 30) return false;
    ma /= n; mb /= n;
    for (auto& p : v) { diff += std::fabs((p.first - ma) - (p.second - mb)); spread += std::fabs(p.first - ma); }
    diff /= n; spread /= n;
    return diff > 14 && diff > 0.6 * spread;
  }

  struct Src { const uint8_t* img = nullptr; float x = 0, y = 0; int id = 0; };

  bool trace(int t, int px, int py, int dir, Src& out, int& steps) {
    float x = float(px), y = float(py);
    for (int k = t, n = 1; n <= window; n++) {
      if (dir > 0 ? k >= viewLast : k <= viewFirst) return false;
      const Flow& f = dir > 0 ? frame(k).toNext : frame(k).toPrev;
      if (f.cut) return false;
      float dx, dy; f.sample(x, y, dx, dy);
      x += dx; y += dy; k += dir;
      if (x < 1 || y < 1 || x > w - 2 || y > h - 2) return false;
      const auto& ok = frame(k).active ? source : sourceIdle;
      size_t i = size_t(int(y)) * w + int(x);
      if (ok[i] && ok[i + 1] && ok[i + w] && ok[i + w + 1]) {
        out.img = frame(k).px.data(); out.x = x; out.y = y; out.id = k; steps = n;
        return true;
      }
    }
    return false;
  }

  void advanceMap(const Flow& back) {
    if (!haveAnchor) return;
    if (back.cut) { haveAnchor = false; lastOut.clear(); return; }
    std::vector<float> nx(mapX.size()), ny(mapY.size());
    for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
      size_t i = size_t(y) * w + x;
      float dx, dy; back.sample(float(x), float(y), dx, dy);
      float X = x + dx, Y = y + dy;
      nx[i] = ny[i] = NAN;
      if (X < 0 || Y < 0 || X > w - 1 || Y > h - 1) continue;
      X = std::min(X, w - 1.001f); Y = std::min(Y, h - 1.001f);
      int ix = int(X), iy = int(Y); float fx = X - ix, fy = Y - iy;
      size_t q = size_t(iy) * w + ix;
      float a = (1 - fx) * (1 - fy), b = fx * (1 - fy), c = (1 - fx) * fy, d = fx * fy;
      nx[i] = mapX[q] * a + mapX[q + 1] * b + mapX[q + w] * c + mapX[q + w + 1] * d;
      ny[i] = mapY[q] * a + mapY[q + 1] * b + mapY[q + w] * c + mapY[q + w + 1] * d;
    }
    mapX.swap(nx); mapY.swap(ny);
    anchorAge++;
  }

  void setAnchor(const std::vector<uint8_t>& px) {
    anchorPx = px; haveAnchor = true; anchorAge = 0;
    mapX.resize(size_t(w) * h); mapY.resize(size_t(w) * h);
    for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) { mapX[size_t(y) * w + x] = float(x); mapY[size_t(y) * w + x] = float(y); }
    st.anchors++;
  }

  // How badly the synthesised fill disagrees with the pixels around the region.
  float mismatch(const Frame& f, const std::vector<Src>& src) {
    std::vector<float> d;
    for (size_t n = 0; n < fill.size(); n++) {
      if (src[n].id != -1) continue;
      int i = fill[n], x = i % w, y = i / w;
      const int ox[4] = {-1, 1, 0, 0}, oy[4] = {0, 0, -1, 1};
      for (int k = 0; k < 4; k++) {
        int X = x + ox[k], Y = y + oy[k];
        if (X < 0 || Y < 0 || X >= w || Y >= h || mask[size_t(Y) * w + X] != kKeep) continue;
        float s[3]; sampleU8(src[n].img, w, h, src[n].x + ox[k], src[n].y + oy[k], s);
        d.push_back(f.px[(size_t(Y) * w + X) * 3] - s[0]);
      }
    }
    if (d.size() < 16) return 0;
    double m = 0, e = 0;
    for (float v : d) m += v;
    m /= d.size();
    for (float v : d) e += std::fabs(v - m);
    return float(e / d.size());
  }

  // Joins the sources so that only their detail is kept and every seam cancels out.
  void blend(const Frame& f, const std::vector<Src>& src, std::vector<float>& out) {
    size_t n = fill.size();
    const int ox[4] = {-1, 1, 0, 0}, oy[4] = {0, 0, -1, 1};
    std::vector<float> rhs(n * 3, 0); std::vector<int> nb(n * 4, -1); std::vector<float> cnt(n, 0);
    std::vector<uint8_t> loose(n, 0);
    auto differs = [](const float* u, const float* v) {
      return std::fabs(u[0] - v[0]) + 0.7f * (std::fabs(u[1] - v[1]) + std::fabs(u[2] - v[2])) > 48.f;
    };
    spread(0, int(n), [&](int a, int b) {
      for (int p = a; p < b; p++) {
        int i = fill[size_t(p)], x = i % w, y = i / w;
        const Src& s = src[size_t(p)];
        float c0[3]; sampleU8(s.img, w, h, s.x, s.y, c0);
        for (int k = 0; k < 4; k++) {
          int X = x + ox[k], Y = y + oy[k];
          if (X < 0 || Y < 0 || X >= w || Y >= h) continue;
          size_t q = size_t(Y) * w + X;
          if (mask[q] == kAvoid) continue;
          float cn[3], g[3];
          sampleU8(s.img, w, h, s.x + ox[k], s.y + oy[k], cn);
          for (int c = 0; c < 3; c++) g[c] = c0[c] - cn[c];
          if (slot[q] >= 0) {
            const Src& o = src[size_t(slot[q])];
            float d0[3], d1[3];
            sampleU8(o.img, w, h, o.x, o.y, d0); sampleU8(o.img, w, h, o.x - ox[k], o.y - oy[k], d1);
            // Where two sources show different things there is a real edge: keep it.
            bool edge = differs(cn, d0) && differs(d1, c0);
            for (int c = 0; c < 3; c++) g[c] = edge ? c0[c] - d0[c] : 0.5f * (g[c] + d1[c] - d0[c]);
            nb[size_t(p) * 4 + k] = slot[q];
          } else {
            float seen[3] = {float(f.px[q * 3]), float(f.px[q * 3 + 1]), float(f.px[q * 3 + 2])};
            if (differs(cn, seen)) { loose[size_t(p)] = 1; continue; }  // an object ends here
            for (int c = 0; c < 3; c++) g[c] += seen[c];
          }
          for (int c = 0; c < 3; c++) rhs[size_t(p) * 3 + c] += g[c];
          cnt[size_t(p)] += 1;
        }
        // A weak pull towards the source stops loosely bound areas from drifting.
        float pull = loose[size_t(p)] ? 0.5f : 1e-5f;
        for (int c = 0; c < 3; c++) rhs[size_t(p) * 3 + c] += pull * c0[c];
        cnt[size_t(p)] += pull;
      }
    });
    int span = 1;  // iterations needed grow with the size of the region
    { int run = 0; for (int y = 0; y < h; y++) { run = 0; for (int x = 0; x < w; x++) { run = slot[size_t(y) * w + x] >= 0 ? run + 1 : 0; span = std::max(span, run); } } }
    int colRun = 1;
    for (int x = 0; x < w; x++) { int run = 0; for (int y = 0; y < h; y++) { run = slot[size_t(y) * w + x] >= 0 ? run + 1 : 0; colRun = std::max(colRun, run); } }
    span = std::min(span, colRun);
    float omega = 2.f / (1.f + std::sin(3.14159265f / float(std::max(4, span + 1))));
    int iters = std::clamp(span * 2, 24, 240);
    for (int it = 0; it < iters; it++)
      for (size_t p = 0; p < n; p++) {
        if (cnt[p] == 0) continue;
        const int* q = &nb[p * 4];
        for (int c = 0; c < 3; c++) {
          float s = rhs[p * 3 + c];
          for (int k = 0; k < 4; k++) if (q[k] >= 0) s += out[size_t(q[k]) * 3 + c];
          out[p * 3 + c] += omega * (s / cnt[p] - out[p * 3 + c]);
        }
      }
  }

  void store(const Frame& f, const std::vector<float>& out, uint8_t* dst) {
    size_t n = fill.size();
    std::vector<uint8_t> done = f.px;
    for (size_t p = 0; p < n; p++) for (int c = 0; c < 3; c++) done[size_t(fill[p]) * 3 + c] = toU8(out[p * 3 + c]);
    int cw = w / 2, ch = h / 2;
    uint8_t *U = dst + size_t(w) * h, *V = U + size_t(cw) * ch;
    for (int i : fill) dst[i] = done[size_t(i) * 3];
    for (int y = 0; y < ch; y++) for (int x = 0; x < cw; x++) {
      int cnt = 0, su = 0, sv = 0;
      for (int j = 0; j < 2; j++) for (int k = 0; k < 2; k++) {
        size_t q = size_t(2 * y + j) * w + 2 * x + k;
        if (slot[q] >= 0) { cnt++; su += done[q * 3 + 1]; sv += done[q * 3 + 2]; }
      }
      if (cnt) { U[size_t(y) * cw + x] = uint8_t((su + cnt / 2) / cnt); V[size_t(y) * cw + x] = uint8_t((sv + cnt / 2) / cnt); }
    }
    lastOut.swap(done);
  }

  // The filled-in picture for a frame. Frames without one of their own borrow it from the frames on either side.
  bool guessFor(int t, std::vector<uint8_t>& out) {
    Frame& f = frame(t);
    if (f.state == 2) { out = f.guess; return true; }
    int reach = 12, ends[2] = {-1, -1};
    for (int side = 0; side < 2; side++) for (int k = t, d = side ? 1 : -1, n = 0; n < reach; n++) {
      if (d > 0 ? k >= viewLast : k <= viewFirst) break;
      if ((d > 0 ? frame(k).toNext : frame(k).toPrev).cut) break;
      k += d;
      if (frame(k).state == 2) { ends[side] = k; break; }
    }
    if (ends[0] < 0 && ends[1] < 0) return false;
    out = f.px;
    size_t n = fill.size();
    std::vector<float> got[2], off[2];
    for (int side = 0; side < 2; side++) {
      if (ends[side] < 0) continue;
      got[side].assign(n * 3, 0); off[side].assign(n, 1e6f);
      int e = ends[side], d = side ? 1 : -1; const uint8_t* g = frame(e).guess.data();
      spread(0, int(n), [&](int a, int b) {
        for (int p = a; p < b; p++) {
          float x = float(fill[size_t(p)] % w), y = float(fill[size_t(p)] / w);
          for (int k = t; k != e; k += d) { float dx, dy; (d > 0 ? frame(k).toNext : frame(k).toPrev).sample(x, y, dx, dy); x += dx; y += dy; }
          sampleU8(g, w, h, x, y, &got[side][size_t(p) * 3]);
          // How well the picture around this spot agrees tells how far to trust it.
          float miss = 0, cnt = 0; int X = fill[size_t(p)] % w, Y = fill[size_t(p)] / w;
          for (int j = -9; j <= 9; j += 3) for (int i = -9; i <= 9; i += 3) {
            int qx = X + i, qy = Y + j; if (qx < 0 || qy < 0 || qx >= w || qy >= h || mask[size_t(qy) * w + qx] != kKeep) continue;
            float s[3]; sampleU8(g, w, h, x + float(i), y + float(j), s); miss += std::fabs(s[0] - f.px[(size_t(qy) * w + qx) * 3]); cnt++;
          }
          off[side][size_t(p)] = (cnt > 0 ? miss / cnt : 20.f) + 1.f;
        }
      });
    }
    for (size_t p = 0; p < n; p++) {
      float a = ends[0] < 0 ? 0 : 1.f / (off[0][p] * off[0][p] * float(t - ends[0])), b = ends[1] < 0 ? 0 : 1.f / (off[1][p] * off[1][p] * float(ends[1] - t));
      for (int c = 0; c < 3; c++) out[size_t(fill[p]) * 3 + c] = toU8(((a > 0 ? a * got[0][p * 3 + c] : 0) + (b > 0 ? b * got[1][p * 3 + c] : 0)) / (a + b));
    }
    return true;
  }

  // With a filled-in picture at hand, pixels found in other frames are used only where they can be trusted.
  void renderGuided(int t, const std::vector<uint8_t>& guess, uint8_t* dst) {
    Frame& f = frame(t);
    size_t n = fill.size();
    std::vector<Src> src(n), found(n);
    std::vector<uint8_t> sure(size_t(w) * h, 0);
    spread(0, int(n), [&](int a, int b) {
      for (int p = a; p < b; p++) {
        int i = fill[size_t(p)], x = i % w, y = i / w;
        Src s1, s2; int n1 = 0, n2 = 0;
        bool h1 = trace(t, x, y, 1, s1, n1), h2 = trace(t, x, y, -1, s2, n2);
        if (!h1 && !h2) continue;
        float c1[3], c2[3]; const uint8_t* g = &guess[size_t(i) * 3];
        if (h1) sampleU8(s1.img, w, h, s1.x, s1.y, c1);
        if (h2) sampleU8(s2.img, w, h, s2.x, s2.y, c2);
        auto gap = [](const float* u, const float* v) { return std::fabs(u[0] - v[0]) + 0.7f * (std::fabs(u[1] - v[1]) + std::fabs(u[2] - v[2])); };
        float gf[3] = {float(g[0]), float(g[1]), float(g[2])};
        Src best = h1 && (!h2 || n1 <= n2) ? s1 : s2; const float* cb = h1 && (!h2 || n1 <= n2) ? c1 : c2;
        bool agree = h1 && h2 && gap(c1, c2) < 18.f, near = gap(cb, gf) < 24.f;
        if ((agree && gap(cb, gf) < 70.f) || (near && std::min(h1 ? n1 : 999, h2 ? n2 : 999) < 20)) { found[size_t(p)] = best; sure[size_t(i)] = 1; }
      }
    });
    size_t used = 0;
    for (size_t p = 0; p < n; p++) {
      int i = fill[p], x = i % w, y = i / w, votes = 0, all = 0;
      for (int j = -2; j <= 2; j++) for (int k = -2; k <= 2; k++) {
        int X = x + k, Y = y + j; if (X < 0 || Y < 0 || X >= w || Y >= h) continue; size_t q = size_t(Y) * w + X;
        if (slot[q] >= 0) { all++; votes += sure[q]; }
      }
      if (sure[size_t(i)] && votes * 3 >= all * 2) { src[p] = found[p]; used++; }
      else src[p] = {guess.data(), float(x), float(y), -1};
    }
    revealedSum += double(used) / double(n); activeFrames++;
    std::vector<float> out(n * 3);
    for (size_t p = 0; p < n; p++) sampleU8(src[p].img, w, h, src[p].x, src[p].y, &out[p * 3]);
    if (used) blend(f, src, out);
    if (!lastOut.empty() && !f.toPrev.cut) {
      // Leans on the frame before wherever that still fits, which keeps the fill from shimmering.
      std::vector<float> old(n * 3), miss(size_t(w) * h, -1);
      spread(0, int(n), [&](int a, int b) {
        for (int p = a; p < b; p++) {
          int x = fill[size_t(p)] % w, y = fill[size_t(p)] / w; float dx, dy; f.toPrev.sample(float(x), float(y), dx, dy);
          sampleU8(lastOut.data(), w, h, float(x) + dx, float(y) + dy, &old[size_t(p) * 3]);
          float e = 0; for (int c = 0; c < 3; c++) e += std::fabs(old[size_t(p) * 3 + c] - out[size_t(p) * 3 + c]);
          miss[size_t(fill[size_t(p)])] = e;
        }
      });
      spread(0, int(n), [&](int a, int b) {
        for (int p = a; p < b; p++) {
          int x = fill[size_t(p)] % w, y = fill[size_t(p)] / w; float e = 0, cnt = 0;
          for (int j = -3; j <= 3; j++) for (int k = -3; k <= 3; k++) { int X = x + k, Y = y + j; if (X < 0 || Y < 0 || X >= w || Y >= h) continue; float m = miss[size_t(Y) * w + X]; if (m >= 0) { e += m; cnt++; } }
          e /= cnt * 7.f; float k = 0.7f * std::exp(-e * e);
          for (int c = 0; c < 3; c++) out[size_t(p) * 3 + c] += k * (old[size_t(p) * 3 + c] - out[size_t(p) * 3 + c]);
        }
      });
    }
    store(f, out, dst);
  }

  void render(int t, uint8_t* dst) {
    Frame& f = frame(t);
    std::memcpy(dst, f.raw.data(), f.raw.size());
    if (guided && f.active && !fill.empty()) {
      std::vector<uint8_t> g;
      if (guessFor(t, g)) { renderGuided(t, g, dst); return; }
    }
    if (t > 0 && t > viewFirst) advanceMap(f.toPrev);
    if (!f.active || fill.empty()) { lastOut.clear(); return; }

    size_t n = fill.size();
    std::vector<Src> src(n), alt(n);
    std::vector<uint8_t> state(n, 0);  // 1 = recovered, 2 = carried synthesis
    std::vector<float> mix(n, 0);
    spread(0, int(n), [&](int a, int b) {
      for (int p = a; p < b; p++) {
        int x = fill[size_t(p)] % w, y = fill[size_t(p)] / w;
        Src s1, s2; int n1 = 0, n2 = 0;
        bool h1 = trace(t, x, y, 1, s1, n1), h2 = trace(t, x, y, -1, s2, n2);
        if (h1 && (!h2 || n1 <= n2)) { src[size_t(p)] = s1; state[size_t(p)] = 1; if (h2) { alt[size_t(p)] = s2; } }
        else if (h2) { src[size_t(p)] = s2; state[size_t(p)] = 1; if (h1) alt[size_t(p)] = s1; }
        if (h1 && h2) {
          float a1 = 1.f / float(n1 * n1), a2 = 1.f / float(n2 * n2);
          mix[size_t(p)] = std::min(a1, a2) / (a1 + a2);
        }
      }
    });
    size_t recovered = 0;
    for (uint8_t s : state) recovered += s == 1;
    revealedSum += double(recovered) / double(n); activeFrames++;

    // Reuse earlier synthesis where it still applies, and make more where it does not.
    auto useAnchor = [&] {
      size_t missing = 0;
      for (size_t p = 0; p < n; p++) {
        if (state[p] == 1) continue;
        state[p] = 0;
        if (haveAnchor) {
          float x = mapX[size_t(fill[p])], y = mapY[size_t(fill[p])];
          if (x == x && y == y) { src[p] = {anchorPx.data(), x, y, -1}; state[p] = 2; continue; }
        }
        missing++;
      }
      return missing;
    };
    size_t missing = useAnchor();
    bool refresh = false;
    if (missing == 0 && haveAnchor && recovered < n && anchorAge >= 12) {
      float m = mismatch(f, src);
      if (m > 10.f && m > 2.2f * anchorMismatch + 3.f) refresh = true;
    }
    if (missing > 0 || refresh) {
      std::vector<uint8_t> hole(size_t(w) * h, 0), banned(size_t(w) * h, 0);
      Image3 img; img.reset(w, h);
      for (size_t i = 0; i < size_t(w) * h; i++) {
        for (int c = 0; c < 3; c++) img.v[i * 3 + c] = f.px[i * 3 + c];
        banned[i] = mask[i] == kAvoid;
      }
      for (size_t p = 0; p < n; p++) {
        size_t i = size_t(fill[p]);
        if (state[p] == 0 || (refresh && state[p] == 2)) { hole[i] = banned[i] = 1; continue; }
        sampleU8(src[p].img, w, h, src[p].x, src[p].y, &img.v[i * 3]);
        if (state[p] == 2) banned[i] = 1;  // do not copy copies
      }
      synthesise(img, hole, banned);
      std::vector<uint8_t> px(size_t(w) * h * 3);
      for (size_t i = 0; i < px.size(); i++) px[i] = toU8(img.v[i]);
      setAnchor(px);
      useAnchor();
      anchorMismatch = mismatch(f, src);
      if (refresh) fade = 8;
    }

    std::vector<float> out(n * 3);
    for (size_t p = 0; p < n; p++) sampleU8(src[p].img, w, h, src[p].x, src[p].y, &out[p * 3]);
    blend(f, src, out);
    if (recovered) {  // average both directions where they agree, which also lowers noise
      std::vector<float> out2(n * 3);
      std::vector<Src> s2 = src;
      size_t both = 0;
      for (size_t p = 0; p < n; p++) if (alt[p].img) { s2[p] = alt[p]; both++; }
      if (both > n / 50) {
        for (size_t p = 0; p < n; p++) sampleU8(s2[p].img, w, h, s2[p].x, s2[p].y, &out2[p * 3]);
        blend(f, s2, out2);
        for (size_t p = 0; p < n; p++) if (alt[p].img) {
          float e = std::fabs(out[p * 3] - out2[p * 3]);
          float k = mix[p] * clampf(1.f - (e - 6.f) / 12.f, 0, 1);
          for (int c = 0; c < 3; c++) out[p * 3 + c] += k * (out2[p * 3 + c] - out[p * 3 + c]);
        }
      }
    }
    if (fade > 0 && !lastOut.empty() && !f.toPrev.cut) {  // ease a refreshed fill in
      float k = float(fade) / 9.f;
      for (size_t p = 0; p < n; p++) if (state[p] == 2) {
        int x = fill[p] % w, y = fill[p] / w; float dx, dy, s[3];
        f.toPrev.sample(float(x), float(y), dx, dy);
        sampleU8(lastOut.data(), w, h, x + dx, y + dy, s);
        for (int c = 0; c < 3; c++) out[p * 3 + c] += k * (s[c] - out[p * 3 + c]);
      }
      fade--;
    }

    store(f, out, dst);
  }

  bool pop(uint8_t* dst) {
    int t = nextOut;
    {
      std::unique_lock<std::mutex> l(lock);
      if (t >= pushed || (!finished && pushed - t <= window)) return false;
      viewFirst = first; viewLast = std::min(pushed - 1, t + window);
      view.assign(frames.begin(), frames.begin() + (viewLast - viewFirst + 1));
      // The nearest picture from here on is the one that will be used.
      for (int k = t; k <= std::min(viewLast, t + 12); k++) {
        Frame& f = frame(k);
        if (f.state == 1) made.wait(l, [&] { return f.state != 1; });
        if (f.state == 2 || (k < viewLast && f.toNext.cut)) break;
      }
    }
    render(t, dst);
    view.clear();
    std::lock_guard<std::mutex> l(lock);
    nextOut++;
    while (first < nextOut - window && int(frames.size()) > 1) { frames.pop_front(); first++; }
    return true;
  }
};

Engine::Engine(int width, int height, const uint8_t* mask, int window) : impl_(new Impl(width, height, mask, window)) {}
Engine::~Engine() = default;
void Engine::setGuesser(Guesser guesser, int workers, int every) { impl_->setGuesser(std::move(guesser), workers, every); }
void Engine::push(const uint8_t* i420, bool active) { impl_->push(i420, active); }
void Engine::finish() { impl_->finish(); }
bool Engine::pop(uint8_t* i420) { return impl_->pop(i420); }
Stats Engine::stats() const {
  Stats s = impl_->st;
  s.guesses = impl_->keys;
  s.revealed = impl_->activeFrames ? float(impl_->revealedSum / impl_->activeFrames) : 0.f;
  return s;
}

void fillImage(uint8_t* rgba, int width, int height, int stride, const uint8_t* mask) {
  Image3 img; img.reset(width, height);
  std::vector<uint8_t> hole(size_t(width) * height, 0), banned(size_t(width) * height, 0);
  bool any = false;
  for (int y = 0; y < height; y++) for (int x = 0; x < width; x++) {
    size_t i = size_t(y) * width + x;
    const uint8_t* p = rgba + size_t(y) * stride + size_t(x) * 4;
    for (int c = 0; c < 3; c++) img.v[i * 3 + c] = p[c];
    hole[i] = mask[i] == kFill; banned[i] = mask[i] != kKeep; any |= hole[i] != 0;
  }
  if (!any) return;
  synthesise(img, hole, banned);
  for (int y = 0; y < height; y++) for (int x = 0; x < width; x++) {
    size_t i = size_t(y) * width + x;
    if (!hole[i]) continue;
    uint8_t* p = rgba + size_t(y) * stride + size_t(x) * 4;
    for (int c = 0; c < 3; c++) p[c] = toU8(img.v[i * 3 + c]);
  }
}

void refill(const uint8_t* yuv, int w, int h, const uint8_t* hole, uint8_t* out, int from) {
  size_t n = size_t(w) * h;
  Image3 img; img.reset(w, h);
  std::vector<uint8_t> need(n), banned(n);
  const uint8_t* start = from >= 0 ? out : yuv;
  for (size_t i = 0; i < n; i++) { need[i] = hole[i] == kFill || hole[i] == 1; banned[i] = need[i] || hole[i] == kAvoid; for (int c = 0; c < 3; c++) img.v[i * 3 + c] = need[i] ? start[i * 3 + c] : yuv[i * 3 + c]; }
  synthesise(img, need, banned, from);
  for (size_t i = 0; i < n; i++) for (int c = 0; c < 3; c++) out[i * 3 + c] = need[i] ? toU8(img.v[i * 3 + c]) : yuv[i * 3 + c];
}


}  // namespace regionfill
