package com.androedit.model

import kotlin.math.pow

/** A 3x4 colour transform: each row gives one output channel from r, g, b and a constant. */
class ColorMatrix34(val m: FloatArray) {
    init { require(m.size == 12) }

    /** The result of applying this first and [next] after it. */
    fun then(next: ColorMatrix34): ColorMatrix34 {
        val o = FloatArray(12)
        for (r in 0..2) {
            for (c in 0..3) {
                var s = 0f
                for (k in 0..2) s += next.m[r * 4 + k] * m[k * 4 + c]
                if (c == 3) s += next.m[r * 4 + 3]
                o[r * 4 + c] = s
            }
        }
        return ColorMatrix34(o)
    }

    fun mix(other: ColorMatrix34, t: Float) = ColorMatrix34(FloatArray(12) { m[it] + (other.m[it] - m[it]) * t })

    fun apply(r: Float, g: Float, b: Float) = FloatArray(3) { m[it * 4] * r + m[it * 4 + 1] * g + m[it * 4 + 2] * b + m[it * 4 + 3] }

    /** Column-major 4x4, as OpenGL expects. */
    fun toGl() = FloatArray(16).also { o ->
        for (r in 0..2) for (c in 0..3) o[c * 4 + r] = m[r * 4 + c]
        o[15] = 1f
    }

    /** Row-major 4x5 with offsets out of 255, as android.graphics.ColorMatrix expects. */
    fun toAndroid() = FloatArray(20).also { o ->
        for (r in 0..2) {
            for (c in 0..2) o[r * 5 + c] = m[r * 4 + c]
            o[r * 5 + 4] = m[r * 4 + 3] * 255f
        }
        o[18] = 1f
    }

    val isIdentity get() = m.indices.all { kotlin.math.abs(m[it] - IDENTITY.m[it]) < 1e-4f }

    companion object {
        val IDENTITY = ColorMatrix34(floatArrayOf(1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f, 0f))

        fun gain(r: Float, g: Float, b: Float, lift: Float = 0f) = lifted(r, g, b, lift, lift, lift)

        fun lifted(r: Float, g: Float, b: Float, lr: Float, lg: Float, lb: Float) =
            ColorMatrix34(floatArrayOf(r, 0f, 0f, lr, 0f, g, 0f, lg, 0f, 0f, b, lb))

        fun saturation(s: Float): ColorMatrix34 {
            val r = 0.2126f * (1 - s)
            val g = 0.7152f * (1 - s)
            val b = 0.0722f * (1 - s)
            return ColorMatrix34(floatArrayOf(r + s, g, b, 0f, r, g + s, b, 0f, r, g, b + s, 0f))
        }

        fun contrast(c: Float) = gain(c, c, c, 0.5f * (1 - c))

        /** Maps black to one colour and white to another. */
        fun duotone(dark: Long, light: Long): ColorMatrix34 {
            fun ch(v: Long, shift: Int) = ((v shr shift) and 0xFF) / 255f
            val o = FloatArray(12)
            for ((row, shift) in listOf(16, 8, 0).withIndex()) {
                val d = ch(dark, shift)
                val k = ch(light, shift) - d
                o[row * 4] = 0.2126f * k
                o[row * 4 + 1] = 0.7152f * k
                o[row * 4 + 2] = 0.0722f * k
                o[row * 4 + 3] = d
            }
            return ColorMatrix34(o)
        }
    }
}

data class Look(val id: String, val label: String, val matrix: ColorMatrix34)

object Looks {
    const val ORIGINAL = "original"

    private fun build(
        sat: Float = 1f, contrast: Float = 1f, r: Float = 1f, g: Float = 1f, b: Float = 1f,
        lr: Float = 0f, lg: Float = 0f, lb: Float = 0f,
    ) = ColorMatrix34.saturation(sat).then(ColorMatrix34.contrast(contrast)).then(ColorMatrix34.lifted(r, g, b, lr, lg, lb))

    val all = listOf(
        Look(ORIGINAL, "Original", ColorMatrix34.IDENTITY),
        Look("vivid", "Vivid", build(sat = 1.35f, contrast = 1.08f)),
        Look("harbour", "Harbour", build(sat = 0.9f, contrast = 1.05f, r = 0.92f, b = 1.08f, lb = 0.03f)),
        Look("amber", "Amber", build(sat = 1.05f, r = 1.08f, b = 0.86f, lr = 0.02f)),
        Look("dusk", "Dusk", build(sat = 0.95f, contrast = 1.1f, r = 1.05f, g = 0.95f, lr = 0.01f, lb = 0.07f)),
        Look("moss", "Moss", build(sat = 0.8f, r = 0.96f, g = 1.04f, b = 0.92f, lg = 0.02f)),
        Look("faded", "Faded", build(sat = 0.75f, contrast = 0.82f, lr = 0.05f, lg = 0.045f, lb = 0.04f)),
        Look("teal", "Teal & rust", build(sat = 1.1f, contrast = 1.12f, r = 1.07f, b = 0.95f, lr = -0.03f, lg = 0.01f, lb = 0.05f)),
        Look("bleach", "Bleach", build(sat = 0.45f, contrast = 1.3f)),
        Look("rose", "Rose", build(sat = 0.95f, contrast = 0.95f, r = 1.06f, g = 0.97f, b = 1.0f, lr = 0.03f, lb = 0.02f)),
        Look("noir", "Noir", build(sat = 0f, contrast = 1.3f)),
        Look("silver", "Silver", build(sat = 0f, contrast = 0.95f, lr = 0.03f, lg = 0.03f, lb = 0.035f)),
        Look("sepia", "Sepia", ColorMatrix34.duotone(0x1E120A, 0xFFEBCD)),
        Look("cyanotype", "Cyanotype", ColorMatrix34.duotone(0x0B2545, 0xF2F6FA)),
        Look("ember", "Ember", ColorMatrix34.duotone(0x2A0A1F, 0xFFC27A)),
        Look("night", "Night", build(sat = 0.6f, contrast = 1.05f, r = 0.62f, g = 0.74f, b = 1f, lb = 0.03f)),
        Look("honey", "Honey", build(sat = 1.12f, contrast = 1.04f, r = 1.1f, g = 1.02f, b = 0.8f, lr = 0.02f, lg = 0.01f)),
        Look("arctic", "Arctic", build(sat = 0.7f, contrast = 1.08f, r = 0.94f, g = 1.0f, b = 1.12f, lb = 0.02f)),
        Look("market", "Market", build(sat = 1.45f, contrast = 1.1f, r = 1.03f, b = 0.96f)),
        Look("velvet", "Velvet", build(sat = 0.85f, contrast = 1.22f, r = 1.02f, g = 0.95f, b = 1.0f, lr = -0.02f, lg = -0.03f, lb = 0f)),
        Look("linen", "Linen", build(sat = 0.6f, contrast = 0.9f, r = 1.05f, g = 1.02f, b = 0.94f, lr = 0.05f, lg = 0.045f, lb = 0.03f)),
        Look("lagoon", "Lagoon", build(sat = 1.15f, contrast = 1.05f, r = 0.88f, g = 1.05f, b = 1.06f)),
        Look("brick", "Brick", build(sat = 0.9f, contrast = 1.15f, r = 1.12f, g = 0.94f, b = 0.86f)),
        Look("mint", "Mint", build(sat = 0.75f, contrast = 0.95f, r = 0.95f, g = 1.06f, b = 1.0f, lr = 0.02f, lg = 0.04f, lb = 0.035f)),
        Look("plum", "Plum", build(sat = 0.95f, contrast = 1.08f, r = 1.04f, g = 0.9f, b = 1.08f, lr = 0.01f, lb = 0.04f)),
        Look("bright", "Bright", build(sat = 1.1f, contrast = 0.98f, r = 1.1f, g = 1.1f, b = 1.1f, lr = 0.02f, lg = 0.02f, lb = 0.02f)),
        Look("ink", "Ink", build(sat = 0f, contrast = 1.7f)),
        Look("slate", "Slate", ColorMatrix34.duotone(0x141A22, 0xE6EDF3)),
        Look("sunset", "Sunset", ColorMatrix34.duotone(0x3A1147, 0xFFD08A)),
        Look("forest", "Forest", ColorMatrix34.duotone(0x0C2A1E, 0xE9F2C9)),
        Look("cherry", "Cherry", ColorMatrix34.duotone(0x3B0A17, 0xFFE3E0)),
    )

    fun byId(id: String) = all.firstOrNull { it.id == id } ?: all[0]

    fun matrix(adjust: Adjust): ColorMatrix34 {
        val exposure = 2f.pow(adjust.brightness * 0.9f)
        return ColorMatrix34.gain(exposure, exposure, exposure)
            .then(ColorMatrix34.contrast(1f + adjust.contrast * if (adjust.contrast > 0) 0.7f else 0.55f))
            .then(ColorMatrix34.saturation(1f + adjust.saturation))
            .then(ColorMatrix34.gain(1f + 0.18f * adjust.warmth, 1f - 0.10f * adjust.tint, 1f - 0.18f * adjust.warmth))
            .then(ColorMatrix34.gain(1f - 0.25f * adjust.fade, 1f - 0.25f * adjust.fade, 1f - 0.25f * adjust.fade, 0.12f * adjust.fade))
    }

    fun matrixFor(look: String, strength: Float, adjust: Adjust): ColorMatrix34 =
        ColorMatrix34.IDENTITY.mix(byId(look).matrix, strength).then(matrix(adjust))
}
