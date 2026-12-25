package com.androedit.model

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/** True while the clip has only been trimmed, muted or cut, so that its picture can be passed on as it is. */
val Clip.untouched: Boolean
    get() = !isImage && this == Clip(
        id = id, uri = uri, sourceMs = sourceMs, width = width, height = height, hasAudio = hasAudio, startMs = startMs, endMs = endMs, volume = volume, fps = fps,
        before = before, steadied = steadied, smooth = smooth, transition = transition, transitionMs = transitionMs, fxStrength = fxStrength, lookStrength = lookStrength,
        place = place?.takeIf { it == Pose(0) },
    )

/** True when the finished video is nothing but pieces of its clips, one after the other. */
val Project.onlyCuts: Boolean
    get() {
        val first = clips.firstOrNull() ?: return false
        val heard = clips.filter { it.hasAudio }.map { it.volume }.distinct()
        return layers.isEmpty() && sounds.isEmpty() && clips.all { it.untouched && it.width == first.width && it.height == first.height } &&
            clips.dropLast(1).all { it.transition == Transition.NONE } && (heard.isEmpty() || heard == listOf(1f) || heard == listOf(0f)) &&
            (ratio == Ratio.ORIGINAL || abs(aspect - first.width.toFloat() / first.height) < 0.002f)
    }

/** The shorter side at which no video loses detail, or full HD when there are only photos. Never above 4K. */
val Project.originalSide: Int
    get() {
        val a = aspect
        val videos = clips.filter { !it.isImage }
        if (videos.isEmpty()) return 1080
        val side = videos.maxOf { c -> if (a >= 1) max(c.shownHeight.toFloat(), c.shownWidth / a) else max(c.shownWidth.toFloat(), c.shownHeight * a) }
        // An odd pixel from rounding the shape must not add a line.
        return (ceil(side - 0.6f).toInt() + 1 and 1.inv()).coerceIn(16, 2160)
    }

/** Keeps only [from] to [to] of a clip's source, or takes that part out. Taking out the middle leaves two clips. */
fun Project.trimClip(id: String, from: Long, to: Long, takeOut: Boolean): Project {
    val c = clips.find { it.id == id } ?: return this
    val a = from.coerceIn(0, c.sourceMs)
    val b = to.coerceIn(a, c.sourceMs)
    val least = Project.MIN_CLIP_MS
    if (!takeOut) return if (b - a < least) this else updateClip(id) { it.copy(startMs = a, endMs = b) }
    val head = c.copy(startMs = min(c.startMs, a), endMs = min(c.endMs, a), transition = Transition.NONE)
    val tail = c.copy(id = newId(), startMs = max(c.startMs, b), endMs = max(c.endMs, b))
    val kept = listOf(head, tail).filter { it.endMs - it.startMs >= least }
    if (kept.isEmpty() || (a >= c.endMs || b <= c.startMs)) return this
    // The clip that stays keeps its name, so it stays chosen.
    val named = kept.mapIndexed { i, k -> if (i == 0) k.copy(id = c.id, transition = if (kept.size == 1) c.transition else Transition.NONE) else k }
    return copy(clips = clips.flatMap { if (it.id == id) named else listOf(it) })
}

/** What remains of [length] after taking out, or keeping, one part. */
fun keptParts(length: Long, from: Long, to: Long, takeOut: Boolean, least: Long = Project.MIN_CLIP_MS): List<LongRange> =
    if (!takeOut) listOf(from..to) else listOf(0L..from, to..length).filter { it.last - it.first >= least }

/** Shows a layer from [from] to [to]. An overlay video can't run longer than it is. */
fun Layer.timed(from: Long, to: Long): Layer =
    copy(startMs = from, endMs = if (kind == LayerKind.VIDEO) min(to, from + max(200, sourceMs - trimMs)) else to)

/** Plays a sound from [from] to [to]. A sound that is too short repeats when it is meant to fill the whole video. */
fun Sound.timed(from: Long, to: Long, fill: Boolean = false): Sound {
    val room = sourceMs - startMs
    val want = to - from
    return if (fill && want > room) copy(atMs = from, endMs = sourceMs, loop = true) else copy(atMs = from, endMs = startMs + min(want, room), loop = false)
}

object Clock {
    /** "1" and "05,5" are 1 minute 5.5 seconds. Null when it isn't a time. */
    fun parse(minutes: String, seconds: String): Long? {
        val m = if (minutes.isBlank()) 0L else minutes.trim().toLongOrNull() ?: return null
        val s = if (seconds.isBlank()) 0.0 else seconds.trim().replace(',', '.').toDoubleOrNull() ?: return null
        if (m < 0 || m > 6_000 || s < 0 || s >= 6_000) return null
        return m * 60_000 + Math.round(s * 1000)
    }
    fun minutes(ms: Long) = "${ms / 60_000}"
    /** Seconds with one decimal, or more where the time needs it. */
    fun seconds(ms: Long): String {
        val r = ms % 60_000
        val part = (r % 1000).toString().padStart(3, '0').trimEnd('0').ifEmpty { "0" }
        return "${(r / 1000).toString().padStart(2, '0')}.$part"
    }
}
