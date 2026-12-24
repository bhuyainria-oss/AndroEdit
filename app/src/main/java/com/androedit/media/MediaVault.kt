package com.androedit.media

import android.content.Context
import android.net.Uri
import android.os.StatFs
import com.androedit.model.Project
import com.androedit.model.Template
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest

/**
 * Keeps a private copy of every file a draft uses, so deleting the original from the gallery doesn't break the draft.
 * The original is used while it exists; the copy steps in when it's gone.
 */
object MediaVault {
    private const val SPARE_BYTES = 1_500_000_000L
    private val lock = Mutex()

    private fun folder(context: Context) = File(context.filesDir, "vault").apply { mkdirs() }
    private fun prefs(context: Context) = context.getSharedPreferences("vault", Context.MODE_PRIVATE)
    fun enabled(context: Context) = prefs(context).getBoolean("on", true)
    fun setEnabled(context: Context, on: Boolean) = prefs(context).edit().putBoolean("on", on).apply()

    private fun slot(context: Context, uri: String): File {
        val hash = MessageDigest.getInstance("SHA-1").digest(uri.toByteArray()).joinToString("") { "%02x".format(it) }
        return File(folder(context), hash)
    }

    private fun isOurs(context: Context, uri: String) = uri.startsWith("file://" + context.filesDir.path) || uri.startsWith(Template.BUILT_IN)

    fun opens(context: Context, uri: String): Boolean {
        val u = Uri.parse(uri)
        if (u.scheme == "file") return File(u.path!!).length() > 0
        return runCatching { context.contentResolver.openFileDescriptor(u, "r")!!.use { it.statSize != 0L } }.getOrDefault(false)
    }

    /** Copies whatever [project] needs and doesn't have yet. Returns the number of files there was no room for. */
    suspend fun protect(context: Context, project: Project): Int = withContext(Dispatchers.IO) {
        if (!enabled(context)) return@withContext 0
        var skipped = 0
        for (uri in project.files) lock.withLock {
            ensureActive()
            if (isOurs(context, uri)) return@withLock
            val target = slot(context, uri)
            if (target.exists()) return@withLock
            val part = File(target.path + ".part")
            try {
                context.contentResolver.openFileDescriptor(Uri.parse(uri), "r")?.use { fd ->
                    if (StatFs(context.filesDir.path).availableBytes - fd.statSize < SPARE_BYTES) { skipped++; return@withLock }
                }
                context.contentResolver.openInputStream(Uri.parse(uri))?.use { i ->
                    part.outputStream().use { o ->
                        val buffer = ByteArray(1 shl 18)
                        while (true) { ensureActive(); val n = i.read(buffer); if (n < 0) break; o.write(buffer, 0, n) }
                    }
                    part.renameTo(target)
                }
            } catch (e: CancellationException) { throw e } catch (e: Exception) { /* already gone; the editor will ask for it */ } finally { part.delete() }
        }
        skipped
    }

    class Opened(val project: Project, val missing: Set<String>, val rescued: Int)

    /** Points the project at private copies of files whose originals are gone, and lists those that can't be found at all. */
    suspend fun open(context: Context, project: Project): Opened = withContext(Dispatchers.IO) {
        val swap = HashMap<String, String>()
        val missing = HashSet<String>()
        var rescued = 0
        for (uri in project.files) {
            if (uri.startsWith(Template.BUILT_IN) || opens(context, uri)) continue
            val copy = slot(context, uri)
            if (copy.exists()) {
                // A name of its own keeps it safe when the slot is tidied away.
                val kept = File(File(context.filesDir, "clips").apply { mkdirs() }, "kept_${copy.name}")
                if (kept.exists() || copy.renameTo(kept)) { swap[uri] = Uri.fromFile(kept).toString(); rescued++ }
            } else missing += uri
        }
        Opened(project.withFiles { swap[it] ?: it }, missing, rescued)
    }

    /** Deletes copies and rendered clips that no draft uses. */
    suspend fun tidy(context: Context, projects: List<Project>) = withContext(Dispatchers.IO) {
        lock.withLock {
            val used = projects.flatMap { it.files }.toSet()
            val slots = used.map { slot(context, it).name }.toSet()
            folder(context).listFiles()?.forEach { if (it.name !in slots) it.delete() }
            // Recent files may belong to an edit that hasn't been saved yet.
            val old = System.currentTimeMillis() - 24 * 3600_000L
            File(context.filesDir, "clips").listFiles()?.forEach { if (Uri.fromFile(it).toString() !in used && it.lastModified() < old) it.delete() }
        }
    }

    fun bytes(context: Context) = folder(context).listFiles()?.sumOf { it.length() } ?: 0L
    fun clear(context: Context) { folder(context).listFiles()?.forEach { it.delete() } }
}

/** The app's own sound effects and music. */
object Sounds {
    data class Item(val id: String, val name: String, val ms: Long, val bpm: Int)

    fun list(context: Context): List<Item> {
        val a = org.json.JSONArray(context.assets.open("sounds/index.json").use { it.readBytes().decodeToString() })
        return List(a.length()) { a.getJSONObject(it).run { Item(getString("id"), getString("name"), getLong("ms"), optInt("bpm")) } }
    }

    /** Media3 and Android's own readers both understand a real file, so sounds are unpacked on first use. */
    fun file(context: Context, id: String): File {
        val f = File(File(context.filesDir, "sounds").apply { mkdirs() }, "$id.m4a")
        if (f.length() == 0L) {
            val part = File(f.path + ".part")
            context.assets.open("sounds/$id.m4a").use { i -> part.outputStream().use { i.copyTo(it) } }
            part.renameTo(f)
        }
        return f
    }

    fun resolve(context: Context, uri: String): String =
        if (uri.startsWith(Template.BUILT_IN)) Uri.fromFile(file(context, uri.removePrefix(Template.BUILT_IN))).toString() else uri
}
