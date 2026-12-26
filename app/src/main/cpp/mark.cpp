#include "mark.h"
#include "region_fill.h"

#include <algorithm>
#include <cmath>
#include <cstring>
#include <functional>
#include <string>

#include "net.h"
#include "pool.h"

namespace mark {
namespace {

inline float clampf(float v, float lo, float hi) { return v < lo ? lo : (v > hi ? hi : v); }
inline uint8_t toU8(float v) { return uint8_t(clampf(v + 0.5f, 0, 255)); }

void parallelFor(int n, const std::function<void(int, int)>& body) { pool::spread(0, n, body); }

float medianOf(std::vector<float>& v) {
  if (v.empty()) return 0;
  auto m = v.begin() + long(v.size() / 2);
  std::nth_element(v.begin(), m, v.end());
  return *m;
}
float quantile(std::vector<float> v, float q) {
  if (v.empty()) return 0;
  auto m = v.begin() + long(std::min(v.size() - 1, size_t(q * float(v.size()))));
  std::nth_element(v.begin(), m, v.end());
  return *m;
}

// Median of a square around each pixel of an area, with a histogram that slides along each row (Huang).
// Wide squares look at every other row and column, which hardly moves the median and costs a quarter.
void medianBlur(const uint8_t* src, int step, int w, int h, int radius, int ax0, int ay0, int ax1, int ay1, uint8_t* dst) {
  const int gap = radius >= 12 ? 2 : 1;
  parallelFor(ay1 - ay0, [&](int from, int to) {
    int hist[256];
    for (int y = ay0 + from; y < ay0 + to; y++) {
      std::memset(hist, 0, sizeof hist);
      int ya = std::max(0, y - radius), yb = std::min(h - 1, y + radius), rows = (yb - ya) / gap + 1, count = 0;
      const size_t down = size_t(w) * size_t(step) * size_t(gap);
      int m = 0, below = 0;  // `below` pixels are darker than m
      auto column = [&](int x, int d) {
        if (x % gap) return;
        const uint8_t* p = src + (size_t(ya) * w + x) * step;
        for (int j = 0; j < rows; j++, p += down) { int v = *p; hist[v] += d; below += v < m ? d : 0; }
        count += d * rows;
      };
      for (int x = std::max(0, ax0 - radius); x <= std::min(ax0 + radius, w - 1); x++) column(x, 1);
      for (int x = ax0; x < ax1; x++) {
        if (x > ax0) { if (x + radius < w) column(x + radius, 1); if (x - radius - 1 >= 0) column(x - radius - 1, -1); }
        int half = count / 2;
        while (below > half) { m--; below -= hist[m]; }
        while (below + hist[m] <= half) { below += hist[m]; m++; }
        dst[size_t(y) * w + x] = uint8_t(m);
      }
    }
  });
}

// Grows a mask by a disc.
std::vector<uint8_t> dilate(const std::vector<uint8_t>& in, int w, int h, int r) {
  std::vector<uint8_t> out = in;
  for (int j = -r; j <= r; j++) for (int i = -r; i <= r; i++) {
    if (i * i + j * j > r * r + r) continue;
    for (int y = std::max(0, -j); y < std::min(h, h - j); y++) {
      const uint8_t* a = &in[size_t(y) * w]; uint8_t* b = &out[size_t(y + j) * w];
      for (int x = std::max(0, -i); x < std::min(w, w - i); x++) b[x + i] |= a[x];
    }
  }
  return out;
}

// Spreads known pixels into the hole, coarse to fine. Rough, but quick.
void quickFill(const uint8_t* yuv, int w, int h, const uint8_t* hole, uint8_t* out) {
  struct L { int w, h; std::vector<float> v, a; };
  std::vector<L> p(1);
  p[0].w = w; p[0].h = h; p[0].v.resize(size_t(w) * h * 3); p[0].a.resize(size_t(w) * h);
  for (size_t i = 0; i < size_t(w) * h; i++) { float a = hole[i] ? 0.f : 1.f; p[0].a[i] = a; for (int c = 0; c < 3; c++) p[0].v[i * 3 + c] = a * yuv[i * 3 + c]; }
  while (std::min(p.back().w, p.back().h) > 2) {
    const L& s = p.back(); L d; d.w = (s.w + 1) / 2; d.h = (s.h + 1) / 2; d.v.assign(size_t(d.w) * d.h * 3, 0); d.a.assign(size_t(d.w) * d.h, 0);
    for (int y = 0; y < s.h; y++) for (int x = 0; x < s.w; x++) {
      size_t i = size_t(y) * s.w + x, o = size_t(y / 2) * d.w + x / 2;
      d.a[o] += s.a[i]; for (int c = 0; c < 3; c++) d.v[o * 3 + c] += s.v[i * 3 + c];
    }
    for (size_t o = 0; o < d.a.size(); o++) if (d.a[o] > 1) { for (int c = 0; c < 3; c++) d.v[o * 3 + c] /= d.a[o]; d.a[o] = 1; }
    p.push_back(std::move(d));
  }
  for (int l = int(p.size()) - 2; l >= 0; l--) {
    L& f = p[size_t(l)]; const L& s = p[size_t(l) + 1];
    for (int y = 0; y < f.h; y++) for (int x = 0; x < f.w; x++) {
      size_t i = size_t(y) * f.w + x; if (f.a[i] >= 1) continue;
      float X = clampf((float(x) - 0.5f) / 2, 0, float(s.w) - 1.001f), Y = clampf((float(y) - 0.5f) / 2, 0, float(s.h) - 1.001f);
      int ix = int(X), iy = int(Y); float fx = X - float(ix), fy = Y - float(iy); size_t q = size_t(iy) * s.w + ix;
      size_t r = ix + 1 < s.w ? 1 : 0, b = iy + 1 < s.h ? size_t(s.w) : 0;
      for (int c = 0; c < 3; c++) {
        float v = (s.v[q * 3 + c] * (1 - fx) + s.v[(q + r) * 3 + c] * fx) * (1 - fy) + (s.v[(q + b) * 3 + c] * (1 - fx) + s.v[(q + b + r) * 3 + c] * fx) * fy;
        f.v[i * 3 + c] += (1 - f.a[i]) * v;
      }
      f.a[i] = 1;
    }
  }
  for (size_t i = 0; i < size_t(w) * h; i++) for (int c = 0; c < 3; c++) out[i * 3 + c] = hole[i] ? toU8(p[0].v[i * 3 + c]) : yuv[i * 3 + c];
}

}  // namespace

void toYuv444(const uint8_t* i420, int w, int h, uint8_t* out) {
  int cw = w / 2; const uint8_t *U = i420 + size_t(w) * h, *V = U + size_t(cw) * (h / 2);
  for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
    uint8_t* o = out + (size_t(y) * w + x) * 3; size_t c = size_t(y / 2) * cw + x / 2;
    o[0] = i420[size_t(y) * w + x]; o[1] = U[c]; o[2] = V[c];
  }
}

// ---- Network ------------------------------------------------------------------------------

constexpr int kNet = 512;

// The model comes in four parts. The first sees the whole picture and ends at an eighth of its size. The other three add
// the detail back, each at twice the size of the one before, and only have to do so around the hole.
struct Net::Impl { ncnn::Net part[4]; bool ready = false; };
Net::Net() : impl_(new Impl) {}
Net::~Net() = default;

static void options(ncnn::Net& n, int threads) { n.opt.num_threads = threads; n.opt.use_vulkan_compute = false; }

bool Net::loadFiles(const char* folder, int threads) {
  impl_->ready = true;
  for (int i = 0; i < 4; i++) {
    ncnn::Net& n = impl_->part[i]; options(n, threads);
    std::string base = std::string(folder) + "/fill" + char('0' + i);
    impl_->ready = impl_->ready && n.load_param((base + ".param").c_str()) == 0 && n.load_model((base + ".bin").c_str()) == 0;
  }
  return impl_->ready;
}
#ifdef __ANDROID__
bool Net::loadAssets(AAssetManager* a, const char* folder, int threads) {
  impl_->ready = true;
  for (int i = 0; i < 4; i++) {
    ncnn::Net& n = impl_->part[i]; options(n, threads);
    std::string base = std::string(folder) + "/fill" + char('0' + i);
    impl_->ready = impl_->ready && n.load_param(a, (base + ".param").c_str()) == 0 && n.load_model(a, (base + ".bin").c_str()) == 0;
  }
  return impl_->ready;
}
#endif

namespace {
struct Box { int x0, y0, x1, y1; };
// What a part needs at half the size to get `b` right: its own filters reach a little past the edge.
Box half(const Box& b, int w, int h) {
  return {std::max(0, b.x0 / 2 - 3), std::max(0, b.y0 / 2 - 3), std::min(w, (b.x1 + 1) / 2 + 3), std::min(h, (b.y1 + 1) / 2 + 3)};
}
// Cuts `want` out of a picture that covers `have`.
ncnn::Mat cut(const ncnn::Mat& m, const Box& have, const Box& want, const ncnn::Option& opt) {
  ncnn::Mat out;
  ncnn::copy_cut_border(m, out, want.y0 - have.y0, have.y1 - want.y1, want.x0 - have.x0, have.x1 - want.x1, opt);
  return out;
}
}  // namespace

// Runs the whole model. `at` is the area that counts; the answer covers `got`, which holds at least that.
static bool run(ncnn::Net* part, const ncnn::Mat& in, const Box& at, ncnn::Mat& out, Box& got) {
  int W = in.w, H = in.h;
  ncnn::Mat x, r, skip[3];
  {
    ncnn::Extractor ex = part[0].create_extractor();
    ex.input("in0", in);
    // Kept in the library's own layout, so nothing is converted back and forth.
    if (ex.extract("s512", skip[2], 1) || ex.extract("s256", skip[1], 1) || ex.extract("s128", skip[0], 1) || ex.extract("x64", x, 1) || ex.extract("r64", r, 1)) return false;
  }
  Box need[4];
  need[3] = at;
  for (int i = 2; i >= 0; i--) need[i] = half(need[i + 1], W >> (3 - i), H >> (3 - i));
  Box have = {0, 0, W >> 3, H >> 3};
  for (int i = 0; i < 3; i++) {
    const ncnn::Option& opt = part[i + 1].opt;
    Box n = need[i], twice = {n.x0 * 2, n.y0 * 2, n.x1 * 2, n.y1 * 2}, all = {0, 0, W >> (2 - i), H >> (2 - i)};
    ncnn::Extractor ex = part[i + 1].create_extractor();
    ex.input("x", cut(x, have, n, opt)); ex.input("r", cut(r, have, n, opt)); ex.input("s", cut(skip[i], all, twice, opt));
    skip[i].release();
    if (i < 2 && ex.extract("xo", x, 1)) return false;
    if (ex.extract("ro", r, i < 2 ? 1 : 0)) return false;
    have = twice;
  }
  out = r; got = have;
  return out.c == 3 && out.w == have.x1 - have.x0 && out.h == have.y1 - have.y0;
}

void Net::setThreads(int threads) { for (auto& n : impl_->part) n.opt.num_threads = threads; }

bool Net::fill(const uint8_t* yuv, int w, int h, const uint8_t* hole, uint8_t* out) {
  std::memcpy(out, yuv, size_t(w) * h * 3);
  if (!impl_->ready) return false;
  // Large areas are cut into overlapping pieces, so that no piece has to be shrunk by much more than half.
  auto pieces = [](int n) { return std::max(1, int(std::ceil(float(n - 160) / 860.f))); };
  int nx = pieces(w), ny = pieces(h);
  std::vector<float> sum, weight;
  bool many = nx * ny > 1;
  if (many) { sum.assign(size_t(w) * h * 3, 0); weight.assign(size_t(w) * h, 0); }
  for (int ty = 0; ty < ny; ty++) for (int tx = 0; tx < nx; tx++) {
    int tw = nx == 1 ? w : std::min(w, w / nx + 160), th = ny == 1 ? h : std::min(h, h / ny + 160);
    int x0 = nx == 1 ? 0 : (w - tw) * tx / (nx - 1), y0 = ny == 1 ? 0 : (h - th) * ty / (ny - 1);
    bool any = false;
    for (int y = 0; y < th && !any; y++) for (int x = 0; x < tw; x++) if (hole[size_t(y + y0) * w + x + x0]) { any = true; break; }
    if (!any) continue;
    // The model works on steps of 128. Enlarging a small area first would only cost time.
    auto fit = [](int n) { return std::clamp((n + 64) / 128 * 128, kNet / 2, kNet); };
    int NW = fit(tw), NH = fit(th);
    ncnn::Mat in(NW, NH, 4);
    float sx = float(tw) / float(NW), sy = float(th) / float(NH);
    parallelFor(NH, [&](int a, int b) {
      for (int y = a; y < b; y++) {
        float *m = in.channel(0).row(y), *R = in.channel(1).row(y), *G = in.channel(2).row(y), *B = in.channel(3).row(y);
        for (int x = 0; x < NW; x++) {
          // An average over the area each small pixel covers, or an interpolation when enlarging.
          float X0 = float(x) * sx, X1 = X0 + sx, Y0 = float(y) * sy, Y1 = Y0 + sy;
          if (sx < 1) { float c = (X0 + X1) / 2; X0 = c - 0.5f; X1 = c + 0.5f; }
          if (sy < 1) { float c = (Y0 + Y1) / 2; Y0 = c - 0.5f; Y1 = c + 0.5f; }
          float s[3] = {0, 0, 0}, n = 0; bool hidden = false;
          for (int j = int(std::floor(Y0)); float(j) < Y1; j++) {
            float wy = std::min(Y1, float(j) + 1) - std::max(Y0, float(j)); if (wy <= 0) continue; int J = std::clamp(j, 0, th - 1) + y0;
            for (int i = int(std::floor(X0)); float(i) < X1; i++) {
              float wx = std::min(X1, float(i) + 1) - std::max(X0, float(i)); if (wx <= 0) continue; int I = std::clamp(i, 0, tw - 1) + x0;
              size_t q = size_t(J) * w + I; if (hole[q]) hidden = true;
              const uint8_t* p = yuv + q * 3; float k = wx * wy; s[0] += k * p[0]; s[1] += k * p[1]; s[2] += k * p[2]; n += k;
            }
          }
          if (hidden) { m[x] = -0.5f; R[x] = G[x] = B[x] = 0; continue; }
          float Y = 1.164f * (s[0] / n - 16), U = s[1] / n - 128, V = s[2] / n - 128;
          m[x] = 0.5f;
          R[x] = clampf(Y + 1.793f * V, 0, 255) / 127.5f - 1; G[x] = clampf(Y - 0.213f * U - 0.533f * V, 0, 255) / 127.5f - 1; B[x] = clampf(Y + 2.112f * U, 0, 255) / 127.5f - 1;
        }
      }
    });
    Box spot = {tw, th, 0, 0};
    for (int y = 0; y < th; y++) for (int x = 0; x < tw; x++) if (hole[size_t(y + y0) * w + x + x0]) { spot.x0 = std::min(spot.x0, x); spot.x1 = std::max(spot.x1, x + 1); spot.y0 = std::min(spot.y0, y); spot.y1 = std::max(spot.y1, y + 1); }
    spot = {std::max(0, int(float(spot.x0) / sx) - 2), std::max(0, int(float(spot.y0) / sy) - 2), std::min(NW, int(float(spot.x1) / sx) + 3), std::min(NH, int(float(spot.y1) / sy) + 3)};
    ncnn::Mat o; Box got;
    if (!run(impl_->part, in, spot, o, got)) return false;
    parallelFor(th, [&](int a, int b) {
      for (int y = a; y < b; y++) {
        float Y = clampf((float(y) + 0.5f) / sy - 0.5f, 0, float(NH) - 1.001f); int iy = int(Y); float fy = Y - float(iy);
        iy -= got.y0; if (iy < 0 || iy + 1 >= o.h) continue;
        const float* r[3][2]; for (int c = 0; c < 3; c++) { r[c][0] = o.channel(c).row(iy); r[c][1] = o.channel(c).row(iy + 1); }
        for (int x = 0; x < tw; x++) {
          size_t q = size_t(y + y0) * w + x + x0; if (!hole[q]) continue;
          float X = clampf((float(x) + 0.5f) / sx - 0.5f, 0, float(NW) - 1.001f); int ix = int(X); float fx = X - float(ix), v[3]; ix -= got.x0;
          for (int c = 0; c < 3; c++) v[c] = clampf(((r[c][0][ix] * (1 - fx) + r[c][0][ix + 1] * fx) * (1 - fy) + (r[c][1][ix] * (1 - fx) + r[c][1][ix + 1] * fx) * fy + 1) * 127.5f, 0, 255);
          float t[3] = {16 + 0.183f * v[0] + 0.614f * v[1] + 0.062f * v[2], 128 - 0.101f * v[0] - 0.339f * v[1] + 0.439f * v[2], 128 + 0.439f * v[0] - 0.399f * v[1] - 0.040f * v[2]};
          if (!many) { for (int c = 0; c < 3; c++) out[q * 3 + c] = toU8(t[c]); continue; }
          float k = 0.01f + std::min({float(x), float(tw - 1 - x), 80.f}) * std::min({float(y), float(th - 1 - y), 80.f});
          for (int c = 0; c < 3; c++) sum[q * 3 + c] += k * t[c];
          weight[q] += k;
        }
      }
    });
  }
  if (many) for (size_t q = 0; q < weight.size(); q++) if (hole[q] && weight[q] > 0) for (int c = 0; c < 3; c++) out[q * 3 + c] = toU8(sum[q * 3 + c] / weight[q]);
  return true;
}

// ---- Shape --------------------------------------------------------------------------------

Finder::Finder(int w, int h, const uint8_t* paint, float scale) : w_(w), h_(h), scale_(clampf(scale, 0.4f, 4.f)), paint_(size_t(w) * h) {
  for (size_t i = 0; i < paint_.size(); i++) paint_[i] = paint[i] == 255 ? 1 : 0;  // 128 marks somebody else's area
  shape_ = paint_;
}

void Finder::sample(const uint8_t* yuv) { frames_.emplace_back(yuv, yuv + size_t(w_) * h_ * 3); }

bool Finder::analyse(Net* net) {
  exact_ = false; opacity_ = 1; shape_ = paint_;
  int T = int(frames_.size());
  if (T < 8) { frames_.clear(); return false; }
  // Large pictures are searched at a smaller size; the edge is grown afterwards anyway.
  int f = std::max(1, int(scale_ + 0.35f)), w = w_ / f, h = h_ / f; float scale = scale_ / float(f);
  size_t N = size_t(w) * h;
  std::vector<uint8_t> zone(N, 0);
  int bx0 = w, by0 = h, bx1 = 0, by1 = 0;
  for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
    bool on = false;
    for (int j = 0; j < f && !on; j++) for (int i = 0; i < f; i++) if (paint_[size_t(y * f + j) * w_ + x * f + i]) { on = true; break; }
    if (on) { zone[size_t(y) * w + x] = 1; bx0 = std::min(bx0, x); bx1 = std::max(bx1, x + 1); by0 = std::min(by0, y); by1 = std::max(by1, y + 1); }
  }
  if (bx1 <= bx0) { frames_.clear(); return false; }
  std::vector<uint8_t> ring = dilate(zone, w, h, std::max(4, int(18 * scale)));
  size_t painted = 0; for (uint8_t v : zone) painted += v;
  std::vector<std::vector<uint8_t>> small(static_cast<size_t>(T), std::vector<uint8_t>(N * 3));
  parallelFor(T, [&](int a, int b) {
    for (int t = a; t < b; t++) for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) for (int c = 0; c < 3; c++) {
      int s = 0; for (int j = 0; j < f; j++) for (int i = 0; i < f; i++) s += frames_[size_t(t)][(size_t(y * f + j) * w_ + x * f + i) * 3 + c];
      small[size_t(t)][(size_t(y) * w + x) * 3 + c] = uint8_t(s / (f * f));
    }
  });
  std::vector<float> best(N);
  std::vector<uint8_t> found(N, 0), kind(N, 0), way(N, 0);  // which way a spot stands out: brighter or darker, by channel
  float strongest = 0;
  std::vector<uint8_t> med(N);
  std::vector<int> spots; for (size_t i = 0; i < N; i++) if (ring[i]) spots.push_back(int(i));
  int rx0 = w, ry0 = h, rx1 = 0, ry1 = 0; for (int i : spots) { rx0 = std::min(rx0, i % w); rx1 = std::max(rx1, i % w + 1); ry0 = std::min(ry0, i / w); ry1 = std::max(ry1, i / w + 1); }
  std::vector<int16_t> hat(spots.size() * size_t(T));
  for (int win : {15, 31, 61, 121}) {
    int r = std::max(3, int(float(win) * scale) / 2);
    if (win > 15 && 2 * r + 1 > 1.6f * float(std::min(bx1 - bx0, by1 - by0))) break;
    std::fill(best.begin(), best.end(), 0.f);
    for (int c = 0; c < 3; c++) {
      for (int t = 0; t < T; t++) {
        // Thin things stand out from the local median; steps, such as the edge of a wall, do not.
        medianBlur(small[size_t(t)].data() + c, 3, w, h, r, rx0, ry0, rx1, ry1, med.data());
        for (size_t s = 0; s < spots.size(); s++) hat[s * size_t(T) + size_t(t)] = int16_t(int(small[size_t(t)][size_t(spots[s]) * 3 + c]) - med[size_t(spots[s])]);
      }
      float gain = c ? 1.6f : 1.f;
      parallelFor(int(spots.size()), [&](int a, int b) {
        std::vector<int16_t> v(static_cast<size_t>(T));
        for (int s = a; s < b; s++) {
          const int16_t* p = &hat[size_t(s) * size_t(T)]; std::copy(p, p + T, v.begin());
          std::nth_element(v.begin(), v.begin() + T / 2, v.end()); int m = v[size_t(T / 2)];
          if (m == 0) continue;
          int same = 0; for (int t = 0; t < T; t++) same += (p[t] > 0) == (m > 0) && p[t] != 0;
          // A mark is there in every frame. What moves behind it is not.
          if (same > 0.8f * float(T)) { size_t q = size_t(spots[size_t(s)]); float d = std::fabs(float(m)) * gain; if (d > best[q]) { best[q] = d; kind[q] = uint8_t(c * 2 + (m > 0)); } }
        }
      });
    }
    // What the surroundings reach at this size without any mark sets the bar, separately for each size.
    std::vector<float> in, out;
    for (int i : spots) (zone[size_t(i)] ? in : out).push_back(best[size_t(i)]);
    float floor = quantile(out, 0.96f), top = quantile(in, 0.97f);
    if (top < 7 || top < floor * 1.6f || top < strongest * 0.5f) continue;
    strongest = std::max(strongest, top);
    float limit = std::max({3.6f, std::min(floor * 1.15f, top * 0.45f), top * 0.09f});
    for (size_t i = 0; i < N; i++) if (zone[i] && best[i] > limit) { if (!found[i]) way[i] = kind[i]; found[i] = 1; }
  }
  if (strongest == 0) { frames_.clear(); return false; }
  // Between the letters of a bright text the picture looks dark by comparison, always. But it changes as the video plays,
  // and a mark does not, so those gaps can be told apart and kept.
  {
    std::vector<float> stir(N, 0), around;
    std::vector<int> v(static_cast<size_t>(T));
    for (int i : spots) {
      for (int t = 0; t < T; t++) v[size_t(t)] = small[size_t(t)][size_t(i) * 3];
      std::nth_element(v.begin(), v.begin() + T / 2, v.end()); int m = v[size_t(T / 2)];
      float d = 0; for (int x : v) d += float(std::abs(x - m)); stir[size_t(i)] = d / float(T);
      if (!zone[size_t(i)]) around.push_back(stir[size_t(i)]);
    }
    float usual = around.empty() ? 0 : medianOf(around); size_t votes[6] = {0};
    for (size_t i = 0; i < N; i++) if (found[i] && stir[i] < 0.6f * usual) votes[way[i]]++;
    if (usual > 4) for (size_t i = 0; i < N; i++) if (found[i] && votes[way[i]] < votes[way[i] ^ 1] && stir[i] > 0.6f * usual) found[i] = 0;
  }
  // Specks are noise.
  std::vector<uint8_t> seen(N, 0); std::vector<int> stack, blob;
  for (size_t i = 0; i < N; i++) {
    if (!found[i] || seen[i]) continue;
    stack.assign(1, int(i)); blob.clear(); seen[i] = 1;
    while (!stack.empty()) {
      int q = stack.back(); stack.pop_back(); blob.push_back(q);
      for (int j = -1; j <= 1; j++) for (int k = -1; k <= 1; k++) {
        int X = q % w + k, Y = q / w + j; if (X < 0 || Y < 0 || X >= w || Y >= h) continue; size_t n = size_t(Y) * w + X;
        if (found[n] && !seen[n]) { seen[n] = 1; stack.push_back(int(n)); }
      }
    }
    if (float(blob.size()) < 12 * scale * scale) for (int q : blob) found[size_t(q)] = 0;
  }
  size_t core = 0; for (uint8_t v : found) core += v;
  found = dilate(found, w, h, std::max(2, int(3 * scale + 0.5f)));
  size_t grown = 0; for (uint8_t v : found) grown += v;
  // Almost everything or next to nothing: then what was painted is the better answer.
  if (core < 20 || float(grown) > 0.8f * float(painted)) { frames_.clear(); return false; }
  for (int y = 0; y < h_; y++) for (int x = 0; x < w_; x++) shape_[size_t(y) * w_ + x] = found[size_t(std::min(y / f, h - 1)) * w + std::min(x / f, w - 1)];
  exact_ = true;
  estimateOpacity(net);
  if (net && opacity_ >= 1) compareMethods(net);
  frames_.clear();
  return true;
}

// Hides a piece of the picture that is really there, right beside the mark, and sees which way of filling brings it back
// better: the network alone, or the network followed by texture copied from nearby. The second wins on patterned things.
void Finder::compareMethods(Net* net) {
  texture_ = false;
  int x0 = w_, y0 = h_, x1 = 0, y1 = 0;
  for (int y = 0; y < h_; y++) for (int x = 0; x < w_; x++) if (shape_[size_t(y) * w_ + x]) { x0 = std::min(x0, x); x1 = std::max(x1, x + 1); y0 = std::min(y0, y); y1 = std::max(y1, y + 1); }
  int bw = x1 - x0, bh = y1 - y0, gap = std::max(4, int(8 * scale_));
  int moves[4][2] = {{0, bh + gap}, {0, -bh - gap}, {bw + gap, 0}, {-bw - gap, 0}};
  std::vector<uint8_t> a(shape_.size() * 3), b, hole(shape_.size());
  double plain = 0, copied = 0; int tests = 0;
  for (int k = 0; k < 4 && tests < 4; k++) {
    int dx = moves[k][0], dy = moves[k][1];
    if (x0 + dx < 2 || y0 + dy < 2 || x1 + dx > w_ - 2 || y1 + dy > h_ - 2) continue;
    // The mark itself stays out of it: neither copied from nor counted.
    std::vector<uint8_t> count(shape_.size(), 0);
    hole = shape_;
    for (int y = y0; y < y1; y++) for (int x = x0; x < x1; x++) if (shape_[size_t(y) * w_ + x]) { size_t q = size_t(y + dy) * w_ + x + dx; if (!shape_[q]) { hole[q] = 1; count[q] = 1; } }
    for (int half = 0; half < 2; half++, tests++) {
      const std::vector<uint8_t>& f = frames_[frames_.size() * size_t(1 + 2 * ((k + half * 2) % 4)) / 8];
      if (!net->fill(f.data(), w_, h_, hole.data(), a.data())) return;
      b = a; regionfill::refill(f.data(), w_, h_, hole.data(), b.data(), 1);
      for (size_t i = 0; i < count.size(); i++) if (count[i]) { double p = double(a[i * 3]) - f[i * 3], q = double(b[i * 3]) - f[i * 3]; plain += p * p; copied += q * q; }
    }
  }
  texture_ = tests > 0 && copied < 0.85 * plain;
}

// ---- See-through marks --------------------------------------------------------------------

// Seen = (1 - alpha) * behind + alpha * colour. As the picture moves behind the mark, alpha and colour give themselves away.
void Finder::estimateOpacity(Net* net) {
  std::vector<int> px; for (size_t i = 0; i < shape_.size(); i++) if (shape_[i]) px.push_back(int(i));
  size_t N = px.size(); int T = std::min(int(frames_.size()), 30);
  if (N < 60 || !net) return;
  std::vector<const std::vector<uint8_t>*> fr; for (int t = 0; t < T; t++) fr.push_back(&frames_[size_t(t) * frames_.size() / size_t(T)]);
  std::vector<float> I(N * size_t(T) * 3), F(I.size()), B;
  auto at = [&](size_t n, int t) { return (n * size_t(T) + size_t(t)) * 3; };
  std::vector<uint8_t> tmp(shape_.size() * 3);
  auto load = [&](bool real) {
    for (int t = 0; t < T; t++) {
      if (real) { if (!net->fill(fr[size_t(t)]->data(), w_, h_, shape_.data(), tmp.data())) return false; }
      else quickFill(fr[size_t(t)]->data(), w_, h_, shape_.data(), tmp.data());
      for (size_t n = 0; n < N; n++) for (int c = 0; c < 3; c++) { I[at(n, t) + c] = (*fr[size_t(t)])[size_t(px[n]) * 3 + c]; F[at(n, t) + c] = tmp[size_t(px[n]) * 3 + c]; }
    }
    return true;
  };
  // How much of a change behind the mark can still be seen through it.
  std::vector<float> through(N);
  auto measure = [&] {
    parallelFor(int(N), [&](int a, int b) {
      std::vector<float> r;
      for (int n = a; n < b; n++) {
        r.clear();
        for (int g = 1; g < T; g += 2) for (int t = 0; t + g < T; t += 2) {
          const float *f0 = &F[at(size_t(n), t)], *f1 = &F[at(size_t(n), t + g)], *i0 = &I[at(size_t(n), t)], *i1 = &I[at(size_t(n), t + g)];
          float num = 0, den = 0; for (int c = 0; c < 3; c++) { float d = f0[c] - f1[c]; num += (i0[c] - i1[c]) * d; den += d * d; }
          if (den > 26 * 26) r.push_back(num / den);
        }
        through[size_t(n)] = r.size() >= 6 ? medianOf(r) : NAN;
      }
    });
    std::vector<float> ok; for (float v : through) if (v == v) ok.push_back(v);
    if (ok.size() < 40) return 1.f;  // nothing moves behind it, so there is no telling
    float cut = quantile(ok, 0.45f); std::vector<float> core; for (float v : ok) if (v <= cut) core.push_back(v);
    return 1 - clampf(medianOf(core), 0, 0.97f);
  };
  load(false);
  if (measure() > 0.72f) return;  // solid enough: filling it is better
  if (!load(true)) return;
  float core = measure();
  if (core > 0.7f || core < 0.05f) return;
  std::vector<float> al(N, core); float W[3] = {0, 0, 0}; B = F;
  for (int round = 0; round < 6; round++) {
    std::vector<float> each[3], r;
    for (size_t n = 0; n < N; n++) if (al[n] > 0.7f * core) for (int c = 0; c < 3; c++) {
      r.clear(); for (int t = 0; t < T; t++) r.push_back((I[at(n, t) + c] - (1 - al[n]) * B[at(n, t) + c]) / al[n]);
      each[c].push_back(medianOf(r));
    }
    if (each[0].size() < 30) return;
    for (int c = 0; c < 3; c++) W[c] = clampf(medianOf(each[c]), c ? 0 : 12, c ? 255 : 238);
    parallelFor(int(N), [&](int a, int b) {
      std::vector<float> v;
      for (int n = a; n < b; n++) {
        v.clear();
        for (int t = 0; t < T; t++) {
          float num = 0, den = 0; for (int c = 0; c < 3; c++) { float d = W[c] - B[at(size_t(n), t) + c]; num += (I[at(size_t(n), t) + c] - B[at(size_t(n), t) + c]) * d; den += d * d; }
          if (den > 15 * 15) v.push_back(num / den);
        }
        if (v.size() > 4) al[size_t(n)] = clampf(medianOf(v), 0, 0.95f);
        for (int t = 0; t < T; t++) for (int c = 0; c < 3; c++) { size_t q = at(size_t(n), t) + c; B[q] = 0.6f * clampf((I[q] - al[size_t(n)] * W[c]) / (1 - al[size_t(n)]), 0, 255) + 0.4f * F[q]; }
      }
    });
  }
  alpha_.assign(shape_.size(), 0); for (size_t n = 0; n < N; n++) alpha_[size_t(px[n])] = al[n];
  // Marks are printed evenly: well inside a stroke the opacity is one and the same.
  float high = quantile(al, 0.75f); std::vector<float> inside; std::vector<uint8_t> inner(N, 0);
  for (size_t n = 0; n < N; n++) {
    int x = px[n] % w_, y = px[n] / w_; bool all = x > 0 && y > 0 && x < w_ - 1 && y < h_ - 1;
    for (int j = -1; j <= 1 && all; j++) for (int i = -1; i <= 1; i++) if (alpha_[size_t(y + j) * w_ + x + i] < 0.55f * high) { all = false; break; }
    if (all) { inner[n] = 1; inside.push_back(al[n]); }
  }
  if (inside.size() < 20) { alpha_.clear(); return; }
  float even = medianOf(inside);
  for (size_t n = 0; n < N; n++) { float& v = alpha_[size_t(px[n])]; v = inner[n] && std::fabs(v - even) < 0.35f * even ? even : std::min(v, even * 1.05f); }
  // Outlines are never recovered cleanly, so those thin bands are filled in instead.
  band_.assign(shape_.size(), 0);
  for (int i : px) {
    int x = i % w_, y = i / w_; float lo = 1, hi = 0;
    for (int j = -1; j <= 1; j++) for (int k = -1; k <= 1; k++) { float v = alpha_[size_t(std::clamp(y + j, 0, h_ - 1)) * w_ + std::clamp(x + k, 0, w_ - 1)]; lo = std::min(lo, v); hi = std::max(hi, v); }
    band_[size_t(i)] = hi - lo > 0.25f * even;
  }
  band_ = dilate(band_, w_, h_, 1);
  for (size_t i = 0; i < band_.size(); i++) band_[i] = band_[i] && shape_[i];
  for (int c = 0; c < 3; c++) colour_[c] = W[c];
  if (even > 0.6f) { alpha_.clear(); return; }
  opacity_ = even;
}

bool Finder::guess(Net* net, const uint8_t* yuv, uint8_t* out) const {
  if (opacity_ >= 1 || alpha_.empty()) {
    if (!net->fill(yuv, w_, h_, shape_.data(), out)) return false;
    if (texture_) regionfill::refill(yuv, w_, h_, shape_.data(), out, 1);
    return true;
  }
  std::vector<uint8_t> clear(yuv, yuv + size_t(w_) * h_ * 3);
  for (size_t i = 0; i < shape_.size(); i++) if (shape_[i]) for (int c = 0; c < 3; c++) clear[i * 3 + c] = toU8((float(yuv[i * 3 + c]) - alpha_[i] * colour_[c]) / (1 - alpha_[i]));
  return net->fill(clear.data(), w_, h_, band_.data(), out);
}

}  // namespace mark
