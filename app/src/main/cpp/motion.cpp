#include "motion.h"

#include <algorithm>
#include <cmath>
#include <cstring>
#include <functional>
#include <thread>

namespace motion {
namespace {

void parallelFor(int begin, int end, const std::function<void(int, int)>& body) {
  int n = std::min<int>(std::max(1u, std::min(8u, std::thread::hardware_concurrency())), end - begin);
  if (n <= 1) { body(begin, end); return; }
  std::vector<std::thread> pool;
  int step = (end - begin + n - 1) / n;
  for (int i = 0; i < n; i++) {
    int a = begin + i * step, b = std::min(end, a + step);
    if (a < b) pool.emplace_back(body, a, b);
  }
  for (auto& t : pool) t.join();
}

inline float clampf(float v, float a, float b) { return v < a ? a : v > b ? b : v; }

Gray half(const Gray& s) {
  Gray d;
  d.w = std::max(1, s.w / 2);
  d.h = std::max(1, s.h / 2);
  d.px.resize(size_t(d.w) * d.h);
  auto p = [&](int x, int y) { return s.px[size_t(std::clamp(y, 0, s.h - 1)) * s.w + std::clamp(x, 0, s.w - 1)]; };
  for (int y = 0; y < d.h; y++) for (int x = 0; x < d.w; x++) {
    int a = x * 2, b = y * 2;
    // A 4x4 tent keeps detail from aliasing into false movement.
    float v = 0;
    static const float k[4] = {0.125f, 0.375f, 0.375f, 0.125f};
    for (int j = 0; j < 4; j++) for (int i = 0; i < 4; i++) v += k[i] * k[j] * p(a + i - 1, b + j - 1);
    d.px[size_t(y) * d.w + x] = v;
  }
  return d;
}

struct Point { float x, y; };

// Corners, spread evenly: the strongest one in each cell.
std::vector<Point> corners(const Gray& g, int cells, float x0, float y0, float x1, float y1) {
  std::vector<Point> out;
  float cw = (x1 - x0) / cells, ch = (y1 - y0) / cells;
  if (cw < 2 || ch < 2) return out;
  for (int cy = 0; cy < cells; cy++) for (int cx = 0; cx < cells; cx++) {
    float best = 0;
    Point at{0, 0};
    int ax = std::max(5, int(x0 + cx * cw)), bx = std::min(g.w - 6, int(x0 + (cx + 1) * cw));
    int ay = std::max(5, int(y0 + cy * ch)), by = std::min(g.h - 6, int(y0 + (cy + 1) * ch));
    for (int y = ay; y < by; y += 2) for (int x = ax; x < bx; x += 2) {
      float xx = 0, yy = 0, xy = 0;
      for (int j = -2; j <= 2; j++) for (int i = -2; i <= 2; i++) {
        const float* p = &g.px[size_t(y + j) * g.w + x + i];
        float gx = p[1] - p[-1], gy = p[g.w] - p[-g.w];
        xx += gx * gx; yy += gy * gy; xy += gx * gy;
      }
      float t = (xx + yy) * 0.5f, d = std::sqrt(std::max(0.f, (xx - yy) * (xx - yy) * 0.25f + xy * xy));
      if (t - d > best) { best = t - d; at = {float(x), float(y)}; }
    }
    if (best > 60) out.push_back(at);
  }
  return out;
}

// Lucas-Kanade from coarse to fine. False when the patch has no texture or runs off the picture.
bool track(const Pyramid& a, const Pyramid& b, Point p, Point& q, int r = 4) {
  float fx = q.x - p.x, fy = q.y - p.y;
  int top = int(a.level.size()) - 1;
  float s = 1.f / float(1 << top);
  fx *= s; fy *= s;
  for (int l = top; l >= 0; l--) {
    const Gray &A = a.level[size_t(l)], &B = b.level[size_t(l)];
    float k = 1.f / float(1 << l), x = p.x * k, y = p.y * k;
    float gx[121], gy[121], v[121];
    float xx = 0, yy = 0, xy = 0;
    int n = 0;
    for (int j = -r; j <= r; j++) for (int i = -r; i <= r; i++, n++) {
      v[n] = A.at(x + i, y + j);
      gx[n] = (A.at(x + i + 1, y + j) - A.at(x + i - 1, y + j)) * 0.5f;
      gy[n] = (A.at(x + i, y + j + 1) - A.at(x + i, y + j - 1)) * 0.5f;
      xx += gx[n] * gx[n]; yy += gy[n] * gy[n]; xy += gx[n] * gy[n];
    }
    float det = xx * yy - xy * xy;
    if (det < 1e-2f * n) { if (l == 0) return false; fx *= 2; fy *= 2; continue; }
    for (int it = 0; it < 12; it++) {
      float ex = 0, ey = 0;
      n = 0;
      for (int j = -r; j <= r; j++) for (int i = -r; i <= r; i++, n++) {
        float d = B.at(x + fx + i, y + fy + j) - v[n];
        ex += d * gx[n]; ey += d * gy[n];
      }
      float ux = (yy * ex - xy * ey) / det, uy = (xx * ey - xy * ex) / det;
      ux = clampf(ux, -2, 2); uy = clampf(uy, -2, 2);
      fx -= ux; fy -= uy;
      if (ux * ux + uy * uy < 4e-4f) break;
    }
    if (l) { fx *= 2; fy *= 2; }
  }
  q = {p.x + fx, p.y + fy};
  const Gray& g = b.level[0];
  return q.x > 1 && q.y > 1 && q.x < g.w - 2 && q.y < g.h - 2;
}

struct Match { Point a, b; };

std::vector<Match> matches(const Pyramid& a, const Pyramid& b, const std::vector<Point>& pts) {
  std::vector<Match> all(pts.size());
  std::vector<char> ok(pts.size(), 0);
  parallelFor(0, int(pts.size()), [&](int from, int to) {
    for (int i = from; i < to; i++) {
      Point p = pts[size_t(i)], q = p;
      if (!track(a, b, p, q)) continue;
      Point back = p;  // tracked back again, a good point returns to where it started
      if (!track(b, a, q, back)) continue;
      if (std::hypot(back.x - p.x, back.y - p.y) > 0.6f) continue;
      all[size_t(i)] = {p, q};
      ok[size_t(i)] = 1;
    }
  });
  std::vector<Match> out;
  for (size_t i = 0; i < all.size(); i++) if (ok[i]) out.push_back(all[i]);
  return out;
}

// b = [c -s; s c] a + (tx, ty)
struct Sim { float c = 1, s = 0, tx = 0, ty = 0; };

bool fit(const std::vector<Match>& m, const std::vector<int>& use, Sim& o) {
  double ax = 0, ay = 0, bx = 0, by = 0;
  size_t n = use.size();
  if (n < 2) return false;
  for (int i : use) { ax += m[size_t(i)].a.x; ay += m[size_t(i)].a.y; bx += m[size_t(i)].b.x; by += m[size_t(i)].b.y; }
  ax /= n; ay /= n; bx /= n; by /= n;
  double d = 0, c = 0, s = 0;
  for (int i : use) {
    double x = m[size_t(i)].a.x - ax, y = m[size_t(i)].a.y - ay, u = m[size_t(i)].b.x - bx, v = m[size_t(i)].b.y - by;
    d += x * x + y * y; c += x * u + y * v; s += x * v - y * u;
  }
  if (d < 1e-6) return false;
  o.c = float(c / d); o.s = float(s / d);
  o.tx = float(bx - o.c * ax + o.s * ay);
  o.ty = float(by - o.s * ax - o.c * ay);
  return true;
}

// Finds the movement most points agree on, so that people walking through don't count.
int consensus(const std::vector<Match>& m, Sim& best, float limit) {
  int n = int(m.size());
  if (n < 4) return 0;
  uint32_t seed = 12345;
  auto rnd = [&]() { seed = seed * 1664525u + 1013904223u; return int((seed >> 8) % uint32_t(n)); };
  auto inliers = [&](const Sim& s, std::vector<int>& in) {
    in.clear();
    for (int i = 0; i < n; i++) {
      const Match& k = m[size_t(i)];
      float x = s.c * k.a.x - s.s * k.a.y + s.tx - k.b.x, y = s.s * k.a.x + s.c * k.a.y + s.ty - k.b.y;
      if (x * x + y * y < limit * limit) in.push_back(i);
    }
  };
  std::vector<int> in, top;
  for (int it = 0; it < 120; it++) {
    int i = rnd(), j = rnd();
    if (i == j || std::hypot(m[size_t(i)].a.x - m[size_t(j)].a.x, m[size_t(i)].a.y - m[size_t(j)].a.y) < 12) continue;
    Sim s;
    if (!fit(m, {i, j}, s)) continue;
    inliers(s, in);
    if (in.size() > top.size()) { top = in; best = s; }
  }
  for (int it = 0; it < 3 && top.size() >= 4; it++) {
    Sim s;
    if (!fit(m, top, s)) break;
    inliers(s, in);
    if (in.size() < top.size() * 9 / 10) break;
    best = s;
    top = in;
  }
  return int(top.size());
}

inline float cubic(const uint8_t* p, int w, int h, float x, float y) {
  int ix = int(std::floor(x)), iy = int(std::floor(y));
  float fx = x - ix, fy = y - iy;
  auto weights = [](float t, float* o) {
    float t2 = t * t, t3 = t2 * t;
    o[0] = -0.5f * t3 + t2 - 0.5f * t; o[1] = 1.5f * t3 - 2.5f * t2 + 1; o[2] = -1.5f * t3 + 2 * t2 + 0.5f * t; o[3] = 0.5f * t3 - 0.5f * t2;
  };
  float a[4], b[4], v = 0;
  weights(fx, a); weights(fy, b);
  if (ix >= 1 && iy >= 1 && ix < w - 2 && iy < h - 2) {
    const uint8_t* q = p + size_t(iy - 1) * w + ix - 1;
    for (int j = 0; j < 4; j++, q += w) v += b[j] * (a[0] * q[0] + a[1] * q[1] + a[2] * q[2] + a[3] * q[3]);
  } else {
    for (int j = 0; j < 4; j++) {
      const uint8_t* q = p + size_t(std::clamp(iy + j - 1, 0, h - 1)) * w;
      for (int i = 0; i < 4; i++) v += b[j] * a[i] * q[std::clamp(ix + i - 1, 0, w - 1)];
    }
  }
  return v;
}

inline float linear(const uint8_t* p, int w, int h, float x, float y) {
  x = clampf(x, 0, float(w - 1)); y = clampf(y, 0, float(h - 1));
  int ix = std::min(int(x), std::max(0, w - 2)), iy = std::min(int(y), std::max(0, h - 2));
  float fx = x - ix, fy = y - iy;
  const uint8_t* q = p + size_t(iy) * w + ix;
  int sx = w > 1 ? 1 : 0, sy = h > 1 ? w : 0;
  return (q[0] * (1 - fx) + q[sx] * fx) * (1 - fy) + (q[sy] * (1 - fx) + q[sy + sx] * fx) * fy;
}

inline uint8_t byte(float v) { return uint8_t(clampf(v + 0.5f, 0, 255)); }

}  // namespace

float Gray::at(float x, float y) const {
  x = clampf(x, 0, float(w - 1)); y = clampf(y, 0, float(h - 1));
  int ix = std::min(int(x), std::max(0, w - 2)), iy = std::min(int(y), std::max(0, h - 2));
  float fx = x - ix, fy = y - iy;
  const float* q = &px[size_t(iy) * w + ix];
  return (q[0] * (1 - fx) + q[1] * fx) * (1 - fy) + (q[w] * (1 - fx) + q[w + 1] * fx) * fy;
}

Pyramid shrink(const uint8_t* src, int w, int h, int longSide) {
  Gray g;
  float k = std::max(1.f, float(std::max(w, h)) / longSide);
  g.w = std::max(8, int(w / k));
  g.h = std::max(8, int(h / k));
  g.px.resize(size_t(g.w) * g.h);
  parallelFor(0, g.h, [&](int from, int to) {
    for (int y = from; y < to; y++) {
      int y0 = int(int64_t(y) * h / g.h), y1 = std::max(y0 + 1, int(int64_t(y + 1) * h / g.h));
      for (int x = 0; x < g.w; x++) {
        int x0 = int(int64_t(x) * w / g.w), x1 = std::max(x0 + 1, int(int64_t(x + 1) * w / g.w));
        int sum = 0;
        for (int j = y0; j < y1; j++) for (int i = x0; i < x1; i++) sum += src[size_t(j) * w + i];
        g.px[size_t(y) * g.w + x] = float(sum) / float((y1 - y0) * (x1 - x0));
      }
    }
  });
  Pyramid p;
  p.level.push_back(std::move(g));
  while (std::min(p.level.back().w, p.level.back().h) > 40 && p.level.size() < 5) p.level.push_back(half(p.level.back()));
  return p;
}

float estimate(const Pyramid& a, const Pyramid& b, Similarity& out) {
  const Gray& g = a.level[0];
  auto m = matches(a, b, corners(g, 14, 0, 0, float(g.w), float(g.h)));
  out = Similarity();
  Sim s;
  int n = consensus(m, s, 1.2f);
  if (n < 12 || n < int(m.size()) * 3 / 10) return 0;  // a cut, or nothing to hold on to
  float cx = g.w * 0.5f, cy = g.h * 0.5f;
  out.dx = (s.c * cx - s.s * cy + s.tx - cx) / g.w;
  out.dy = (s.s * cx + s.c * cy + s.ty - cy) / g.w;
  out.angle = std::atan2(s.s, s.c);
  out.logScale = std::log(std::max(0.2f, std::hypot(s.c, s.s)));
  return float(n) / float(m.size());
}

// ---- Steadying ------------------------------------------------------------------------------

// Minimises the size of the first, second and third differences, which gives a path made of
// still, gliding and easing stretches (Grundmann et al., 2011), solved here by splitting (ADMM).
std::vector<float> steady(const std::vector<float>& c, float bound) {
  int n = int(c.size());
  if (n < 5) return c;
  const double w[3] = {10, 1, 100};
  const double rho = 60 / std::max(1e-6f, bound) * 0.12;
  static const double d1[] = {-1, 1}, d2[] = {1, -2, 1}, d3[] = {-1, 3, -3, 1};
  const double* d[3] = {d1, d2, d3};
  // Normal matrix, four diagonals, factorised once.
  std::vector<double> L(size_t(n) * 4, 0.0);
  auto A = [&](int i, int k) -> double& { return L[size_t(i) * 4 + size_t(k)]; };  // A(i, i-k)
  for (int i = 0; i < n; i++) A(i, 0) = 1;
  for (int t = 0; t < 3; t++) for (int r = 0; r + t + 1 < n; r++)
    for (int i = 0; i <= t + 1; i++) for (int j = 0; j <= i; j++) A(r + i, i - j) += d[t][i] * d[t][j];
  for (int i = 0; i < n; i++) for (int k = std::min(3, i); k >= 0; k--) {
    int j = i - k;
    double s = A(i, k);
    for (int m = std::max(0, i - 3); m < j; m++) if (j - m <= 3) s -= A(i, i - m) * A(j, j - m);
    A(i, k) = k == 0 ? std::sqrt(std::max(1e-12, s)) : s / A(j, 0);
  }
  std::vector<double> p(c.begin(), c.end()), z0 = p, u0(size_t(n), 0.0), rhs(static_cast<size_t>(n));
  std::vector<double> z[3], u[3];
  auto diff = [&](int t, int r) { double s = 0; for (int i = 0; i <= t + 1; i++) s += d[t][i] * p[size_t(r + i)]; return s; };
  for (int t = 0; t < 3; t++) {
    z[t].assign(size_t(std::max(0, n - t - 1)), 0.0);
    u[t] = z[t];
  }
  for (int it = 0; it < 600; it++) {
    for (int i = 0; i < n; i++) rhs[size_t(i)] = z0[size_t(i)] - u0[size_t(i)];
    for (int t = 0; t < 3; t++) for (int r = 0; r < int(z[t].size()); r++) {
      double v = z[t][size_t(r)] - u[t][size_t(r)];
      for (int i = 0; i <= t + 1; i++) rhs[size_t(r + i)] += d[t][i] * v;
    }
    for (int i = 0; i < n; i++) { double s = rhs[size_t(i)]; for (int k = 1; k <= std::min(3, i); k++) s -= A(i, k) * rhs[size_t(i - k)]; rhs[size_t(i)] = s / A(i, 0); }
    for (int i = n - 1; i >= 0; i--) { double s = rhs[size_t(i)]; for (int k = 1; k <= std::min(3, n - 1 - i); k++) s -= A(i + k, k) * rhs[size_t(i + k)]; rhs[size_t(i)] = s / A(i, 0); }
    p = rhs;
    for (int i = 0; i < n; i++) {
      double v = p[size_t(i)] + u0[size_t(i)];
      z0[size_t(i)] = std::clamp(v, double(c[size_t(i)]) - bound, double(c[size_t(i)]) + bound);
      u0[size_t(i)] = v - z0[size_t(i)];
    }
    for (int t = 0; t < 3; t++) for (int r = 0; r < int(z[t].size()); r++) {
      double v = diff(t, r) + u[t][size_t(r)], k = w[t] / rho;
      z[t][size_t(r)] = v > k ? v - k : v < -k ? v + k : 0;
      u[t][size_t(r)] = v - z[t][size_t(r)];
    }
  }
  std::vector<float> out(static_cast<size_t>(n));
  for (int i = 0; i < n; i++) out[size_t(i)] = float(std::clamp(p[size_t(i)], double(c[size_t(i)]) - bound, double(c[size_t(i)]) + bound));
  return out;
}

Stabiliser::Stabiliser(int w, int h) : w_(w), h_(h) {}

void Stabiliser::add(const uint8_t* i420) {
  Pyramid now = shrink(i420, w_, h_, 480);
  Similarity at = path_.empty() ? Similarity() : path_.back();
  if (!path_.empty()) {
    Similarity m;
    if (estimate(last_, now, m) > 0) { at.dx += m.dx; at.dy += m.dy; at.angle += m.angle; at.logScale += m.logScale; }
  }
  path_.push_back(at);
  last_ = std::move(now);
}

void Stabiliser::solve(float budget) {
  size_t n = path_.size();
  smooth_ = path_;
  std::vector<float> t(n);
  auto run = [&](float Similarity::*field, float bound) {
    for (size_t i = 0; i < n; i++) t[i] = path_[i].*field;
    auto s = steady(t, bound);
    for (size_t i = 0; i < n; i++) smooth_[i].*field = s[i];
  };
  run(&Similarity::dx, budget);
  run(&Similarity::dy, budget);
  run(&Similarity::angle, budget * 0.5f);
  run(&Similarity::logScale, budget * 0.5f);
  // The smallest zoom that keeps every frame's edges out of sight.
  float need = 1, hh = 0.5f * h_ / w_;
  for (size_t i = 0; i < n; i++) {
    float a = smooth_[i].angle - path_[i].angle, k = std::exp(smooth_[i].logScale - path_[i].logScale);
    float dx = smooth_[i].dx - path_[i].dx, dy = smooth_[i].dy - path_[i].dy, c = std::cos(a), s = std::sin(a);
    // Corners of the output, taken back into the source, must stay inside it.
    for (int j = 0; j < 4; j++) {
      float x = j & 1 ? 0.5f : -0.5f, y = j & 2 ? hh : -hh;
      // source = R'((p / zoom) - d) / k; solve for the zoom that touches each edge.
      float px = (c * x + s * y) / k, py = (-s * x + c * y) / k, ox = (c * dx + s * dy) / k, oy = (-s * dx + c * dy) / k;
      float roomX = 0.5f - (px > 0 ? -ox : ox), roomY = hh - (py > 0 ? -oy : oy);
      need = std::max(need, std::fabs(px) / std::max(0.05f, roomX));
      need = std::max(need, std::fabs(py) / std::max(0.05f * hh, roomY));
    }
  }
  zoom_ = std::min(need * 1.002f, 1.8f);
}

float Stabiliser::shake() const {
  double s = 0;
  for (size_t i = 2; i < path_.size(); i++)
    s += std::hypot(path_[i].dx - 2 * path_[i - 1].dx + path_[i - 2].dx, path_[i].dy - 2 * path_[i - 1].dy + path_[i - 2].dy);
  return path_.size() < 3 ? 0 : float(s / double(path_.size() - 2));
}

void Stabiliser::warp(int index, const uint8_t* in, uint8_t* out) const {
  size_t i = size_t(std::clamp(index, 0, frames() - 1));
  float a = smooth_[i].angle - path_[i].angle, k = std::exp(smooth_[i].logScale - path_[i].logScale);
  float dx = (smooth_[i].dx - path_[i].dx) * w_, dy = (smooth_[i].dy - path_[i].dy) * w_;
  float c = std::cos(a) / k, s = std::sin(a) / k;
  auto plane = [&](const uint8_t* src, uint8_t* dst, int w, int h, float unit, bool fine) {
    float cx = (w - 1) * 0.5f, cy = (h - 1) * 0.5f;
    parallelFor(0, h, [&](int from, int to) {
      for (int y = from; y < to; y++) for (int x = 0; x < w; x++) {
        float px = (x - cx) / zoom_ - dx * unit, py = (y - cy) / zoom_ - dy * unit;
        float sx = c * px + s * py + cx, sy = -s * px + c * py + cy;
        dst[size_t(y) * w + x] = byte(fine ? cubic(src, w, h, sx, sy) : linear(src, w, h, sx, sy));
      }
    });
  };
  size_t y = size_t(w_) * h_, q = size_t(w_ / 2) * (h_ / 2);
  plane(in, out, w_, h_, 1, true);
  plane(in + y, out + y, w_ / 2, h_ / 2, 0.5f, false);
  plane(in + y + q, out + y + q, w_ / 2, h_ / 2, 0.5f, false);
}

// ---- Following ------------------------------------------------------------------------------

static const int kPatch = 28;

Follower::Follower(const uint8_t* i420, int w, int h, Box box) : w_(w), h_(h), last_(shrink(i420, w, h, 640)), box_(box) {
  first_ = recent_ = cut(last_.level[0], box);
}

Follower::Patch Follower::cut(const Gray& g, Box b) const {
  Patch p;
  p.px.resize(kPatch * kPatch);
  float x0 = (b.cx - b.w / 2) * g.w, y0 = (b.cy - b.h / 2) * g.h, sx = b.w * g.w / kPatch, sy = b.h * g.h / kPatch;
  float mean = 0;
  for (int y = 0; y < kPatch; y++) for (int x = 0; x < kPatch; x++) {
    // Four samples per cell, so large boxes don't flicker.
    float v = 0;
    for (int k = 0; k < 4; k++) v += g.at(x0 + (x + 0.25f + 0.5f * (k & 1)) * sx, y0 + (y + 0.25f + 0.5f * (k >> 1)) * sy);
    mean += p.px[size_t(y) * kPatch + x] = v / 4;
  }
  mean /= kPatch * kPatch;
  float n = 0;
  for (float& v : p.px) { v -= mean; n += v * v; }
  n = 1 / std::sqrt(std::max(n, 1.f));
  for (float& v : p.px) v *= n;
  return p;
}

float Follower::likeness(const Patch& a, const Patch& b) {
  float s = 0;
  for (size_t i = 0; i < a.px.size(); i++) s += a.px[i] * b.px[i];
  return s;
}

float Follower::next(const uint8_t* i420, Box& out) {
  Pyramid now = shrink(i420, w_, h_, 640);
  const Gray& g = last_.level[0];
  const Gray& n = now.level[0];
  Box guess = box_;
  auto score = [&](Box b) { Patch p = cut(n, b); return std::max(likeness(p, first_), 0.92f * likeness(p, recent_)); };
  float sure = 0;
  if (lost_ == 0) {
    float x0 = (box_.cx - box_.w * 0.45f) * g.w, y0 = (box_.cy - box_.h * 0.45f) * g.h;
    auto m = matches(last_, now, corners(g, 9, x0, y0, x0 + box_.w * 0.9f * g.w, y0 + box_.h * 0.9f * g.h));
    Sim s;
    int in = consensus(m, s, 1.5f);
    if (in >= 5) {
      float k = clampf(std::hypot(s.c, s.s), 0.92f, 1.08f), x = box_.cx * g.w, y = box_.cy * g.h;
      guess = {(s.c * x - s.s * y + s.tx) / g.w, (s.s * x + s.c * y + s.ty) / g.h, clampf(box_.w * k, 0.01f, 2), clampf(box_.h * k, 0.01f, 2)};
    } else if (m.size() >= 3) {
      std::vector<float> dx, dy;
      for (auto& q : m) { dx.push_back(q.b.x - q.a.x); dy.push_back(q.b.y - q.a.y); }
      std::nth_element(dx.begin(), dx.begin() + long(dx.size() / 2), dx.end());
      std::nth_element(dy.begin(), dy.begin() + long(dy.size() / 2), dy.end());
      guess.cx += dx[dx.size() / 2] / g.w;
      guess.cy += dy[dy.size() / 2] / g.h;
    }
    sure = score(guess);
  }
  if (sure < 0.72f) {
    // The points let go: compare the picture itself around the last place, wider the longer it's gone.
    float reach = std::min(3.f, 0.7f + 0.15f * lost_);
    Box best = guess;
    float top = sure;
    float stepX = std::max(1.f / g.w, box_.w / 9), stepY = std::max(1.f / g.h, box_.h / 9);
    for (float k : {1.f, 0.88f, 1.13f}) for (float oy = -reach * box_.h; oy <= reach * box_.h; oy += stepY) for (float ox = -reach * box_.w; ox <= reach * box_.w; ox += stepX) {
      Box b{box_.cx + ox, box_.cy + oy, box_.w * k, box_.h * k};
      if (b.cx < 0 || b.cy < 0 || b.cx > 1 || b.cy > 1) continue;
      float v = score(b) - 0.02f * (std::fabs(ox) / box_.w + std::fabs(oy) / box_.h);
      if (v > top) { top = v; best = b; }
    }
    for (int it = 0; it < 4; it++) {
      stepX *= 0.5f; stepY *= 0.5f;
      Box c = best;
      for (int j = -1; j <= 1; j++) for (int i = -1; i <= 1; i++) {
        Box b{c.cx + i * stepX, c.cy + j * stepY, c.w, c.h};
        float v = score(b);
        if (v > top) { top = v; best = b; }
      }
    }
    guess = best;
    sure = top;
  }
  if (sure > (lost_ ? 0.66f : 0.5f)) {
    box_ = guess;
    lost_ = 0;
    if (sure > 0.8f) {
      Patch p = cut(n, box_);
      for (size_t i = 0; i < p.px.size(); i++) recent_.px[i] = 0.9f * recent_.px[i] + 0.1f * p.px[i];
      float q = 0;
      for (float v : recent_.px) q += v * v;
      q = 1 / std::sqrt(std::max(q, 1e-6f));
      for (float& v : recent_.px) v *= q;
    }
  } else lost_++;
  last_ = std::move(now);
  out = box_;
  return clampf(sure, 0, 1);
}

// ---- In-between frames ----------------------------------------------------------------------

InBetween::InBetween(int w, int h) : w_(w), h_(h) {}

// Patches on a grid, matched from coarse to fine, each trying its neighbours' answers too.
InBetween::Flow InBetween::flow(const Pyramid& a, const Pyramid& b) const {
  Flow f;
  const int r = 4, step = 4;
  for (int l = int(a.level.size()) - 1; l >= 0; l--) {
    const Gray &A = a.level[size_t(l)], &B = b.level[size_t(l)];
    int gw = (A.w + step - 1) / step + 1, gh = (A.h + step - 1) / step + 1;
    Flow o;
    o.w = gw; o.h = gh;
    o.x.assign(size_t(gw) * gh, 0);
    o.y = o.x;
    if (f.w) for (int y = 0; y < gh; y++) for (int x = 0; x < gw; x++) {
      size_t s = size_t(std::min(f.h - 1, y / 2)) * f.w + std::min(f.w - 1, x / 2);
      o.x[size_t(y) * gw + x] = f.x[s] * 2;
      o.y[size_t(y) * gw + x] = f.y[s] * 2;
    }
    std::vector<float> cost(size_t(gw) * gh, 1e9f);
    auto error = [&](int x, int y, float fx, float fy) {
      float s = 0, m = 0;
      float d[25];
      int n = 0;
      for (int j = -r; j <= r; j += 2) for (int i = -r; i <= r; i += 2) { d[n] = B.at(x + i + fx, y + j + fy) - A.at(float(x + i), float(y + j)); m += d[n++]; }
      m /= n;
      for (int i = 0; i < n; i++) s += std::min(40.f, std::fabs(d[i] - m * 0.7f));  // brightness may change a little
      return s / n;
    };
    auto refine = [&](int x, int y, float& fx, float& fy) {
      float gx[81], gy[81], v[81], xx = 1, yy = 1, xy = 0;
      int n = 0;
      for (int j = -r; j <= r; j++) for (int i = -r; i <= r; i++, n++) {
        float X = float(x + i), Y = float(y + j);
        v[n] = A.at(X, Y);
        gx[n] = (A.at(X + 1, Y) - A.at(X - 1, Y)) * 0.5f;
        gy[n] = (A.at(X, Y + 1) - A.at(X, Y - 1)) * 0.5f;
        xx += gx[n] * gx[n]; yy += gy[n] * gy[n]; xy += gx[n] * gy[n];
      }
      float det = xx * yy - xy * xy;
      if (det < 40) return;
      float bx = fx, by = fy;
      for (int it = 0; it < 6; it++) {
        float ex = 0, ey = 0;
        n = 0;
        for (int j = -r; j <= r; j++) for (int i = -r; i <= r; i++, n++) {
          float d = clampf(B.at(x + i + fx, y + j + fy) - v[n], -30, 30);
          ex += d * gx[n]; ey += d * gy[n];
        }
        float ux = clampf((yy * ex - xy * ey) / det, -1.5f, 1.5f), uy = clampf((xx * ey - xy * ex) / det, -1.5f, 1.5f);
        fx -= ux; fy -= uy;
        if (ux * ux + uy * uy < 1e-3f) break;
      }
      if (std::hypot(fx - bx, fy - by) > 6) { fx = bx; fy = by; }
    };
    for (int pass = 0; pass < 2; pass++) {
      Flow prev = o;
      parallelFor(0, gh, [&](int from, int to) {
        for (int gy = from; gy < to; gy++) for (int gx = 0; gx < gw; gx++) {
          size_t at = size_t(gy) * gw + gx;
          int x = std::min(A.w - 1, gx * step), y = std::min(A.h - 1, gy * step);
          float bx = prev.x[at], by = prev.y[at], best = error(x, y, bx, by);
          static const int near[9][2] = {{-1, 0}, {1, 0}, {0, -1}, {0, 1}, {-1, -1}, {1, 1}, {-3, 0}, {3, 0}, {0, 0}};
          for (auto& d : near) {
            int nx = gx + d[0], ny = gy + d[1];
            float cx = 0, cy = 0;
            if (d[0] || d[1]) { if (nx < 0 || ny < 0 || nx >= gw || ny >= gh) continue; cx = prev.x[size_t(ny) * gw + nx]; cy = prev.y[size_t(ny) * gw + nx]; }
            float e = error(x, y, cx, cy) + 0.15f;
            if (e < best) { best = e; bx = cx; by = cy; }
          }
          float rx = bx, ry = by;
          refine(x, y, rx, ry);
          float e = error(x, y, rx, ry);
          if (e < best) { best = e; bx = rx; by = ry; }
          o.x[at] = bx; o.y[at] = by; cost[at] = best;
        }
      });
      // Neighbours that match well pull stray answers into line.
      prev = o;
      for (int gy = 0; gy < gh; gy++) for (int gx = 0; gx < gw; gx++) {
        float xs[9], ys[9];
        int n = 0;
        for (int j = -1; j <= 1; j++) for (int i = -1; i <= 1; i++) {
          int nx = gx + i, ny = gy + j;
          if (nx < 0 || ny < 0 || nx >= gw || ny >= gh) continue;
          xs[n] = prev.x[size_t(ny) * gw + nx]; ys[n++] = prev.y[size_t(ny) * gw + nx];
        }
        std::nth_element(xs, xs + n / 2, xs + n);
        std::nth_element(ys, ys + n / 2, ys + n);
        size_t at = size_t(gy) * gw + gx;
        o.x[at] = xs[n / 2]; o.y[at] = ys[n / 2];
      }
    }
    f = std::move(o);
  }
  // From here on, in fractions of the frame, so it can be read at any size.
  for (float& v : f.x) v /= a.level[0].w;
  for (float& v : f.y) v /= a.level[0].h;
  return f;
}

static float read(const std::vector<float>& v, int w, int h, float x, float y) {
  x = clampf(x, 0, float(w - 1)); y = clampf(y, 0, float(h - 1));
  int ix = std::min(int(x), w - 2), iy = std::min(int(y), h - 2);
  float fx = x - ix, fy = y - iy;
  const float* q = &v[size_t(iy) * w + ix];
  return (q[0] * (1 - fx) + q[1] * fx) * (1 - fy) + (q[w] * (1 - fx) + q[w + 1] * fx) * fy;
}

void InBetween::pair(const uint8_t* a, const uint8_t* b) {
  a_ = a; b_ = b;
  Pyramid pa = shrink(a, w_, h_, 512), pb = shrink(b, w_, h_, 512);
  ab_ = flow(pa, pb);
  ba_ = flow(pb, pa);
  // Where going there and back again doesn't end at the start, something is hidden in one frame.
  const Gray& g = pa.level[0];
  trust_.assign(ab_.x.size(), 0);
  float sx = 4.f / g.w, sy = 4.f / g.h, good = 0;
  for (int y = 0; y < ab_.h; y++) for (int x = 0; x < ab_.w; x++) {
    size_t i = size_t(y) * ab_.w + x;
    float u = (x * sx + ab_.x[i]) / sx, v = (y * sy + ab_.y[i]) / sy;
    float ex = (ab_.x[i] + read(ba_.x, ba_.w, ba_.h, u, v)) * g.w, ey = (ab_.y[i] + read(ba_.y, ba_.w, ba_.h, u, v)) * g.h;
    float d = std::fabs(g.at(float(x * 4), float(y * 4)) - pb.level[0].at((x * sx + ab_.x[i]) * g.w, (y * sy + ab_.y[i]) * g.h));
    float t = std::exp(-(ex * ex + ey * ey) / 8) * std::exp(-d * d / 1800);
    trust_[i] = t;
    good += t;
  }
  // A cut between scenes must not be blended.
  // Trust can be high by chance in flat areas, so the brightness pattern as a whole has to agree as well.
  const Gray &ca = pa.level.back(), &cb = pb.level.back();
  double ma = 0, mb = 0, aa = 0, bb = 0, both = 0;
  size_t n = ca.px.size();
  for (size_t i = 0; i < n; i++) { ma += ca.px[i]; mb += cb.px[i]; }
  ma /= n; mb /= n;
  for (size_t i = 0; i < n; i++) { double p = ca.px[i] - ma, q = cb.px[i] - mb; aa += p * p; bb += q * q; both += p * q; }
  double alike = both / std::sqrt(std::max(1.0, aa * bb));
  share_ = good / float(trust_.size());
  alike_ = float(alike);
  cut_ = share_ < 0.12f || (alike < 0.45 && share_ < 0.6f);
}

void InBetween::make(float t, uint8_t* out) const {
  size_t all = size_t(w_) * h_ * 3 / 2;
  if (cut_ || t <= 0.001f || t >= 0.999f) { std::memcpy(out, t < 0.5f ? a_ : b_, all); return; }
  float gx = float(ab_.w - 1), gy = float(ab_.h - 1);
  // The flow lives between the frames, so it's first moved to where things are at time t.
  Flow at;
  at.w = ab_.w; at.h = ab_.h;
  at.x.assign(ab_.x.size(), 0); at.y = at.x;
  std::vector<float> weight(ab_.x.size(), 0), conf(ab_.x.size(), 0);
  float ux = 1.f / 4 * std::max(8, int(w_ / std::max(1.f, float(std::max(w_, h_)) / 512)));
  float uy = 1.f / 4 * std::max(8, int(h_ / std::max(1.f, float(std::max(w_, h_)) / 512)));
  auto splat = [&](const Flow& f, float reach, float sign, float side) {
    for (int y = 0; y < f.h; y++) for (int x = 0; x < f.w; x++) {
      size_t i = size_t(y) * f.w + x;
      float px = x + f.x[i] * ux * reach, py = y + f.y[i] * uy * reach;
      float c = side * (0.05f + (sign > 0 ? trust_[i] : read(trust_, ab_.w, ab_.h, x + f.x[i] * ux, y + f.y[i] * uy)));
      int ix = int(std::floor(px)), iy = int(std::floor(py));
      for (int j = 0; j < 2; j++) for (int k = 0; k < 2; k++) {
        int X = ix + k, Y = iy + j;
        if (X < 0 || Y < 0 || X >= f.w || Y >= f.h) continue;
        float w = c * (k ? px - ix : 1 - px + ix) * (j ? py - iy : 1 - py + iy);
        size_t o = size_t(Y) * f.w + X;
        at.x[o] += w * sign * f.x[i]; at.y[o] += w * sign * f.y[i];
        weight[o] += w;
        conf[o] += w * (c / side);
      }
    }
  };
  splat(ab_, t, 1, 1 - t);
  splat(ba_, 1 - t, -1, t);
  for (size_t i = 0; i < weight.size(); i++) {
    if (weight[i] > 1e-4f) { at.x[i] /= weight[i]; at.y[i] /= weight[i]; conf[i] /= weight[i]; }
    else { at.x[i] = ab_.x[i]; at.y[i] = ab_.y[i]; }
  }
  auto plane = [&](const uint8_t* a, const uint8_t* b, uint8_t* o, int w, int h, bool fine) {
    float kx = ux / w, ky = uy / h;
    (void)gx; (void)gy;
    parallelFor(0, h, [&](int from, int to) {
      for (int y = from; y < to; y++) for (int x = 0; x < w; x++) {
        float px = x * kx, py = y * ky;
        float fx = read(at.x, at.w, at.h, px, py) * w, fy = read(at.y, at.w, at.h, px, py) * h, c = read(conf, at.w, at.h, px, py);
        float ax = x - t * fx, ay = y - t * fy, bx = x + (1 - t) * fx, by = y + (1 - t) * fy;
        float va = fine ? cubic(a, w, h, ax, ay) : linear(a, w, h, ax, ay), vb = fine ? cubic(b, w, h, bx, by) : linear(b, w, h, bx, by);
        float m = va * (1 - t) + vb * t;
        // Where the two disagree, trust the nearer frame rather than show a ghost of both.
        float gap = std::fabs(va - vb);
        if (gap > 14 && c < 0.55f) { float near = t < 0.5f ? va : vb; float k = clampf((gap - 14) / 26, 0, 1); m += (near - m) * k; }
        o[size_t(y) * w + x] = byte(m);
      }
    });
  };
  size_t y = size_t(w_) * h_, q = y / 4;
  plane(a_, b_, out, w_, h_, true);
  plane(a_ + y, b_ + y, out + y, w_ / 2, h_ / 2, false);
  plane(a_ + y + q, b_ + y + q, out + y + q, w_ / 2, h_ / 2, false);
}

}  // namespace motion
