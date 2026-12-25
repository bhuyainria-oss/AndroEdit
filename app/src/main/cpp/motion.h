// AndroEdit motion: steadies shaky video, follows an object, and makes in-between
// frames for slow motion. No Android dependencies, so it can be tested on a desktop.
#pragma once
#include <cstdint>
#include <memory>
#include <vector>

namespace motion {

// A small grey copy of a frame, with coarser copies for large movements.
struct Gray {
  int w = 0, h = 0;
  std::vector<float> px;
  float at(float x, float y) const;  // bilinear, clamped to the edges
};
struct Pyramid { std::vector<Gray> level; };
Pyramid shrink(const uint8_t* i420, int w, int h, int longSide);

// Rotation, scale and shift about the middle of the picture. Shifts are fractions of the width.
struct Similarity { float dx = 0, dy = 0, angle = 0, logScale = 0; };

class Stabiliser {
 public:
  Stabiliser(int w, int h);
  void add(const uint8_t* i420);  // first pass, in order
  // `budget` is how far, as a fraction of the width, the picture may be shifted.
  void solve(float budget);
  int frames() const { return int(path_.size()); }
  float zoom() const { return zoom_; }
  float shake() const;  // mean frame-to-frame jerk before, for reporting
  // Second pass: writes frame `index`, steadied. `out` must not be `in`.
  void warp(int index, const uint8_t* in, uint8_t* out) const;
  const std::vector<Similarity>& path() const { return path_; }
  const std::vector<Similarity>& smooth() const { return smooth_; }

 private:
  int w_, h_;
  Pyramid last_;
  std::vector<Similarity> path_, smooth_;
  float zoom_ = 1;
};

// The movement from `a` to `b`. Returns the share of points that agree with it.
float estimate(const Pyramid& a, const Pyramid& b, Similarity& out);

// Smooths one track so that it stands still, glides or eases, within `bound` of the original.
std::vector<float> steady(const std::vector<float>& track, float bound);

struct Box { float cx, cy, w, h; };  // fractions of the frame

class Follower {
 public:
  Follower(const uint8_t* i420, int w, int h, Box box);
  // Finds the object in the next frame. Returns how sure it is, from 0 to 1.
  float next(const uint8_t* i420, Box& out);

 private:
  struct Patch { std::vector<float> px; };
  Patch cut(const Gray& g, Box b) const;
  static float likeness(const Patch& a, const Patch& b);
  int w_, h_;
  Pyramid last_;
  Box box_;
  Patch first_, recent_;
  int lost_ = 0;
};

class InBetween {
 public:
  InBetween(int w, int h);
  void pair(const uint8_t* a, const uint8_t* b);  // both must stay valid until the next call
  void make(float t, uint8_t* out) const;         // 0 is the first frame, 1 the second

 private:
  struct Flow { int w = 0, h = 0; std::vector<float> x, y; };
  Flow flow(const Pyramid& a, const Pyramid& b) const;
  int w_, h_;
  const uint8_t *a_ = nullptr, *b_ = nullptr;
  Flow ab_, ba_;
  std::vector<float> trust_;
  bool cut_ = false;

 public:
  float share_ = 0, alike_ = 0;  // how well the last pair matched
};

}  // namespace motion
