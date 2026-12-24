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
import com.androedit.model.LayerKind
import com.androedit.model.Looks
import com.androedit.model.Project
import com.androedit.model.Sound
import kotlin.math.max
import kotlin.math.min

private class SteadySpeed(private val speed: Float) : SpeedProvider {
    override fun getSpeed(timeUs: Long) = speed
    override fun getNextSpeedChangeTimeUs(timeUs: Long) = C.TIME_UNSET
}

/** Turns a project into the Media3 composition used for both preview and export. */
object Compositor {
    /** The preview leaves layers out, because the editor draws them itself so they can be dragged. */
    fun build(context: Context, project: Project, width: Int, height: Int, forPreview: Boolean): Composition {
        val main = EditedMediaItemSequence.withAudioAndVideoFrom(project.clips.map { item(it, project, width, height) })
        val sequences = mutableListOf(main)
        project.sounds.forEach { s -> soundSequence(s, project.durationMs)?.let(sequences::add) }

        val stage = mutableListOf<Effect>()
        val fx = TimelineFx(project)
        if (fx.isNeeded) stage += fx
        if (!forPreview && project.layers.any { it.kind != LayerKind.COVER }) {
            stage += OverlayEffect(listOf<TextureOverlay>(LayerOverlay(context, project, width, height)))
        }
        return Composition.Builder(sequences)
            .setEffects(Effects(emptyList(), stage))
            .setHdrMode(Composition.HDR_MODE_TONE_MAP_HDR_TO_SDR_USING_OPEN_GL)
            .build()
    }

    private fun item(c: Clip, project: Project, width: Int, height: Int): EditedMediaItem {
        val media = MediaItem.Builder().setUri(c.uri)
        if (c.isImage) media.setImageDurationMs(c.durationMs)
        else media.setClippingConfiguration(
            MediaItem.ClippingConfiguration.Builder().setStartPositionMs(c.startMs).setEndPositionMs(c.endMs).build(),
        )
        val audio = mutableListOf<AudioProcessor>()
        if (c.hasAudio && c.volume != 1f && c.volume > 0f) audio += LevelProcessor(c.volume)
        return EditedMediaItem.Builder(media.build())
            .setDurationUs((if (c.isImage) c.durationMs else c.sourceMs) * 1000)
            .setRemoveAudio(!c.hasAudio || c.volume <= 0f)
            .setEffects(Effects(audio, clipEffects(c, project, width, height)))
            .apply {
                if (c.isImage) setFrameRate(30)
                else if (c.speed != 1f) setSpeed(SteadySpeed(c.speed))
            }
            .build()
    }

    fun clipEffects(c: Clip, project: Project, width: Int, height: Int): List<Effect> = buildList {
        if (!c.crop.isFull) add(Crop(c.crop.left * 2 - 1, c.crop.right * 2 - 1, 1 - c.crop.bottom * 2, 1 - c.crop.top * 2))
        if (c.flipH || c.flipV) add(ScaleAndRotateTransformation.Builder().setScale(if (c.flipH) -1f else 1f, if (c.flipV) -1f else 1f).build())
        if (c.rotation != 0) add(ScaleAndRotateTransformation.Builder().setRotationDegrees(-c.rotation.toFloat()).build())
        val colour = Looks.matrixFor(c.look, c.lookStrength, c.adjust)
        if (!colour.isIdentity) {
            val gl = colour.toGl()
            add(RgbMatrix { _, _ -> gl })
        }
        add(CanvasFit(width, height, project.backdrop))
    }

    private fun soundSequence(s: Sound, totalMs: Long): EditedMediaItemSequence? {
        val room = totalMs - s.atMs
        if (room < 50 || s.durationMs < 50) return null
        val b = EditedMediaItemSequence.Builder(setOf(C.TRACK_TYPE_AUDIO))
        if (s.atMs > 0) b.addGap(s.atMs * 1000)
        val whole = if (s.loop) room else min(room, s.durationMs)
        var done = 0L
        while (done < whole) {
            val part = min(s.durationMs, whole - done)
            if (part < 50) break
            val media = MediaItem.Builder().setUri(Uri.parse(s.uri)).setClippingConfiguration(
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
                    .setEffects(Effects(listOf(level), emptyList())).build(),
            )
            done += part
        }
        return b.build()
    }
}
