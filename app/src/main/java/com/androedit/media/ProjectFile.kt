package com.androedit.media

import android.content.Context
import android.net.Uri
import com.androedit.model.Project
import com.androedit.model.Template
import com.androedit.model.newId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** A project with all its files in one place, for backups and for moving to another phone. */
object ProjectFile {
    private val json = Json { ignoreUnknownKeys = true }
    private const val HEAD = "project.json"

    suspend fun save(context: Context, project: Project, to: Uri, onProgress: (Float) -> Unit) = withContext(Dispatchers.IO) {
        val opened = MediaVault.open(context, project)
        if (opened.missing.isNotEmpty()) throw IOException("Some files in this project can't be found, so it can't be backed up.")
        val files = opened.project.files.filter { !it.startsWith(Template.BUILT_IN) }.toList()
        val names = files.mapIndexed { i, u -> u to "media/$i" }.toMap()
        val out = context.contentResolver.openOutputStream(to, "wt") ?: throw IOException("That place can't be written to.")
        ZipOutputStream(out.buffered()).use { z ->
            z.setLevel(1)  // video doesn't get smaller, so time isn't spent on trying
            z.putNextEntry(ZipEntry(HEAD))
            z.write(json.encodeToString(Project.serializer(), opened.project.withFiles { names[it] ?: it }).toByteArray())
            files.forEachIndexed { i, u ->
                z.putNextEntry(ZipEntry(names.getValue(u)))
                (context.contentResolver.openInputStream(Uri.parse(u)) ?: throw IOException("One of the files couldn't be read.")).use { s ->
                    val buffer = ByteArray(1 shl 18)
                    while (true) { ensureActive(); val n = s.read(buffer); if (n < 0) break; z.write(buffer, 0, n) }
                }
                onProgress((i + 1f) / files.size)
            }
        }
    }

    suspend fun open(context: Context, from: Uri): Project = withContext(Dispatchers.IO) {
        val folder = File(context.filesDir, "clips").apply { mkdirs() }
        val made = HashMap<String, File>()
        try {
            var text: String? = null
            val input = context.contentResolver.openInputStream(from) ?: throw IOException("That file couldn't be opened.")
            ZipInputStream(input.buffered()).use { z ->
                while (true) {
                    ensureActive()
                    val e = z.nextEntry ?: break
                    if (e.name == HEAD) text = z.readBytes().decodeToString()
                    // Names are never used as paths, so a crafted file can't write anywhere else.
                    else if (Regex("media/\\d{1,5}").matches(e.name)) {
                        val f = File(folder, "import_${newId()}")
                        made[e.name] = f
                        f.outputStream().use { z.copyTo(it, 1 shl 18) }
                    }
                }
            }
            val project = runCatching { json.decodeFromString(Project.serializer(), text!!) }.getOrNull() ?: throw IOException("That isn't an AndroEdit backup.")
            val outside = project.files.filter { it !in made && !it.startsWith(Template.BUILT_IN) }
            if (project.clips.isEmpty() || outside.isNotEmpty()) throw IOException("This backup is incomplete.")
            project.withFiles { made[it]?.let { f -> Uri.fromFile(f).toString() } ?: it }.copy(id = newId())
        } catch (e: Throwable) { made.values.forEach { it.delete() }; throw e }
    }
}
