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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.max
import kotlin.math.min

enum class Panel {
    CUT, SPEED, VOLUME, CROP, TURN, LOOKS, ADJUST, EFFECTS, TRANSITION, CANVAS, TEXT, STYLE, MOTION, STICKER, COVER, SOUND, VOICE,
    ZOOM, CUTOUT, OVERLAY, CAPTIONS, LIBRARY, TEMPLATE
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
    private var guardJob: Job? = null
    private val stage = Stage(initial)

    /** Files that can't be found. Their clips show a placeholder until they are replaced. */
    var missing by mutableStateOf<Set<String>>(emptySet())
        private set

    /** Where the item being dragged has snapped to, for drawing a guide line. */
    var snapLine by mutableStateOf<Long?>(null)
        private set
    private var held: Project? = null
    private var lateAt = -1L
    private var lateTries = 0

    /** Goes up when a picture has been prepared in the background and should be drawn again. */
    var redraw by mutableIntStateOf(0)
        private set
    private var lastKey: String? = null
    private var lastEditAt = 0L

    init {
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

    /** What the player has to be rebuilt for. Everything else is either drawn by the editor or read live by the effects. */
    private fun structure(p: Project): Any = p.copy(
        name = "", updatedAt = 0,
        clips = p.clips.map { if (it.poses.isEmpty() && it.place == null) it else it.copy(poses = emptyList(), place = Pose(0)) },
        layers = p.layers.mapNotNull {
            when (it.kind) {
                LayerKind.COVER -> it
                LayerKind.VIDEO -> Layer(id = it.id, kind = it.kind, startMs = it.startMs, endMs = it.endMs, uri = it.uri, trimMs = it.trimMs, volume = it.volume)
                else -> null
            }
        },
    ) to missing

    private fun rebuild(now: Boolean = false) {
        val target = project
        val state = structure(target)
        fun live(p: Project) = p.layers.filter { it.kind == LayerKind.VIDEO } to p.clips.map { it.poses to it.place }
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
            val wasPlaying = p.playWhenReady
            try {
                val (w, h) = target.canvasSize(540)
                val composition = withContext(Dispatchers.Default) { Compositor.build(app, target, w, h, forPreview = true, stage = stage, missing = missing) }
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
            while (sent != positionMs || stale) {
                stale = false
                sent = positionMs
                // The player ignores a seek to where it already is, so a repeat lands one millisecond away.
                val to = if (sent != lastSeek) sent else if (sent > 0) sent - 1 else 1
                lastSeek = to
                player?.seekTo(to)
                delay(70)
            }
        }
    }
    private var stale = false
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
        if (l.kind != LayerKind.IMAGE || l.cutout.mode == KeyMode.NONE) return
        scope.launch {
            try { withContext(Dispatchers.Default) { painter.prepare(l) } } catch (e: CancellationException) { throw e } catch (e: Exception) { message = "The background couldn't be removed." }
            redraw++
        }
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
        layer?.let { l -> return if (l.kind == LayerKind.COVER || !l.visibleAt(positionMs)) null else Poses.near(l.poses, positionMs) != null }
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
                        val s = snapped(l.startMs + by, points, reach).coerceIn(least, l.endMs - 200)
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
                        val at = snapped(s.atMs + by, points, reach).coerceIn(max(0, s.atMs - s.startMs), s.atMs + s.durationMs - 200)
                        s.copy(atMs = at, startMs = s.startMs + at - s.atMs)
                    }
                    Edge.END -> s.copy(endMs = s.startMs + (snapped(s.atMs + s.durationMs + by, points, reach) - s.atMs).coerceIn(200, s.sourceMs - s.startMs))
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
                    c.copy(endMs = (c.startMs + (length * rate).toLong()).coerceIn(c.startMs + Project.MIN_CLIP_MS, c.sourceMs))
                } else if (c.isImage) c.copy(endMs = (c.endMs - by).coerceIn(Project.MIN_CLIP_MS, c.sourceMs))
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

    fun split() {
        val before = project.clips.size
        edit { it.splitAt(positionMs) }
        if (project.clips.size == before) message = "Move the playhead further into the clip to split it."
        else pick = Pick.OfClip(project.clips[project.clipIndexAt(positionMs)].id)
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

    fun loadPeaks(s: Sound) {
        if (peaks.containsKey(s.uri)) return
        peaks[s.uri] = FloatArray(0)
        scope.launch { peaks[s.uri] = QuickTools.peaks(app, Uri.parse(withContext(Dispatchers.IO) { Sounds.resolve(app, s.uri) }), 400) }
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
