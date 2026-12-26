// Photo tools: local contrast, haze, glow, grain, lens blur, skin and reshaping. Pictures are RGBA, one byte each.
// Sizes are given as shares of the picture, so a small preview and the full photo come out alike.
// No Android dependencies, so it can be tested on a desktop.
#pragma once
#include <cstdint>

namespace photo {

struct Picture { uint8_t* px; int w, h, step; };  // step in bytes

// Runs every colour through a table of n x n x n x 3 numbers from 0 to 1, red changing fastest.
void colours(Picture p, const float* table, int n, float sharpen, float vignette);

// Each from -1 to 1, except smooth and hdr, which start at 0.
struct Detail { float clarity = 0, texture = 0, dehaze = 0, hdr = 0, smooth = 0; };
void detail(Picture p, const Detail& d);

// Each from 0 to 1. `size` is how coarse the grain is.
void finish(Picture p, float glow, float halation, float grain, float size);

// Blurs like a lens with a round opening. `keep` holds one byte per pixel: 255 stays sharp. radius is a share of the shorter side.
void lens(Picture p, const uint8_t* keep, float radius, float lights);

// Evens out skin where `where` allows it, and keeps its fine texture. The colour to look for is taken from the same area.
void skin(Picture p, const uint8_t* where, float amount, float faceSize);

// Takes over `from` where the mask says so.
void mix(Picture onto, Picture from, const uint8_t* mask, float amount);

// Fits a rough mask to the edges in the picture. radius is a share of the shorter side.
void follow(Picture p, uint8_t* mask, float radius);

// Softens a mask.
void feather(uint8_t* mask, int w, int h, float radius);

// Moves the picture: a grid of gw x gh offsets (x and y in turn, as shares of the width) says where each spot takes its colour from.
void warp(Picture out, Picture in, const float* grid, int gw, int gh);

}  // namespace photo
