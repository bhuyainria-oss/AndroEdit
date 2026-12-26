package com.androedit.media

import android.graphics.Bitmap

/** Photo tools that work on a bitmap in place. It has to be mutable ARGB_8888. See photo.h for what the numbers mean. */
internal object NativePhoto {
    init { System.loadLibrary("photo") }

    /** A small, upright-as-stored picture of a decoded frame. The planes are as the decoder laid them out. */
    external fun small(
        y: java.nio.ByteBuffer, yRow: Int, yStep: Int, u: java.nio.ByteBuffer, v: java.nio.ByteBuffer, uvRow: Int, uvStep: Int,
        left: Int, top: Int, w: Int, h: Int, out: Bitmap, hd: Boolean, full: Boolean,
    )
    external fun colours(b: Bitmap, table: FloatArray, n: Int, sharpen: Float, vignette: Float)
    external fun detail(b: Bitmap, clarity: Float, texture: Float, dehaze: Float, hdr: Float, smooth: Float)
    external fun finish(b: Bitmap, glow: Float, halation: Float, grain: Float, size: Float)
    external fun lens(b: Bitmap, keep: ByteArray, radius: Float, lights: Float)
    external fun skin(b: Bitmap, where: ByteArray, amount: Float, face: Float)
    external fun mix(onto: Bitmap, from: Bitmap, mask: ByteArray, amount: Float)
    external fun follow(b: Bitmap, mask: ByteArray, radius: Float)
    external fun feather(mask: ByteArray, w: Int, h: Int, radius: Float)
    external fun warp(out: Bitmap, from: Bitmap, grid: FloatArray, gw: Int, gh: Int)
}
