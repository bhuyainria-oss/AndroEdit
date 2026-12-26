package com.androedit.media

import android.content.Context
import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.SpeedProvider
import androidx.media3.effect.Crop
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.RgbMatrix
import androidx.media3.effect.ScaleAndRotateTransformation
import androidx.media3.effect.TextureOverlay
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import com.androedit.model.Clip
import com.androedit.model.KeyMode
import com.androedit.model.Layer
import com.androedit.model.LayerKind
import com.androedit.model.Looks
import com.androedit.model.Project
import com.androedit.model.Sound
import kotlin.math.max
import kotlin.math.min

/** Follows a clip's speed, steady or curved. Times are positions in the trimmed source. */
private class ClipSpeed(private val clip: Clip) : SpeedProvider {
    private val steps = clip.time.steps
    private val sliceUs = clip.sourceSpanMs * 1000.0 / steps.size
    private fun index(timeUs: Long) = (timeUs / sliceUs + 1e-6).toInt().coerceIn(0, steps.lastIndex)

    override fun getSpeed(timeUs: Long) = steps[index(timeUs)]
    override fun getNextSpeedChangeTimeUs(timeUs: Long): Long {
        val i = index(timeUs)
        return if (i == steps.lastIndex) C.TIME_UNSET else maxOf(timeUs + 1, ((i + 1) * sliceUs).toLong() + 1)
    }
}

/** Turns a project into the Media3 composition used for both preview and export. */
object Compositor {
    /**
     * The preview leaves text and pictures out, because the editor draws them itself so they can be dragged.
     * Clips listed in [missing] are shown as a dark placeholder.
     */
    fun build(context: Context, project: Project, width: Int, height: Int, forPreview: Boolean, fps: Int = project.fps, stage: Stage = Stage(project), missing: Set<String> = emptySet()): Composition {
        val main = EditedMediaItemSequence.withAudioAndVideoFrom(project.clips.map { item(context, it, project, width, height, fps, forPreview, missing, stage) })
        val sequences = mutableListOf(main)
        project.sounds.filter { it.uri !in missing }.forEach { s -> soundSequence(context, s, project.durationMs)?.let(sequences::add) }
        project.layers.filter { it.kind == LayerKind.VIDEO && it.volume > 0f && it.uri !in missing }.forEach { l -> soundSequence(context, overlaySound(l), project.durationMs)?.let(sequences::add) }

        val effects = mutableListOf<Effect>()
        val fx = TimelineFx(project, stage) { w, h -> JointStills(context, project, w, h) }
        if (fx.isNeeded) effects += fx
        if (project.layers.any { it.kind == LayerKind.VIDEO && it.uri !in missing }) effects += OverlayVideos(stage, forPreview)
        FxLayers.rows(project).forEach { effects += FxLayers(it, stage) }
        if (!forPreview && project.layers.any { it.painted }) {
            effects += OverlayEffect(listOf<TextureOverlay>(LayerOverlay(context, project, width, height)))
        }
        return Composition.Builder(sequences)
            .setEffects(Effects(emptyList(), effects))
            .setHdrMode(Composition.HDR_MODE_TONE_MAP_HDR_TO_SDR_USING_OPEN_GL)
            .build()
    }

    private fun overlaySound(l: Layer) = Sound(
        uri = l.uri, name = "", sourceMs = l.sourceMs, startMs = l.trimMs, endMs = l.trimMs + (l.endMs - l.startMs), atMs = l.startMs, volume = l.volume,
    )

    /** Only the voices: clip sound and voice-overs, without music. */
    fun speech(project: Project): Composition {
        val b = EditedMediaItemSequence.Builder(setOf(C.TRACK_TYPE_AUDIO))
        for (c in project.clips) {
            if (c.isImage || !c.hasAudio || c.volume <= 0f) b.addGap(c.durationMs * 1000)
            else b.addItem(
                EditedMediaItem.Builder(source(c)).setDurationUs(c.sourceMs * 1000).setRemoveVideo(true)
                    .apply { if (!c.steady || c.speed != 1f) setSpeed(ClipSpeed(c)) }.build(),
            )
        }
        val sequences = mutableListOf(b.build())
        project.sounds.filter { it.isVoice }.forEach { s -> soundSequence(null, s, project.durationMs)?.let(sequences::add) }
        return Composition.Builder(sequences).build()
    }

    /** One clip's sound at its own speed, as a file would hold it. */
    fun clipSound(c: Clip): Composition = Composition.Builder(
        EditedMediaItemSequence.withAudioFrom(listOf(EditedMediaItem.Builder(source(c)).setDurationUs(c.sourceMs * 1000).setRemoveVideo(true)
            .apply { if (!c.steady || c.speed != 1f) setSpeed(ClipSpeed(c)) }.build())),
    ).build()

    private fun source(c: Clip) = MediaItem.Builder().setUri(c.uri).setClippingConfiguration(
        MediaItem.ClippingConfiguration.Builder().setStartPositionMs(c.startMs).setEndPositionMs(c.endMs).build(),
    ).build()

    private fun item(context: Context, c: Clip, project: Project, width: Int, height: Int, fps: Int, forPreview: Boolean, missing: Set<String>, stage: Stage): EditedMediaItem {
        if (c.uri in missing) return EditedMediaItem.Builder(MediaItem.Builder().setUri(Placeholder.uri(context)).setImageDurationMs(c.durationMs).build())
            .setDurationUs(c.durationMs * 1000).setRemoveAudio(true).setFrameRate(fps)
            .setEffects(Effects(emptyList(), listOf(CanvasFit(width, height, com.androedit.model.Backdrop.FILL)))).build()
        val media = if (c.isImage) MediaItem.Builder().setUri(c.uri).setImageDurationMs(c.durationMs).build() else source(c)
        val audio = mutableListOf<AudioProcessor>()
        if (c.hasAudio && c.volume > 0f) {
            audio += soundChain(c.denoise, c.vocals, c.voice)
            if (c.volume != 1f) audio += LevelProcessor(c.volume)
        }
        return EditedMediaItem.Builder(media)
            .setDurationUs((if (c.isImage) c.durationMs else c.sourceMs) * 1000)
            .setRemoveAudio(!c.hasAudio || c.volume <= 0f)
            .setEffects(Effects(audio, clipEffects(context, c, project, width, height, forPreview, stage)))
            .apply {
                if (c.isImage) setFrameRate(fps) else {
                    if (!c.steady || c.speed != 1f) setSpeed(ClipSpeed(c))
                    // Caps the rate, so sped-up or high-rate clips don't exceed what was asked for.
                    if (!forPreview && (c.fps > fps + 1 || !c.steady || c.speed > 1f)) setFrameRate(fps)
                }
            }
            .build()
    }

    fun clipEffects(context: Context, c: Clip, project: Project, width: Int, height: Int, forPreview: Boolean = false, stage: Stage? = null): List<Effect> = buildList {
        if (!c.crop.isFull) add(Crop(c.crop.left * 2 - 1, c.crop.right * 2 - 1, 1 - c.crop.bottom * 2, 1 - c.crop.top * 2))
        if (c.cutout.mode != KeyMode.NONE) add(ClipCutout(c, forPreview))
        if (c.flipH || c.flipV) add(ScaleAndRotateTransformation.Builder().setScale(if (c.flipH) -1f else 1f, if (c.flipV) -1f else 1f).build())
        if (c.rotation != 0) add(ScaleAndRotateTransformation.Builder().setRotationDegrees(-c.rotation.toFloat()).build())
        val grade = Grades.of(context, c)
        // In the preview the colours are read live, so a slider shows at once instead of starting the player again.
        if (forPreview && c.graded) add(GradeFx(grade, c.adjust.sharpness, c.adjust.vignette, LiveGrade(context, c, stage ?: Stage(project))))
        else if (!grade.isLinear || c.adjust.sharpness > 0f || c.adjust.vignette > 0f) add(GradeFx(grade, c.adjust.sharpness, c.adjust.vignette))
        else if (!grade.isIdentity) {
            val gl = Looks.matrixFor(c.look, c.lookStrength, c.adjust).toGl()
            add(RgbMatrix { _, _ -> gl })
        }
        add(CanvasFit(width, height, project.backdrop, project.backColor))
    }

    private fun soundSequence(context: Context?, s: Sound, totalMs: Long): EditedMediaItemSequence? {
        val room = totalMs - s.atMs
        if (room < 50 || s.durationMs < 50) return null
        val b = EditedMediaItemSequence.Builder(setOf(C.TRACK_TYPE_AUDIO))
        if (s.atMs > 0) b.addGap(s.atMs * 1000)
        val whole = if (s.loop) room else min(room, s.durationMs)
        var done = 0L
        while (done < whole) {
            val part = min(s.durationMs, whole - done)
            if (part < 50) break
            val media = MediaItem.Builder().setUri(Uri.parse(if (context == null) s.uri else Sounds.resolve(context, s.uri))).setClippingConfiguration(
                MediaItem.ClippingConfiguration.Builder().setStartPositionMs(s.startMs).setEndPositionMs(s.startMs + part).build(),
            ).build()
            val first = done == 0L
            val last = done + part >= whole - 50
            val level = LevelProcessor(
                s.volume,
                fadeInUs = if (first) min(s.fadeInMs, part) * 1000 else 0,
                fadeOutUs = if (last) min(s.fadeOutMs, part) * 1000 else 0,
                lengthUs = part * 1000,
            )
            b.addItem(
                EditedMediaItem.Builder(media).setRemoveVideo(true).setDurationUs(max(s.sourceMs, s.startMs + part) * 1000)
                    .setEffects(Effects(soundChain(s.denoise, s.vocals, s.voice) + level, emptyList())).build(),
            )
            done += part
        }
        return b.build()
    }
}

/** A plain picture that stands in for a file that can't be found. */
internal object Placeholder {
    fun uri(context: Context): Uri {
        val f = java.io.File(context.filesDir, "missing.png")
        if (f.length() == 0L) {
            val b = android.graphics.Bitmap.createBitmap(640, 640, android.graphics.Bitmap.Config.ARGB_8888)
            val c = android.graphics.Canvas(b)
            c.drawColor(0xFF2B2E36.toInt())
            val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFA9A8A6.toInt(); textSize = 44f; textAlign = android.graphics.Paint.Align.CENTER }
            c.drawText("File not found", 320f, 335f, p)
            f.outputStream().use { b.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        }
        return Uri.fromFile(f)
    }
}
