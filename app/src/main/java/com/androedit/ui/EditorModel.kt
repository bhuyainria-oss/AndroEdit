package com.androedit.ui

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import android.view.SurfaceView
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.transformer.CompositionPlayer
import com.androedit.media.Compositor
import com.androedit.media.FxThumbs
import com.androedit.media.Grades
import com.androedit.media.MotionTools
import com.androedit.media.Pcm
import com.androedit.media.Speaker
import com.androedit.model.Beats
import com.androedit.model.CoverKey
import com.androedit.model.LayerMotion
import com.androedit.model.Mask
import com.androedit.model.MaskShape
import com.androedit.model.TextStyles
import com.androedit.model.Transition
import com.androedit.model.VideoFx
import com.androedit.media.LayerPainter
import com.androedit.media.MediaProbe
import com.androedit.media.MediaVault
import com.androedit.media.QuickTools
import com.androedit.media.ScreenColour
import com.androedit.media.Sounds
import com.androedit.media.Stage
import com.androedit.model.Cutout
import com.androedit.model.KeyMode
import com.androedit.model.Pose
import com.androedit.model.Poses
import com.androedit.model.Snap
import com.androedit.model.Clip
import com.androedit.model.History
import com.androedit.model.Layer
import com.androedit.model.LayerKind
import com.androedit.model.Project
import com.androedit.model.Sound
import com.androedit.model.newId
import com.androedit.model.within
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

enum class Panel {
    CUT, SPEED, VOLUME, CROP, TURN, LOOKS, ADJUST, EFFECTS, TRANSITION, CANVAS, TEXT, STYLE, MOTION, STICKER, COVER, SOUND, VOICE,
    ZOOM, CUTOUT, OVERLAY, CAPTIONS, LIBRARY, TEMPLATE,
    STEADY, FOLLOW, MASK, SPEAK, TITLES, FX_LAYER, TIME
}

/** Which row of tools shows when nothing on the timeline is chosen. */
enum class Menu { ROOT, AUDIO, TEXT, OVERLAY }
enum class TextTab(val label: String) { WRITE("Write"), STYLES("Styles"), FONT("Font"), COLOUR("Colour"), LAYOUT("Layout"), MOTION("Motion") }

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
    var menu by mutableStateOf(Menu.ROOT)
    var textTab by mutableStateOf(TextTab.WRITE)
    /** 0 for effects, 1 for filters. */
    var fxTab by mutableIntStateOf(0)

    /** Effects and transitions drawn on the user's own picture. */
    val fxTiles = mutableStateMapOf<VideoFx, Bitmap>()
    val cutTiles = mutableStateMapOf<Transition, Bitmap>()
    private var tilesOf = ""
    private var cutsOf = ""

    suspend fun drawFxTiles(key: String, picture: Bitmap) {
        if (key == tilesOf && fxTiles.size == VideoFx.entries.size) return
        tilesOf = key
        fxTiles.clear()
        tryTiles { FxThumbs.effects(picture) { f, b -> fxTiles[f] = b } }
    }
    suspend fun drawCutTiles(key: String, from: Bitmap, to: Bitmap) {
        if (key == cutsOf && cutTiles.size == Transition.entries.size - 1) return
        cutsOf = key
        cutTiles.clear()
        tryTiles { FxThumbs.transitions(from, to) { t, b -> cutTiles[t] = b } }
    }
    /** The names alone are enough to choose by, so a failure here is not worth a message. */
    private suspend fun tryTiles(draw: suspend () -> Unit) =
        try { draw() } catch (e: CancellationException) { throw e } catch (e: Exception) { Log.w("AndroEdit", "Tiles couldn't be drawn", e); Unit }

    /** What the follower should look for, while its panel is open. */
    var target by mutableStateOf(CoverKey(0, 0.5f, 0.5f, 0.25f, 0.2f))

    /** Middle lines to draw while something is being dragged onto them. */
    var guides by mutableStateOf(false to false)
        private set
    private var raw: Pose? = null
    var positionMs by mutableLongStateOf(0L)
        private set
    var playing by mutableStateOf(false)
        private set
    var message by mutableStateOf<String?>(null)
    val painter = LayerPainter(app)
    val peaks = mutableStateMapOf<String, FloatArray>()

    private var player: CompositionPlayer? = null
    private var failedAt = 0L
    private var listener: Player.Listener? = null
    private var built: Any? = null
    private var buildJob: Job? = null
    private var seekJob: Job? = null
    private var tickJob: Job? = null
    private var saveJob: Job? = null
    private var guardJob: Job? = null
    private val stage = Stage(initial)

    /** Files that can't be found. Their clips show a placeholder until they are replaced. */
    var missing by mutableStateOf<Set<String>>(emptySet())
        private set

    /** Where the item being dragged has snapped to, for drawing a guide line. */
    var snapLine by mutableStateOf<Long?>(null)
        private set
    private var held: Project? = null
    private val cutJobs = HashMap<String, Job>()
    private var lateAt = -1L
    private var lateTries = 0

    /** Goes up when a picture has been prepared in the background and should be drawn again. */
    var redraw by mutableIntStateOf(0)
        private set
    private var lastKey: String? = null
    private var lastEditAt = 0L

    init {
        painter.onReady = { scope.launch(Dispatchers.Main) { redraw++ } }
        stage.onLate = {
            scope.launch(Dispatchers.Main) {
                delay(120)
                if (lateAt != positionMs) { lateAt = positionMs; lateTries = 0 }
                if (!playing && lateTries++ < 4) { stale = true; seek(positionMs) }
            }
        }
        scope.launch {
            val o = MediaVault.open(app, initial)
            missing = o.missing
            if (o.project != initial) { history.replace(o.project); sync() } else if (o.missing.isNotEmpty()) { built = null; rebuild() }
            message = when {
                o.missing.isNotEmpty() -> if (o.missing.size == 1) "One file can't be found. Tap its grey clip, then Replace." else "${o.missing.size} files can't be found. Tap a grey clip, then Replace."
                o.rescued > 0 -> "The original was deleted, so your saved copy is being used."
                else -> null
            }
            guard()
            project.layers.forEach { cutPicture(it) }
        }
    }

    /** Copies new files into the app in the background, so the draft survives if the originals are deleted. */
    private fun guard() {
        guardJob?.cancel()
        guardJob = scope.launch {
            delay(1_500)
            if (MediaVault.protect(app, project) > 0) message = "Your phone is low on space, so some originals weren't copied. Don't delete them until you've exported."
        }
    }

    val clip: Clip? get() = (pick as? Pick.OfClip)?.let { p -> project.clips.find { it.id == p.id } }
    val layer: Layer? get() = (pick as? Pick.OfLayer)?.let { p -> project.layers.find { it.id == p.id } }
    val sound: Sound? get() = (pick as? Pick.OfSound)?.let { p -> project.sounds.find { it.id == p.id } }

    /** Edits sharing a [key] in quick succession, such as one slider drag, undo as a single step. */
    fun edit(key: String? = null, change: (Project) -> Project) {
        val now = System.currentTimeMillis()
        if (held == null) snapLine = null
        val merge = key != null && key == lastKey && (held != null || now - lastEditAt < 900)
        lastKey = key
        lastEditAt = now
        history.push(change(project).tidy(), merge)
        sync()
    }

    fun rename(name: String) = edit { it.copy(name = name) }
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
        if (project.files != guarded) { guarded = project.files; guard() }
        rebuild()
        saveJob?.cancel()
        saveJob = scope.launch { delay(700); onSave(project) }
    }
    private var guarded: Set<String> = initial.files

    private fun unpick() { pick = null; panel = null }

    // ---- Preview --------------------------------------------------------------------------

    fun attach(view: SurfaceView) {
        if (player == null) {
            player = CompositionPlayer.Builder(app).build().also { p ->
                val l = object : Player.Listener {
                    override fun onRenderedFirstFrame() { landed.value++; Log.i("AndroEdit", "speed . landed ${landed.value} at ${System.currentTimeMillis() % 100000}") }
                    override fun onIsPlayingChanged(isPlaying: Boolean) { playing = isPlaying; if (isPlaying) tick() }
                    override fun onPlaybackStateChanged(state: Int) {
                        Log.i("AndroEdit", "speed . state $state at ${System.currentTimeMillis() % 100000}")
                        if (state == Player.STATE_ENDED) { p.pause(); positionMs = max(0, project.durationMs - 1) }
                    }
                    override fun onPlayerError(error: PlaybackException) {
                        Log.e("AndroEdit", "Preview stopped", error)
                        built = null
                        // Usually a decoder that was slow to let go, and starting again is all it takes. A second failure straight after is worth telling.
                        val now = System.currentTimeMillis()
                        if (now - failedAt > 15_000) scope.launch { delay(300); rebuild(now = true) }
                        else message = "The preview stopped (${error.errorCodeName}). Your edit is safe."
                        failedAt = now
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

    /** Frees the video decoder for a screen that plays a file by itself. The preview starts again when it comes back. */
    fun rest() { built = null; runCatching { player?.stop() } }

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

    /** What the player has to be rebuilt for. Everything else is either drawn by the editor or read live by the effects. */
    private fun structure(p: Project): Any {
        // Pictures for a transition are made ahead, with the colours in them, so there the colours can't change by themselves.
        val fixed = p.clips.dropLast(1).any { it.transition.blends }
        return p.copy(
        name = "", updatedAt = 0,
        clips = p.clips.map {
            it.copy(
                before = null, fxStrength = 0f, mask = if (it.mask.shape == MaskShape.NONE) Mask() else Mask(MaskShape.RECT),
                poses = emptyList(), place = if (it.poses.isEmpty() && it.place == null) null else Pose(0),
            ).let { c -> if (fixed || !c.graded) c else c.copy(look = "any", lookStrength = 1f, lut = "", curves = com.androedit.model.Curves(), bands = emptyList(), adjust = com.androedit.model.Adjust()) }
        },
        layers = p.layers.mapNotNull {
            when (it.kind) {
                LayerKind.COVER -> Layer(id = "", kind = it.kind, startMs = 0, endMs = 0)
                LayerKind.VIDEO -> Layer(id = it.id, kind = it.kind, startMs = it.startMs, endMs = it.endMs, uri = it.uri, trimMs = it.trimMs, volume = it.volume)
                LayerKind.FX -> Layer(id = it.id, kind = it.kind, startMs = it.startMs, endMs = it.endMs, fx = it.fx)
                else -> null
            }
        },
        sounds = p.sounds.map { it.copy(name = "", beats = emptyList()) },
        ) to missing
    }

    private fun rebuild(now: Boolean = false) {
        val target = project
        val state = structure(target)
        fun live(p: Project) = p.layers.filter { it.kind == LayerKind.VIDEO || it.kind == LayerKind.COVER || it.kind == LayerKind.FX } to p.clips.map { listOf(it.poses, it.place, it.mask, it.fxStrength, it.look, it.lookStrength, it.lut, it.adjust, it.curves, it.bands) }
        val changed = live(stage.project) != live(target)
        stage.project = target
        if (state == built) {
            // A still picture has to be asked for again before it shows the change.
            if (changed && !playing) { stale = true; seek(positionMs) }
            return
        }
        buildJob?.cancel()
        buildJob = scope.launch {
            if (!now) delay(140)
            val p = player ?: return@launch
            if (target.clips.isEmpty()) return@launch
            try {
                val (w, h) = target.canvasSize(540)
                val composition = withContext(Dispatchers.Default) { Compositor.build(app, target, w, h, forPreview = true, stage = stage, missing = missing) }
                // Asked only now: play may have been pressed while this was being put together.
                val wasPlaying = p.playWhenReady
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

    /** Where the player is right now. [positionMs] follows a little less often, because more depends on it. */
    fun nowMs(): Long = player?.currentPosition?.coerceIn(0, max(0, project.durationMs - 1)) ?: positionMs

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
            // A seek still waiting its turn goes first, so that playing starts where the finger let go.
            if (seekJob?.isActive == true) { seekJob?.cancel(); if (lastSeek != positionMs) { lastSeek = positionMs; p.seekTo(positionMs) } }
            if (positionMs >= project.durationMs - 60) { p.seekTo(0); positionMs = 0 }
            if (p.playbackState == Player.STATE_IDLE) { built = null; rebuild(now = true) }
            p.play()
        }
    }

    fun pause() { player?.pause() }

    /** The app goes to the background: stops the preview and saves at once, because Android may close the app from here on. */
    fun leave() { pause(); saveJob?.cancel(); onSave(project) }

    /** Plays as soon as there is something to play. False while there is no picture to play on yet. */
    fun start(): Boolean { player?.play() ?: return false; return true }
    var muted = false
        set(v) { field = v; player?.volume = if (v) 0f else 1f }

    fun seek(ms: Long) {
        positionMs = ms.coerceIn(0, max(0, project.durationMs - 1))
        if (seekJob?.isActive == true) return
        // While a finger drags, the next picture is asked for once the last one is on the screen. Asking sooner would throw away the one on its way,
        // and nothing would change until the finger stopped.
        seekJob = scope.launch {
            var sent = -1L
            while (sent != positionMs || stale) {
                stale = false
                sent = positionMs
                // The player ignores a seek to where it already is, so a repeat lands one millisecond away.
                val to = if (sent != lastSeek) sent else if (sent > 0) sent - 1 else 1
                lastSeek = to
                val before = landed.value
                player?.seekTo(to)
                // Normally the player says when the picture is there. Should it be ready without a word, a moment more is enough.
                val told = withTimeoutOrNull(3_000) {
                    while (landed.value == before) {
                        val quiet = player?.playbackState != Player.STATE_BUFFERING
                        if (withTimeoutOrNull(if (quiet) 160 else 60) { landed.first { it != before } } == null && quiet && player?.playbackState != Player.STATE_BUFFERING) break
                    }
                    landed.value
                }
                Log.i("AndroEdit", "speed . sought $to at ${System.currentTimeMillis() % 100000} told $told state ${player?.playbackState}")
                delay(8)
                if (playing) break
            }
        }
    }
    private var stale = false
    private val landed = MutableStateFlow(0)
    private var lastSeek = -1L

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
                if (cleaned) c.copy(uri = fresh.uri, sourceMs = fresh.sourceMs, endMs = min(c.endMs, fresh.sourceMs), hasAudio = fresh.hasAudio, fps = fresh.fps)
                else fresh.copy(id = c.id, transition = c.transition, transitionMs = c.transitionMs)
            }
        }
    }

    /** Puts another file in the clip's place, keeping its length and every edit. */
    fun swapClip(id: String, uri: Uri) = scope.launch {
        val fresh = try { MediaProbe.clip(app, uri) } catch (e: CancellationException) { throw e } catch (e: Exception) { message = "Android couldn't open that file."; return@launch }
        edit { p ->
            p.updateClip(id) { c ->
                val span = min(c.sourceSpanMs, fresh.sourceMs)
                val start = min(c.startMs, fresh.sourceMs - span)
                c.copy(
                    uri = fresh.uri, isImage = fresh.isImage, sourceMs = fresh.sourceMs, width = fresh.width, height = fresh.height, hasAudio = fresh.hasAudio, fps = fresh.fps,
                    startMs = if (fresh.isImage) 0 else start, endMs = if (fresh.isImage) c.durationMs else start + span,
                )
            }
        }
        missing = missing.filter { it in project.files }.toSet()
        rebuild()
    }

    fun freeze() = scope.launch {
        pause()
        val at = positionMs
        val i = project.clipIndexAt(at)
        val c = project.clips.getOrNull(i) ?: return@launch
        val frame = withContext(Dispatchers.IO) {
            if (c.isImage) return@withContext c.uri
            val b = MediaProbe.frame(app, Uri.parse(c.uri), c.sourceAt(at - project.clipStart(i))) ?: return@withContext null
            val f = File(File(app.filesDir, "clips").apply { mkdirs() }, "freeze_${newId()}.jpg")
            f.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 96, it) }
            Uri.fromFile(f).toString()
        }
        if (frame == null) { message = "That frame couldn't be read."; return@launch }
        val before = project.clips.map { it.id }.toSet()
        edit { it.freezeAt(at, frame) }
        project.clips.firstOrNull { it.id !in before && it.isImage }?.let { pick = Pick.OfClip(it.id) }
    }

    fun addOverlay(uri: Uri) = scope.launch {
        pause()
        try {
            val total = project.durationMs
            val from = if (total - positionMs < 1000) max(0, total - 3000) else positionMs
            val l = MediaProbe.overlay(app, uri, from, total - from)
            edit { it.copy(layers = it.layers + l) }
            pick = Pick.OfLayer(l.id)
        } catch (e: CancellationException) { throw e } catch (e: Exception) { message = e.message ?: "Android couldn't open that video." }
    }

    /** Takes the background out of a picture layer, or puts it back. */
    fun setCutout(change: (Cutout) -> Cutout) {
        clip?.let { clipEdit("cutout") { it.copy(cutout = change(it.cutout)) } }
        val l = layer ?: return
        layerEdit("cutout") { it.copy(cutout = change(it.cutout)) }
        if (l.kind == LayerKind.IMAGE) layer?.let { cutPicture(it) }
    }

    private fun cutPicture(l: Layer) {
        if (l.kind != LayerKind.IMAGE || (l.cutout.mode == KeyMode.NONE && l.mask.shape == MaskShape.NONE)) return
        cutJobs[l.id]?.cancel()
        cutJobs[l.id] = scope.launch {
            delay(60)  // while a slider moves, only its latest value is worth the work
            try { withContext(Dispatchers.Default) { painter.prepare(l) } } catch (e: CancellationException) { throw e } catch (e: Exception) { message = "The background couldn't be removed." }
            redraw++
        }
    }

    fun setMask(change: (Mask) -> Mask) {
        clip?.let { clipEdit("mask") { it.copy(mask = change(it.mask)) } }
        val l = layer ?: return
        layerEdit("mask") { it.copy(mask = change(it.mask)) }
        if (l.kind == LayerKind.IMAGE) layer?.let { cutPicture(it) }
    }

    /** Reads the screen's colour from the frame on show. */
    fun findScreenColour() = scope.launch {
        val c = clip
        val l = layer
        val uri = c?.uri ?: l?.uri ?: return@launch
        val ms = if (c != null) c.sourceAt((positionMs - project.clipStart(project.clips.indexOf(c))).coerceIn(0, c.durationMs - 1)) else l!!.trimMs + (positionMs - l.startMs).coerceAtLeast(0)
        val found = withContext(Dispatchers.IO) {
            val b = if (c?.isImage == true) MediaProbe.loadBitmap(app, Uri.parse(uri), 320) else MediaProbe.frame(app, Uri.parse(uri), ms, maxSide = 320) ?: return@withContext null
            val px = IntArray(b.width * b.height)
            b.copy(Bitmap.Config.ARGB_8888, false).getPixels(px, 0, b.width, 0, 0, b.width, b.height)
            ScreenColour.guess(px, b.width, b.height)
        }
        if (found == null) message = "No plain coloured screen was found at the edges of this frame." else setCutout { it.copy(mode = KeyMode.SCREEN, color = found) }
    }

    // ---- Keyframes ------------------------------------------------------------------------

    private fun intoClip(c: Clip): Long? {
        val into = positionMs - project.clipStart(project.clips.indexOfFirst { it.id == c.id })
        return into.takeIf { it in 0..c.durationMs }
    }

    /** Null when there is nothing to animate at the playhead, otherwise whether a keyframe sits there. */
    val keyHere: Boolean? get() {
        layer?.let { l -> return if (l.kind == LayerKind.COVER || l.kind == LayerKind.FX || !l.visibleAt(positionMs)) null else Poses.near(l.poses, positionMs) != null }
        val c = clip ?: return null
        val into = intoClip(c) ?: return null
        return Poses.near(c.poses, c.sourceAt(into)) != null
    }

    fun toggleKey() {
        pause()
        val ms = positionMs
        layer?.let {
            layerEdit { l ->
                val near = Poses.near(l.poses, ms)
                if (near == null) l.copy(poses = Poses.put(l.poses, l.at(ms).pose(ms)))
                else if (l.poses.size == 1) l.at(ms).copy(poses = emptyList())
                else l.copy(poses = l.poses - near)
            }
            return
        }
        val c = clip ?: return
        val into = intoClip(c) ?: return
        clipEdit {
            val at = it.sourceAt(into)
            val near = Poses.near(it.poses, at)
            if (near == null) it.copy(poses = Poses.put(it.poses, it.poseAt(into).copy(atMs = at)))
            else if (it.poses.size == 1) it.copy(poses = emptyList(), place = near) else it.copy(poses = it.poses - near)
        }
    }

    /** Moves the chosen clip or layer. Animated ones get or update a keyframe at the playhead. */
    fun nudge(dx: Float, dy: Float, zoom: Float, turn: Float) {
        if (panel == Panel.FOLLOW && layer?.kind != LayerKind.COVER) {
            target = target.copy(x = (target.x + dx).coerceIn(0f, 1f), y = (target.y + dy).coerceIn(0f, 1f), w = (target.w * zoom).coerceIn(0.04f, 1f), h = (target.h * zoom).coerceIn(0.04f, 1f))
            return
        }
        if (panel == Panel.MASK) {
            val c = clip
            val l = layer?.at(positionMs)
            // The mask belongs to the picture, so it moves at the picture's own scale.
            val k = if (c != null) intoClip(c)?.let { c.poseAt(it).size } ?: 1f else l?.size ?: return
            val ky = if (c != null) k else k / (l!!.shape.coerceAtLeast(0.05f)) * project.aspect
            setMask { it.copy(x = (it.x + dx / k).coerceIn(-0.2f, 1.2f), y = (it.y + dy / ky).coerceIn(-0.2f, 1.2f), size = (it.size * zoom).coerceIn(0.05f, 3f), rotation = it.rotation + turn) }
            return
        }
        val now = spot()
        if (now == null) { place(dx, dy, zoom, turn); return }
        // The finger's own path is kept, so that something held to a line lets go again after a short pull.
        val r = (raw ?: now).let { it.copy(x = it.x + dx, y = it.y + dy, rotation = it.rotation + turn) }
        raw = r
        val onX = abs(r.x - 0.5f) < 0.014f
        val onY = abs(r.y - 0.5f) < 0.010f
        val quarter = (r.rotation / 90f).roundToInt() * 90f
        guides = onX to onY
        place((if (onX) 0.5f else r.x) - now.x, (if (onY) 0.5f else r.y) - now.y, zoom, (if (abs(r.rotation - quarter) < 3f) quarter else r.rotation) - now.rotation)
    }

    /** Where the thing being dragged is, or null when it has no lines to catch on. */
    private fun spot(): Pose? {
        layer?.let { l -> return if (l.kind == LayerKind.COVER) null else l.at(positionMs).pose(0) }
        val c = clip ?: return null
        return if (panel == Panel.ZOOM) intoClip(c)?.let { c.poseAt(it) } else null
    }

    fun startDrag() { raw = null }
    fun endDrag() { raw = null; guides = false to false }

    private fun place(dx: Float, dy: Float, zoom: Float, turn: Float) {
        val ms = positionMs
        val l = layer
        if (l != null && l.caption && l.poses.isEmpty()) {
            // Captions sit in one place, so moving one moves them all.
            styleEdit("place") { it.copy(x = (it.x + dx).coerceIn(0f, 1f), y = (it.y + dy).coerceIn(0f, 1f), size = (it.size * zoom).coerceIn(0.02f, 0.4f), rotation = it.rotation + turn) }
            return
        }
        if (l != null) {
            layerEdit("place") {
                if (it.kind == LayerKind.COVER) it.copy(
                    x = (it.x + dx).coerceIn(0f, 1f), y = (it.y + dy).coerceIn(0f, 1f),
                    coverW = (it.coverW * zoom).coerceIn(0.03f, 1.5f), coverH = (it.coverH * zoom).coerceIn(0.03f, 1.5f),
                    // Moving a face cover shifts its whole path.
                    keys = it.keys.map { k -> k.copy(x = k.x + dx, y = k.y + dy, w = k.w * zoom, h = k.h * zoom) },
                ) else it.placed(ms) { p ->
                    p.copy(x = (p.x + dx).coerceIn(-0.3f, 1.3f), y = (p.y + dy).coerceIn(-0.3f, 1.3f), size = (p.size * zoom).coerceIn(0.02f, 4f), rotation = p.rotation + turn)
                }
            }
            return
        }
        val c = clip ?: return
        if (panel != Panel.ZOOM) return
        val into = intoClip(c) ?: return
        clipEdit("place") { it.placed(into) { p -> p.copy(x = (p.x + dx).coerceIn(-0.5f, 1.5f), y = (p.y + dy).coerceIn(-0.5f, 1.5f), size = (p.size * zoom).coerceIn(0.2f, 8f), rotation = p.rotation + turn) } }
    }

    // ---- Timeline drags, with snapping ----------------------------------------------------

    enum class Edge { BODY, START, END }

    fun grab() { pause(); held = project; lastKey = null }
    fun letGo() { held = null; snapLine = null; lastKey = null }

    private fun snapped(ms: Long, points: List<Long>, reach: Long): Long = (Snap.to(ms, points, reach) ?: ms).also { snapLine = Snap.to(ms, points, reach) }

    /** Moves what was grabbed by [by] milliseconds from where it started. [reach] is how close counts as touching. */
    fun dragLayer(id: String, edge: Edge, by: Long, reach: Long) {
        val from = held ?: return
        val l = from.layers.find { it.id == id } ?: return
        val total = from.durationMs
        val points = Snap.points(from, positionMs, id)
        edit("drag$id") { p ->
            p.updateLayer(id) {
                when (edge) {
                    Edge.BODY -> {
                        val span = l.endMs - l.startMs
                        val start = l.startMs + by
                        val pull = Snap.shift(start, start + span, points, reach)
                        snapLine = pull?.let { d -> Snap.to(start + d, points, 1) ?: (start + d + span) }
                        l.shifted((start + (pull ?: 0)).coerceIn(0, max(0, total - span)) - l.startMs)
                    }
                    Edge.START -> {
                        val least = if (l.kind == LayerKind.VIDEO) max(0, l.startMs - l.trimMs) else 0
                        val s = snapped(l.startMs + by, points, reach).within(least, l.endMs - 200)
                        l.copy(startMs = s, trimMs = if (l.kind == LayerKind.VIDEO) l.trimMs + s - l.startMs else 0)
                    }
                    Edge.END -> {
                        val most = if (l.kind == LayerKind.VIDEO) min(total, l.startMs + l.sourceMs - l.trimMs) else total
                        l.copy(endMs = snapped(l.endMs + by, points, reach).coerceIn(l.startMs + 200, max(l.startMs + 200, most)))
                    }
                }
            }
        }
    }

    fun dragSound(id: String, edge: Edge, by: Long, reach: Long) {
        val from = held ?: return
        val s = from.sounds.find { it.id == id } ?: return
        val total = from.durationMs
        val points = Snap.points(from, positionMs, id)
        edit("drag$id") { p ->
            p.updateSound(id) {
                when (edge) {
                    Edge.BODY -> {
                        val at = s.atMs + by
                        val pull = Snap.shift(at, at + s.durationMs, points, reach)
                        snapLine = pull?.let { d -> Snap.to(at + d, points, 1) ?: (at + d + s.durationMs) }
                        s.copy(atMs = (at + (pull ?: 0)).coerceIn(0, max(0, total - 200)))
                    }
                    Edge.START -> {
                        val at = snapped(s.atMs + by, points, reach).within(max(0, s.atMs - s.startMs), s.atMs + s.durationMs - min(200, s.durationMs))
                        s.copy(atMs = at, startMs = s.startMs + at - s.atMs)
                    }
                    Edge.END -> s.copy(endMs = s.startMs + (snapped(s.atMs + s.durationMs + by, points, reach) - s.atMs).within(min(200, s.durationMs), s.sourceMs - s.startMs))
                }
            }
        }
    }

    fun dragClip(id: String, edge: Edge, by: Long, reach: Long) {
        val from = held ?: return
        val i = from.clips.indexOfFirst { it.id == id }
        val c = from.clips.getOrNull(i) ?: return
        val start = from.clipStart(i)
        // The clip's own edges move with it, so they are not worth snapping to.
        val own = setOf(start, start + c.durationMs)
        val points = Snap.points(from, positionMs, id).filter { it !in own }
        val rate = c.sourceSpanMs.toDouble() / c.durationMs
        edit("drag$id") { p ->
            p.updateClip(id) {
                if (edge == Edge.END) {
                    val length = snapped(start + c.durationMs + by, points, reach) - start
                    c.copy(endMs = (c.startMs + (length * rate).toLong()).within(c.startMs + Project.MIN_CLIP_MS, c.sourceMs))
                } else if (c.isImage) c.copy(endMs = (c.endMs - by).within(Project.MIN_CLIP_MS, c.sourceMs))
                else c.copy(startMs = (c.startMs + (by * rate).toLong()).coerceIn(0, max(0, c.endMs - Project.MIN_CLIP_MS)))
            }
        }
    }

    fun reorder(from: Int, to: Int) {
        val id = project.clips.getOrNull(from)?.id ?: return
        edit { it.moveClip(from, to) }
        pick = Pick.OfClip(id)
        seek(project.clipStart(project.clips.indexOfFirst { it.id == id }))
    }

    /** Cuts whatever is chosen, or else the clip under the playhead. */
    fun split() {
        val ms = positionMs
        val l = layer
        val s = sound
        if (l != null || s != null) {
            val from = l?.startMs ?: s!!.atMs
            val to = l?.endMs ?: (s!!.atMs + if (s.loop) project.durationMs - s.atMs else s.durationMs)
            if (ms < from + 100 || ms > to - 100) { message = "Move the playhead over it first, away from its ends."; return }
            val second = newId()
            if (l != null) edit { p ->
                val b = l.copy(id = second, startMs = ms, trimMs = if (l.kind == LayerKind.VIDEO) l.trimMs + ms - l.startMs else l.trimMs, words = l.words.filter { it.startMs >= ms }, motion = LayerMotion.NONE)
                p.copy(layers = p.layers.flatMap { if (it.id == l.id) listOf(it.copy(endMs = ms, words = it.words.filter { w -> w.startMs < ms }, motionOut = LayerMotion.NONE), b) else listOf(it) })
            } else edit { p ->
                val used = (ms - s!!.atMs)
                if (s.loop && used >= s.durationMs) p.copy(sounds = p.sounds.flatMap { if (it.id == s.id) splitLoop(s, ms, second) else listOf(it) })
                else p.copy(sounds = p.sounds.flatMap { if (it.id == s.id) listOf(it.copy(endMs = it.startMs + used, loop = false, fadeOutMs = 0), it.copy(id = second, startMs = it.startMs + used, atMs = ms, loop = false, fadeInMs = 0)) else listOf(it) })
            }
            pick = if (l != null) Pick.OfLayer(second) else Pick.OfSound(second)
            return
        }
        val before = project.clips.size
        edit { it.splitAt(ms) }
        if (project.clips.size == before) message = "Move the playhead further into the clip to split it."
        else pick = Pick.OfClip(project.clips[project.clipIndexAt(ms)].id)
    }

    /** A repeating sound is cut at the nearest start of a repeat, so both halves still begin on the beat. */
    private fun splitLoop(s: Sound, ms: Long, second: String): List<Sound> {
        val rounds = (ms - s.atMs) / s.durationMs
        val at = s.atMs + rounds * s.durationMs
        return List(rounds.toInt()) { i -> s.copy(id = if (i == 0) s.id else newId(), atMs = s.atMs + i * s.durationMs, loop = false, fadeInMs = if (i == 0) s.fadeInMs else 0, fadeOutMs = 0) } +
            s.copy(id = second, atMs = at, fadeInMs = 0)
    }

    // ---- Newer tools ----------------------------------------------------------------------

    /** Chooses the clip under the playhead and returns it. */
    fun takeClip(): Clip? = project.clips.getOrNull(project.clipIndexAt(positionMs))?.also { pick = Pick.OfClip(it.id) }

    private fun kept(f: File) = Uri.fromFile(keep(app.filesDir, f)).toString()
    fun steadied(id: String, r: MotionTools.Rendered) {
        val file = kept(r.file)
        edit { p -> p.updateClip(id) { it.steadiedAs(file, r.lengthMs, r.hasSound) } }
        message = "Steadied. The picture was enlarged by ${((r.zoom - 1) * 100).roundToInt()}% to hide the moving edges."
    }
    fun smoothed(id: String, r: MotionTools.Rendered) {
        val file = kept(r.file)
        edit { p -> p.updateClip(id) { it.smoothedAs(file, r.lengthMs, r.fps, r.hasSound) } }
        message = "Done. New frames now fill the gaps in the slow motion."
    }
    fun unrender() = clipEdit { it.unrendered() }

    fun followed(id: String, path: List<CoverKey>, atMs: Long, scale: Boolean) {
        if (path.size < 3) { message = "It was lost straight away. Try a larger box around something with clear edges."; return }
        val l = project.layers.find { it.id == id } ?: return
        edit { p -> p.updateLayer(id) { MotionTools.attach(it, path, atMs, scale) } }
        // It is lost for good when it leaves the picture, and that's worth saying.
        val end = path.last().atMs
        message = if (end < l.endMs - 400 && end < project.durationMs - 400) "Followed until ${clock(end, true)}, where it was lost from view." else "It now follows along."
        panel = null
    }

    fun addEffect(change: (Layer) -> Layer) {
        val l = layer
        if (l?.kind == LayerKind.FX) { layerEdit { change(it) }; return }
        addLayer { a, b -> change(Layer(kind = LayerKind.FX, startMs = a, endMs = b, shadow = false)) }
    }

    fun addTitle(t: TextStyles.Title) {
        val total = project.durationMs
        val from = if (total - positionMs < 1000) max(0, total - 3000) else positionMs
        val made = TextStyles.title(t, from, min(total, from + 3000)).filter { it.endMs > it.startMs }
        edit { it.copy(layers = it.layers + made) }
        made.firstOrNull()?.let { pick = Pick.OfLayer(it.id) }
        panel = null
    }

    /** Moves the chosen layer in front of or behind all the others. */
    fun restack(front: Boolean) {
        val l = layer ?: return
        edit { p -> p.copy(layers = p.layers.filter { it.id != l.id }.let { if (front) it + l else listOf(l) + it }) }
    }

    /** Puts the clip's own sound on a track of its own. */
    fun detachSound() {
        val c = clip ?: return
        if (!c.hasAudio) return
        if (!c.steady || c.speed != 1f) { message = "Set the clip back to normal speed first."; return }
        val s = Sound(uri = c.uri, name = "Clip sound", sourceMs = c.sourceMs, startMs = c.startMs, endMs = c.endMs, atMs = project.clipStart(project.clips.indexOf(c)), volume = if (c.volume > 0) c.volume else 1f, denoise = c.denoise, voice = c.voice, vocals = c.vocals, isVoice = true)
        edit { p -> p.updateClip(c.id) { it.copy(volume = 0f) }.let { it.copy(sounds = it.sounds + s) } }
        pick = Pick.OfSound(s.id)
    }

    private var copied by mutableStateOf<Clip?>(null)
    val canPaste get() = copied != null && copied?.id != clip?.id
    fun copyLook() { copied = clip; message = "Copied. Choose another clip and tap Paste look." }
    fun pasteLook() {
        val from = copied ?: return
        clipEdit { it.copy(look = from.look, lookStrength = from.lookStrength, adjust = from.adjust, curves = from.curves, bands = from.bands, lut = from.lut, fx = from.fx, fxStrength = from.fxStrength, mask = from.mask) }
    }

    val allMuted get() = project.clips.filter { it.hasAudio }.let { it.isNotEmpty() && it.all { c -> c.volume <= 0f } }
    fun muteAll() { val mute = !allMuted; edit { p -> p.copy(clips = p.clips.map { if (it.hasAudio) it.copy(volume = if (mute) 0f else 1f) else it }) } }

    var busy by mutableStateOf<String?>(null)
        private set

    fun findBeats() = scope.launch {
        val s = sound ?: return@launch
        pause()
        busy = "Listening for the beat"
        try {
            val found = withContext(Dispatchers.Default) { Beats.find(Pcm.mono16k(app, Uri.parse(Sounds.resolve(app, s.uri)))) }
            if (found.isEmpty()) message = "No steady beat was found."
            else { edit { p -> p.updateSound(s.id) { it.copy(beats = found) } }; message = "${Beats.tempo(found)} beats a minute. Clips and layers now snap to them." }
        } catch (e: CancellationException) { throw e } catch (e: Exception) { message = "That sound couldn't be read." } finally { busy = null }
    }

    fun cutToBeats(every: Int) {
        val s = sound ?: return
        val before = project.durationMs
        edit { p -> p.cutToBeats(s.beatsAt(p.durationMs), every) }
        message = if (project.durationMs == before) "The cuts are already on the beat." else "Every cut now lands on a beat."
    }

    /** Levels, contrast and colour, set from the frame on show. */
    fun autoAdjust() = scope.launch {
        val c = clip ?: return@launch
        val into = intoClip(c)?.coerceIn(0, c.durationMs - 1) ?: 0
        val b = withContext(Dispatchers.IO) { if (c.isImage) runCatching { MediaProbe.loadBitmap(app, Uri.parse(c.uri), 320) }.getOrNull() else MediaProbe.frame(app, Uri.parse(c.uri), c.sourceAt(into), maxSide = 320) }
        if (b == null) message = "That frame couldn't be read." else { val a = Grades.auto(b); edit { p -> p.updateClip(c.id) { it.copy(adjust = a) } } }
    }

    suspend fun addSpeech(speaker: Speaker, text: String, person: String?, rate: Float, pitch: Float) {
        busy = "Reading it out"
        try {
            val f = speaker.say(app, text, person, rate, pitch)
            val s = MediaProbe.sound(app, Uri.fromFile(f), min(positionMs, max(0, project.durationMs - 500)), voice = true).copy(name = text.trim().take(24))
            edit { it.copy(sounds = it.sounds + s) }
            pick = Pick.OfSound(s.id)
            panel = null
        } catch (e: CancellationException) { throw e } catch (e: Exception) { message = e.message } finally { busy = null }
    }

    fun clipEdit(key: String? = null, change: (Clip) -> Clip) { val c = clip ?: return; edit(key?.let { it + c.id }) { it.updateClip(c.id, change) } }
    fun layerEdit(key: String? = null, change: (Layer) -> Layer) { val l = layer ?: return; edit(key?.let { it + l.id }) { it.updateLayer(l.id, change) } }
    fun soundEdit(key: String? = null, change: (Sound) -> Sound) { val s = sound ?: return; edit(key?.let { it + s.id }) { it.updateSound(s.id, change) } }

    /** Changes how a layer looks. For a caption, that means every caption. */
    fun styleEdit(key: String? = null, change: (Layer) -> Layer) {
        val l = layer ?: return
        if (l.caption) edit(key?.let { it + "captions" }) { p -> p.copy(layers = p.layers.map { if (it.caption) change(it) else it }) }
        // Size and opacity can be animated, so they go through the keyframe at the playhead.
        else layerEdit(key) { if (it.poses.isEmpty()) change(it) else it.placed(positionMs, change) }
    }

    fun addLayer(make: (from: Long, to: Long) -> Layer) {
        val total = project.durationMs
        // Near the end there is no room after the playhead, so the layer covers the last moments instead.
        val from = if (total - positionMs < 1000) max(0, total - 3000) else positionMs
        val l = make(from, min(total, from + 3000))
        edit { it.copy(layers = it.layers + l) }
        pick = Pick.OfLayer(l.id)
    }

    fun addBuiltIn(item: Sounds.Item) {
        val music = item.bpm > 0
        val s = Sound(
            uri = com.androedit.model.Template.BUILT_IN + item.id, name = item.name, sourceMs = item.ms, atMs = if (music) 0 else min(positionMs, max(0, project.durationMs - 200)),
            loop = music, volume = if (music) 0.7f else 1f, fadeOutMs = if (music) 1_000 else 0,
        )
        edit { it.copy(sounds = it.sounds + s) }
        pick = Pick.OfSound(s.id)
    }

    /** Swaps in fresh captions, or restyles the ones that are there. */
    fun setCaptions(captions: List<Layer>) {
        edit { it.copy(layers = it.layers.filter { l -> !l.caption } + captions) }
        pick = null
        message = if (captions.isEmpty()) "No speech was found." else "Check the captions for mistakes. Tap one to edit it."
    }
    val hasCaptions get() = project.layers.any { it.caption }

    fun addSound(uri: Uri, voice: Boolean = false, atMs: Long = 0) = scope.launch {
        try {
            val s = MediaProbe.sound(app, uri, atMs, voice)
            edit { it.copy(sounds = it.sounds + s) }
            pick = Pick.OfSound(s.id)
            panel = Panel.SOUND
        } catch (e: CancellationException) { throw e } catch (e: Exception) { message = e.message }
    }

    fun loadPeaks(uri: String) {
        if (peaks.containsKey(uri)) return
        peaks[uri] = FloatArray(0)
        scope.launch { peaks[uri] = QuickTools.peaks(app, Uri.parse(withContext(Dispatchers.IO) { Sounds.resolve(app, uri) }), 600) }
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
