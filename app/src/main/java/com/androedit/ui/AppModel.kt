package com.androedit.ui

import android.app.Application
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.androedit.RenderService
import com.androedit.media.Exporter
import com.androedit.media.Gallery
import com.androedit.media.MediaProbe
import com.androedit.media.MediaVault
import com.androedit.media.ProjectFile
import com.androedit.model.Project
import com.androedit.model.Template
import com.androedit.model.newId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.io.File

enum class Task(val title: String, val action: String) {
    TRIM("Quick trim", "Trim"), COMPRESS("Compress", "Compress"), SOUND("Save the sound", "Save sound"),
    GIF("Video to GIF", "Make GIF"), REVERSE("Reverse", "Reverse"), FRAMES("Grab a frame", "Save this frame")
}

enum class HomeTab(val label: String) { EDIT("Edit"), TEMPLATES("Templates"), FILES("Files") }

sealed interface Screen {
    data object Home : Screen
    data class Editor(val project: Project, val panel: Panel? = null) : Screen
    /** [clipId] is set when the cleaned video should go back into the open project. */
    data class Clean(val uri: Uri, val clipId: String? = null) : Screen
    data class Convert(val uri: Uri, val task: Task) : Screen
    data class Collage(val uris: List<Uri>) : Screen
    data class Photo(val uri: Uri) : Screen
    data class UseTemplate(val template: Template) : Screen
}

class Finished(val uri: Uri, val kind: Gallery.Kind, val note: String? = null)

data class RenderState(val title: String, val progress: Float = 0f, val finished: Finished? = null, val error: String? = null, val startedAt: Long = System.currentTimeMillis())

class AppModel(app: Application) : AndroidViewModel(app) {
    val stack = mutableStateListOf<Screen>(Screen.Home)
    var homeTab by mutableStateOf(HomeTab.EDIT)
    val drafts = mutableStateListOf<Project>()
    val templates = mutableStateListOf<Template>()
    var render by mutableStateOf<RenderState?>(null)
        private set
    var message by mutableStateOf<String?>(null)
    var opening by mutableStateOf(false)
        private set
    /** A cleaned or reversed clip on its way back to the editor. */
    var replacement by mutableStateOf<Pair<String, Uri>?>(null)

    private var job: Job? = null
    private val saving = Mutex()
    private val savedAt = HashMap<String, Long>()
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }
    private val folder = File(app.filesDir, "projects").apply { mkdirs() }
    private val templateFolder = File(app.filesDir, "templates").apply { mkdirs() }

    init {
        viewModelScope.launch(Dispatchers.IO) {
            Exporter.clearTemp(app)
            val found = folder.listFiles { f -> f.extension == "json" }.orEmpty()
                .mapNotNull { runCatching { json.decodeFromString<Project>(it.readText()) }.getOrNull() }
                .sortedByDescending { it.updatedAt }
            val mine = templateFolder.listFiles { f -> f.extension == "json" }.orEmpty().sortedByDescending { it.lastModified() }
                .mapNotNull { runCatching { json.decodeFromString<Template>(it.readText()) }.getOrNull() }
            withContext(Dispatchers.Main) { drafts.addAll(found) }
            val ready = mine + Template.builtIn
            withContext(Dispatchers.Main) { templates.addAll(ready) }
            MediaVault.tidy(app, found)
            com.androedit.media.Art.all(app)  // read ahead, so the sticker panel opens at once
        }
    }

    fun open(screen: Screen) { stack += screen }
    fun back() { if (stack.size > 1) stack.removeAt(stack.lastIndex) }

    fun newProject(uris: List<Uri>, panel: Panel? = null) {
        if (uris.isEmpty() || opening) return
        opening = true
        viewModelScope.launch {
            val clips = uris.mapNotNull { uri ->
                try { MediaProbe.clip(getApplication(), uri) } catch (e: CancellationException) { throw e } catch (e: Exception) { null }
            }
            opening = false
            if (clips.size < uris.size) message = if (clips.isEmpty()) "Android couldn't open that file." else "Some files couldn't be opened and were left out."
            if (clips.isNotEmpty()) open(Screen.Editor(Project(name = "Edit ${drafts.size + 1}", clips = clips), panel))
        }
    }

    fun fillTemplate(template: Template, uris: List<Uri>) {
        if (uris.isEmpty() || opening) return
        opening = true
        viewModelScope.launch {
            val media = uris.mapNotNull { uri -> try { MediaProbe.clip(getApplication(), uri) } catch (e: CancellationException) { throw e } catch (e: Exception) { null } }
            opening = false
            if (media.isEmpty()) { message = "Android couldn't open those files."; return@launch }
            if (stack.last() is Screen.UseTemplate) back()
            open(Screen.Editor(template.fill(media).copy(name = "${template.name} ${drafts.size + 1}")))
        }
    }

    fun saveTemplate(project: Project, name: String) {
        val t = Template.from(project, name.trim().ifEmpty { "My template" })
        templates.add(0, t)
        message = "Saved. You'll find it under Templates on the home screen."
        viewModelScope.launch(Dispatchers.IO) { File(templateFolder, "${t.id}.json").writeText(json.encodeToString(Template.serializer(), t)) }
    }

    fun deleteTemplate(t: Template) {
        templates.remove(t)
        viewModelScope.launch(Dispatchers.IO) { File(templateFolder, "${t.id}.json").delete() }
    }

    fun saveDraft(project: Project) {
        val stamped = project.copy(updatedAt = System.currentTimeMillis())
        drafts.removeAll { it.id == project.id }
        if (project.clips.isEmpty()) return
        drafts.add(0, stamped)
        viewModelScope.launch(Dispatchers.IO) {
            val target = File(folder, "${stamped.id}.json")
            val temp = File(folder, "${stamped.id}.tmp")
            // One after another, and never an older version over a newer one.
            saving.withLock {
                if ((savedAt[stamped.id] ?: 0) > stamped.updatedAt) return@withLock
                savedAt[stamped.id] = stamped.updatedAt
                runCatching { temp.writeText(json.encodeToString(Project.serializer(), stamped)); temp.renameTo(target) }
            }
        }
    }

    fun duplicateDraft(project: Project) = saveDraft(project.copy(id = newId(), name = "${project.name} copy"))
    fun renameDraft(project: Project, name: String) = saveDraft(project.copy(name = name))

    fun backUp(project: Project, to: Uri) = start("Backing up ${project.name}") { p ->
        ProjectFile.save(getApplication(), project, to, p)
        message = "Backed up. Keep the file somewhere safe, such as your cloud drive."
        null
    }

    fun openBackup(from: Uri) = start("Opening the backup") {
        val p = ProjectFile.open(getApplication(), from)
        saveDraft(p)
        open(Screen.Editor(p))
        null
    }

    fun deleteDraft(project: Project) {
        drafts.removeAll { it.id == project.id }
        viewModelScope.launch(Dispatchers.IO) { saving.withLock { savedAt[project.id] = System.currentTimeMillis(); File(folder, "${project.id}.json").delete() } }
    }

    /** Runs one long job at a time, in a scope that survives leaving the screen. */
    fun start(title: String, block: suspend ((Float) -> Unit) -> Finished?) {
        if (job?.isActive == true) return
        val context = getApplication<Application>()
        render = RenderState(title)
        RenderService.start(context, title)
        job = viewModelScope.launch {
            var shown = -1
            try {
                val result = block { p ->
                    viewModelScope.launch {
                        render?.let { if (it.finished == null && it.error == null) render = it.copy(progress = p) }
                        val percent = (p * 100).toInt()
                        if (percent / 5 != shown / 5) { shown = percent; RenderService.update(context, title, percent) }
                    }
                }
                render = if (result == null) null else render?.copy(progress = 1f, finished = result)
            } catch (e: CancellationException) {
                render = null
                throw e
            } catch (e: OutOfMemoryError) {
                render = render?.copy(error = "The phone ran out of memory. Try a shorter clip or a smaller area.")
            } catch (e: Exception) {
                render = render?.copy(error = e.message ?: "Something went wrong.")
            } finally { RenderService.stop(context) }
        }
    }

    /** Lets go of what was learnt about a video. Off the main thread, because a preview may still be using it. */
    fun free(study: com.androedit.media.RegionRemover.Study) { viewModelScope.launch(Dispatchers.Default + kotlinx.coroutines.NonCancellable) { study.close() } }

    fun cancelRender() { job?.cancel(); render = null }
    fun dismissRender() { if (job?.isActive != true) render = null }
}
