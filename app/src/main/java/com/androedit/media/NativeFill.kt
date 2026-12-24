package com.androedit.media

import java.nio.ByteBuffer

internal object NativeFill {
    init { System.loadLibrary("regionfill") }

    external fun create(width: Int, height: Int, mask: ByteArray, window: Int): Long
    external fun destroy(handle: Long)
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
}
