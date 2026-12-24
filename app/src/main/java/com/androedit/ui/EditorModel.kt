package com.androedit.ui

import android.app.Application
import android.net.Uri
import android.util.Log
import android.view.SurfaceView
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.transformer.CompositionPlayer
import com.androedit.media.Compositor
import com.androedit.media.LayerPainter
import com.androedit.media.MediaProbe
import com.androedit.media.QuickTools
import com.androedit.model.Clip
import com.androedit.model.History
import com.androedit.model.Layer
import com.androedit.model.LayerKind
import com.androedit.model.Project
import com.androedit.model.Sound
import com.androedit.model.newId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.min

enum class Panel {
    CUT, SPEED, VOLUME, CROP, TURN, LOOKS, ADJUST, EFFECTS, TRANSITION, CANVAS, TEXT, STYLE, MOTION, STICKER, COVER, SOUND, VOICE
}

sealed interface Pick {
    data class OfClip(val id: String) : Pick
    data class OfLayer(val id: String) : Pick
    data class OfSound(val id: String) : Pick
}

/** The open project, its history, and the player that previews it. */
class EditorModel(private val app: Application, initial: Project, private val onSave: (Project) -> Unit) {
    // The player may only be touched from the main thread, so this scope never leaves it.
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val history = History(initial)
    var project by mutableStateOf(initial)
        private set
    var canUndo by mutableStateOf(false)
        private set
    var canRedo by mutableStateOf(false)
        private set
    var pick by mutableStateOf<Pick?>(null)
    var panel by mutableStateOf<Panel?>(null)
    var positionMs by mutableLongStateOf(0L)
        private set
    var playing by mutableStateOf(false)
        private set
    var message by mutableStateOf<String?>(null)
    val painter = LayerPainter(app)
    val peaks = mutableStateMapOf<String, FloatArray>()

    private var player: CompositionPlayer? = null
    private var listener: Player.Listener? = null
    private var built: Any? = null
    private var buildJob: Job? = null
    private var seekJob: Job? = null
    private var tickJob: Job? = null
    private var saveJob: Job? = null
    private var lastKey: String? = null
    private var lastEditAt = 0L

    val clip: Clip? get() = (pick as? Pick.OfClip)?.let { p -> project.clips.find { it.id == p.id } }
    val layer: Layer? get() = (pick as? Pick.OfLayer)?.let { p -> project.layers.find { it.id == p.id } }
    val sound: Sound? get() = (pick as? Pick.OfSound)?.let { p -> project.sounds.find { it.id == p.id } }

    /** Edits sharing a [key] in quick succession, such as one slider drag, undo as a single step. */
    fun edit(key: String? = null, change: (Project) -> Project) {
        val now = System.currentTimeMillis()
        val merge = key != null && key == lastKey && now - lastEditAt < 900
        lastKey = key
        lastEditAt = now
        history.push(change(project).tidy(), merge)
        sync()
    }

    fun undo() { history.undo(); lastKey = null; sync() }
    fun redo() { history.redo(); lastKey = null; sync() }

    private fun sync() {
        project = history.current
        canUndo = history.canUndo
        canRedo = history.canRedo
        when (val p = pick) {
            is Pick.OfClip -> if (project.clips.none { it.id == p.id }) unpick()
            is Pick.OfLayer -> if (project.layers.none { it.id == p.id }) unpick()
            is Pick.OfSound -> if (project.sounds.none { it.id == p.id }) unpick()
            null -> Unit
        }
        positionMs = positionMs.coerceIn(0, max(0, project.durationMs - 1))
        rebuild()
        saveJob?.cancel()
        saveJob = scope.launch { delay(700); onSave(project) }
    }

    private fun unpick() { pick = null; panel = null }

    // ---- Preview --------------------------------------------------------------------------

    fun attach(view: SurfaceView) {
        if (player == null) {
            player = CompositionPlayer.Builder(app).build().also { p ->
                val l = object : Player.Listener {
                    override fun onIsPlayingChanged(isPlaying: Boolean) { playing = isPlaying; if (isPlaying) tick() }
                    override fun onPlaybackStateChanged(state: Int) {
                        if (state == Player.STATE_ENDED) { p.pause(); positionMs = max(0, project.durationMs - 1) }
                    }
                    override fun onPlayerError(error: PlaybackException) {
                        Log.e("AndroEdit", "Preview stopped", error)
                        message = "The preview stopped (${error.errorCodeName}). Your edit is safe."
                        built = null
                    }
                }
                p.addListener(l)
                listener = l
            }
        }
        player?.setVideoSurfaceView(view)
        built = null
        rebuild(now = true)
    }

    fun release() {
        scope.cancel()
        player?.let { p ->
            listener?.let(p::removeListener)
            p.release()
        }
        player = null
        listener = null
        built = null
        onSave(project)
    }

    /** Rebuilds the preview when something it shows has changed. Layers are drawn separately. */
    private fun rebuild(now: Boolean = false) {
        val target = project
        val state = target.copy(name = "", updatedAt = 0, layers = target.layers.filter { it.kind == LayerKind.COVER })
        if (state == built) return
        buildJob?.cancel()
        buildJob = scope.launch {
            if (!now) delay(140)
            val p = player ?: return@launch
            if (target.clips.isEmpty()) return@launch
            val wasPlaying = p.playWhenReady
            try {
                val (w, h) = target.canvasSize(540)
                val composition = withContext(Dispatchers.Default) { Compositor.build(app, target, w, h, forPreview = true) }
                p.setComposition(composition, positionMs)
                p.prepare()
                p.playWhenReady = wasPlaying
                built = state
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("AndroEdit", "Preview failed", e)
                message = "The preview couldn't show this change."
            }
        }
    }

    private fun tick() {
        tickJob?.cancel()
        tickJob = scope.launch {
            while (playing) {
                player?.let { positionMs = it.currentPosition.coerceIn(0, max(0, project.durationMs - 1)) }
                delay(33)
            }
        }
    }

    fun toggle() {
        val p = player ?: return
        if (p.playWhenReady && p.playbackState != Player.STATE_ENDED) p.pause() else {
            if (positionMs >= project.durationMs - 60) { p.seekTo(0); positionMs = 0 }
            if (p.playbackState == Player.STATE_IDLE) { built = null; rebuild(now = true) }
            p.play()
        }
    }

    fun pause() { player?.pause() }

    fun seek(ms: Long) {
        positionMs = ms.coerceIn(0, max(0, project.durationMs - 1))
        if (seekJob?.isActive == true) return
        // While a finger drags the timeline, seeks are spaced out so the decoder can keep up.
        seekJob = scope.launch {
            var sent = -1L
            while (sent != positionMs) {
                sent = positionMs
                player?.seekTo(sent)
                delay(70)
            }
        }
    }

    // ---- Edits ----------------------------------------------------------------------------

    fun addClips(uris: List<Uri>) = scope.launch {
        pause()
        val clips = uris.mapNotNull { u -> try { MediaProbe.clip(app, u) } catch (e: CancellationException) { throw e } catch (e: Exception) { null } }
        if (clips.size < uris.size) message = "Some files couldn't be opened and were left out."
        if (clips.isEmpty()) return@launch
        val at = if (project.clips.isEmpty()) 0 else project.clipIndexAt(positionMs) + 1
        edit { it.copy(clips = it.clips.take(at) + clips + it.clips.drop(at)) }
        pick = Pick.OfClip(clips.first().id)
        seek(project.clipStart(at))
    }

    fun replaceClip(id: String, uri: Uri, cleaned: Boolean) = scope.launch {
        val fresh = try { MediaProbe.clip(app, uri) } catch (e: CancellationException) { throw e } catch (e: Exception) { message = "Android couldn't open that file."; return@launch }
        edit { p ->
            p.updateClip(id) { c ->
                // A cleaned file lines up with the original, so trims and effects still apply.
                if (cleaned) c.copy(uri = fresh.uri, sourceMs = fresh.sourceMs, endMs = min(c.endMs, fresh.sourceMs), hasAudio = fresh.hasAudio)
                else fresh.copy(id = c.id, transition = c.transition, transitionMs = c.transitionMs)
            }
        }
    }

    fun split() {
        val before = project.clips.size
        edit { it.splitAt(positionMs) }
        if (project.clips.size == before) message = "Move the playhead further into the clip to split it."
        else pick = Pick.OfClip(project.clips[project.clipIndexAt(positionMs)].id)
    }

    fun clipEdit(key: String? = null, change: (Clip) -> Clip) { val c = clip ?: return; edit(key?.let { it + c.id }) { it.updateClip(c.id, change) } }
    fun layerEdit(key: String? = null, change: (Layer) -> Layer) { val l = layer ?: return; edit(key?.let { it + l.id }) { it.updateLayer(l.id, change) } }
    fun soundEdit(key: String? = null, change: (Sound) -> Sound) { val s = sound ?: return; edit(key?.let { it + s.id }) { it.updateSound(s.id, change) } }

    fun addLayer(make: (from: Long, to: Long) -> Layer) {
        val total = project.durationMs
        // Near the end there is no room after the playhead, so the layer covers the last moments instead.
        val from = if (total - positionMs < 1000) max(0, total - 3000) else positionMs
        val l = make(from, min(total, from + 3000))
        edit { it.copy(layers = it.layers + l) }
        pick = Pick.OfLayer(l.id)
    }

    fun addSound(uri: Uri, voice: Boolean = false, atMs: Long = 0) = scope.launch {
        try {
            val s = MediaProbe.sound(app, uri, atMs, voice)
            edit { it.copy(sounds = it.sounds + s) }
            pick = Pick.OfSound(s.id)
            panel = Panel.SOUND
        } catch (e: CancellationException) { throw e } catch (e: Exception) { message = e.message }
    }

    fun loadPeaks(s: Sound) {
        if (peaks.containsKey(s.uri)) return
        peaks[s.uri] = FloatArray(0)
        scope.launch { peaks[s.uri] = QuickTools.peaks(app, Uri.parse(s.uri), 400) }
    }

    fun move(step: Int) {
        val c = clip ?: return
        val i = project.clips.indexOfFirst { it.id == c.id }
        edit { it.moveClip(i, i + step) }
        seek(project.clipStart(project.clips.indexOfFirst { it.id == c.id }))
    }

    fun duplicate() {
        when (val p = pick) {
            is Pick.OfClip -> {
                val i = project.clips.indexOfFirst { it.id == p.id }
                val copy = project.clips[i].copy(id = newId())
                edit { it.copy(clips = it.clips.take(i + 1) + copy + it.clips.drop(i + 1)) }
                pick = Pick.OfClip(copy.id)
            }
            is Pick.OfLayer -> {
                val l = layer ?: return
                val copy = l.copy(id = newId(), x = (l.x + 0.05f).coerceAtMost(0.95f), y = (l.y + 0.05f).coerceAtMost(0.95f))
                edit { it.copy(layers = it.layers + copy) }
                pick = Pick.OfLayer(copy.id)
            }
            is Pick.OfSound -> {
                val s = sound ?: return
                val copy = s.copy(id = newId(), atMs = min(s.atMs + s.durationMs, max(0, project.durationMs - 500)))
                edit { it.copy(sounds = it.sounds + copy) }
                pick = Pick.OfSound(copy.id)
            }
            null -> Unit
        }
    }

    fun delete() {
        when (val p = pick) {
            is Pick.OfClip -> if (project.clips.size == 1) message = "A project needs at least one clip." else edit { x -> x.copy(clips = x.clips.filter { it.id != p.id }) }
            is Pick.OfLayer -> edit { x -> x.copy(layers = x.layers.filter { it.id != p.id }) }
            is Pick.OfSound -> edit { x -> x.copy(sounds = x.sounds.filter { it.id != p.id }) }
            null -> Unit
        }
    }
}
