// Finds the exact shape of a mark inside a roughly painted area, recovers what shines through it, and fills the rest
// with a small neural network (MI-GAN, MIT licence) run by ncnn. No Android dependencies except for loading the model.
#pragma once
#include <cstdint>
#include <memory>
#include <vector>

struct AAssetManager;

namespace mark {

class Net {
 public:
  Net(); ~Net();
  // `folder` holds the four parts of the model.
  bool loadFiles(const char* folder, int threads);
#ifdef __ANDROID__
  bool loadAssets(AAssetManager* assets, const char* folder, int threads);
#endif
  // How many processor cores each picture may use from now on.
  void setThreads(int threads);
  // Fills the pixels where `hole` is not zero. Pictures are interleaved Y U V, one byte each. Everything else is copied.
  bool fill(const uint8_t* yuv, int w, int h, const uint8_t* hole, uint8_t* out);
 private:
  struct Impl;
  std::unique_ptr<Impl> impl_;
};

void toYuv444(const uint8_t* i420, int w, int h, uint8_t* out);

class Finder {
 public:
  // `paint` is not zero where the user painted. `scale` is 1 for a picture whose short side is 720 pixels.
  Finder(int w, int h, const uint8_t* paint, float scale);
  // Frames from all over the clip; about 40 are enough.
  void sample(const uint8_t* yuv);
  // Works out the shape, and with a network also how see-through the mark is. Returns whether an exact shape was found.
  bool analyse(Net* net);
  // Not zero where something has to be replaced: the exact shape, or else everything that was painted.
  const std::vector<uint8_t>& shape() const { return shape_; }
  bool exact() const { return exact_; }
  bool texture() const { return texture_; }   // whether copied texture beats the network alone here
  float opacity() const { return opacity_; }  // 1 when nothing shines through
  // The best guess for one frame on its own.
  bool guess(Net* net, const uint8_t* yuv, uint8_t* out) const;
 private:
  void estimateOpacity(Net* net);
  void compareMethods(Net* net);
  int w_, h_; float scale_;
  std::vector<uint8_t> paint_, shape_, band_;
  std::vector<float> alpha_;
  float colour_[3] = {0, 0, 0};
  bool exact_ = false, texture_ = false; float opacity_ = 1;
  std::vector<std::vector<uint8_t>> frames_;
};

}  // namespace mark
