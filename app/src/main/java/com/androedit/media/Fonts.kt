package com.androedit.media

import android.content.Context
import android.graphics.Typeface
import android.net.Uri
import com.androedit.model.newId
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/** Bundled fonts, all under open licences, plus the user's own. */
object Fonts {
    data class Item(val id: String, val label: String)

    val bundled = listOf(
        Item("asset:anton", "Anton"), Item("asset:bebas", "Bebas"), Item("asset:archivo", "Archivo"), Item("asset:marker", "Marker"), Item("asset:bangers", "Bangers"),
        Item("asset:righteous", "Righteous"), Item("asset:pacifico", "Pacifico"), Item("asset:caveat", "Caveat"), Item("asset:playfair", "Playfair"), Item("asset:abril", "Abril"),
        Item("asset:cinzel", "Cinzel"), Item("asset:shrikhand", "Shrikhand"), Item("asset:monoton", "Monoton"), Item("asset:orbitron", "Orbitron"), Item("asset:pixel", "Pixel"),
        Item("asset:baloo", "Baloo বাংলা"), Item("asset:hind", "Hind हिन्दी"),
    )
    private val heavy = setOf("caveat", "playfair", "cinzel", "orbitron", "baloo")
    private val cache = ConcurrentHashMap<String, Typeface>()

    private fun folder(context: Context) = File(context.filesDir, "fonts").apply { mkdirs() }
    fun mine(context: Context): List<Item> = folder(context).listFiles().orEmpty().sortedBy { it.lastModified() }.map { Item(Uri.fromFile(it).toString(), it.nameWithoutExtension.substringAfter('_')) }

    fun typeface(context: Context, id: String): Typeface = cache.getOrPut(id) {
        runCatching {
            if (id.startsWith("asset:")) {
                val name = id.removePrefix("asset:")
                Typeface.Builder(context.assets, "fonts/$name.ttf").apply { if (name in heavy) setFontVariationSettings("'wght' 700") }.build()
            } else Typeface.createFromFile(Uri.parse(id).path)
        }.getOrNull() ?: Typeface.DEFAULT_BOLD
    }

    fun import(context: Context, uri: Uri): Item {
        val name = MediaProbe.name(context, uri).substringBeforeLast('.').filter { it.isLetterOrDigit() || it in " -" }.trim().take(24).ifEmpty { "Font" }
        val out = File(folder(context), "${newId().take(8)}_$name.ttf")
        context.contentResolver.openInputStream(uri)?.use { i -> out.outputStream().use { i.copyTo(it) } } ?: throw IOException("That file couldn't be opened.")
        // Android doesn't complain about a broken font until it's drawn, so its header is checked.
        val head = out.inputStream().use { s -> ByteArray(4).also { s.read(it) } }
        val fine = head.contentEquals(byteArrayOf(0, 1, 0, 0)) || head.decodeToString() in setOf("OTTO", "true", "ttcf")
        if (!fine || runCatching { Typeface.createFromFile(out) }.getOrNull() == null) { out.delete(); throw IOException("That isn't a font file. Pick a .ttf or .otf file.") }
        return Item(Uri.fromFile(out).toString(), name)
    }
}
