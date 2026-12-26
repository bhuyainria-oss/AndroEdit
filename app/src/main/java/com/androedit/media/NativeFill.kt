package com.androedit.media

import java.nio.ByteBuffer

internal object NativeFill {
    init { System.loadLibrary("regionfill") }

    external fun create(width: Int, height: Int, mask: ByteArray, window: Int): Long
    external fun destroy(handle: Long)
    external fun setGuesser(handle: Long, finder: Long, net: Long, workers: Int, every: Int)
    external fun push(handle: Long, i420: ByteBuffer, active: Boolean)
    external fun finish(handle: Long)
    external fun pop(handle: Long, i420: ByteBuffer): Boolean

    external fun copyPlanes(
        packed: ByteBuffer, width: Int, height: Int, y: ByteBuffer, yStride: Int, u: ByteBuffer, v: ByteBuffer,
        uvStride: Int, uvPixelStride: Int, cropX: Int, cropY: Int, toPacked: Boolean,
    )
    external fun cropOut(full: ByteBuffer, fullW: Int, fullH: Int, part: ByteBuffer, x: Int, y: Int, w: Int, h: Int)
    external fun pasteIn(full: ByteBuffer, fullW: Int, fullH: Int, part: ByteBuffer, mask: ByteArray, x: Int, y: Int, w: Int, h: Int)
    external fun fillImage(rgba: ByteBuffer, width: Int, height: Int, mask: ByteArray)

    external fun netLoad(assets: android.content.res.AssetManager, threads: Int): Long
    external fun netThreads(net: Long, threads: Int)
    external fun netFree(net: Long)
    external fun fillPicture(net: Long, rgba: ByteBuffer, width: Int, height: Int, mask: ByteArray): Boolean
    external fun finderCreate(width: Int, height: Int, mask: ByteArray, scale: Float): Long
    external fun finderFree(finder: Long)
    external fun finderSample(finder: Long, i420: ByteBuffer, width: Int, height: Int)
    external fun finderAnalyse(finder: Long, net: Long): Boolean
    external fun finderOpacity(finder: Long): Float
    external fun finderShape(finder: Long): ByteArray
    external fun finderGuess(finder: Long, net: Long, i420: ByteBuffer, width: Int, height: Int, out: ByteBuffer, back: Boolean): Boolean
    external fun toRgba(i420: ByteBuffer, width: Int, height: Int, rgba: ByteBuffer, hd: Boolean)
}
