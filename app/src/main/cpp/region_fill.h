// AndroEdit region fill: removes a marked region from video by recovering the
// real background from neighbouring frames, and synthesising only what no frame
// ever shows. No Android dependencies, so it can be tested on a desktop.
//
// Stages, per frame:
//   1. Motion    sparse Lucas-Kanade on the pixels around the region, a robust
//                affine fit, and smooth completion of the motion field inside it.
//   2. Trace     every hidden pixel is followed forwards and backwards along that
//                motion until it comes out from under the region.
//   3. Synthesis pixels never revealed are filled once (PatchMatch) and then
//                carried along with the motion, so they do not flicker.
//   4. Blend     sources are merged in the gradient domain (Poisson), which
//                absorbs exposure changes and hides seams.
#pragma once
#include <cstdint>
#include <deque>
#include <functional>
#include <memory>
#include <vector>

namespace regionfill {

enum MaskValue : uint8_t { kKeep = 0, kAvoid = 128, kFill = 255 };

struct Stats {
  float revealed = 0;  // share of region pixels recovered from other frames
  int anchors = 0;     // how many times new content had to be synthesised
  int guesses = 0;     // how many frames were filled in on their own
};

// Returns false when it can't.
using Guesser = std::function<bool(const uint8_t* yuv, uint8_t* out)>;

class Engine {
 public:
  // The crop is width x height (both even). `mask` holds MaskValue per pixel:
  // kFill is replaced, kAvoid is left alone but never used as a source.
  // `window` is how many frames to search in each direction.
  Engine(int width, int height, const uint8_t* mask, int window);
  ~Engine();

  // Adds the next frame, tightly packed I420. When `active` is false the region
  // is not covered in this frame, so its pixels are real and usable as sources.
  // One thread may push while another pops.
  void push(const uint8_t* i420, bool active);

  // Fills in the region of one frame on its own (interleaved Y U V in and out). With one set, the engine keeps to its
  // pictures wherever other frames don't clearly show what was hidden. It is called from `workers` threads at once, and only
  // for frames that need it: not while the surroundings stay the same, and at most for one frame in `every`.
  void setGuesser(Guesser guesser, int workers, int every = 1);

  // Signals that no more frames will be pushed.
  void finish();

  // Writes the next finished frame to `i420`. Returns false when more input is
  // needed (or, after finish(), when every frame has been returned).
  bool pop(uint8_t* i420);

  Stats stats() const;

 private:
  struct Impl;
  std::unique_ptr<Impl> impl_;
};

// Fills the kFill pixels of one RGBA image in place.
void fillImage(uint8_t* rgba, int width, int height, int strideBytes, const uint8_t* mask);

// Fills `hole` in one interleaved Y U V picture with texture copied from around it. With `from` >= 0, `out` already holds
// a first version whose shapes are kept.
void refill(const uint8_t* yuv, int width, int height, const uint8_t* hole, uint8_t* out, int from = -1);

}  // namespace regionfill
