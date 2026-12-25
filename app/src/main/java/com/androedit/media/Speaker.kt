package com.androedit.media

import android.content.Context
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.IOException
import java.util.Locale

/** Reads text aloud with the voices already on the phone. */
class Speaker private constructor(private val tts: TextToSpeech) {
    data class Person(val id: String, val label: String, val language: String)

    /** Voices that work without the internet. */
    val people: List<Person> by lazy {
        val all = runCatching { tts.voices }.getOrNull().orEmpty().filter { !it.isNetworkConnectionRequired && TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in it.features.orEmpty() }
        val here = Locale.getDefault().language
        all.groupBy { it.locale.displayLanguage }.flatMap { (language, voices) ->
            voices.sortedWith(compareBy<Voice>({ it.locale.displayCountry }, { -it.quality }, { it.name })).mapIndexed { i, v ->
                Person(v.name, listOf(v.locale.displayCountry, "voice ${i + 1}").filter { it.isNotEmpty() }.joinToString(", "), language)
            }
        }.sortedWith(compareBy({ p -> all.first { it.name == p.id }.locale.language != here }, { it.language }))
    }

    suspend fun say(context: Context, text: String, person: String?, rate: Float, pitch: Float): File = withContext(Dispatchers.IO) {
        val words = text.trim().take(TextToSpeech.getMaxSpeechInputLength() - 1)
        if (words.isEmpty()) throw IOException("Write something to read first.")
        person?.let { id -> tts.voices?.firstOrNull { it.name == id }?.let { tts.voice = it } }
        tts.setSpeechRate(rate)
        tts.setPitch(pitch)
        val out = File(File(context.filesDir, "clips").apply { mkdirs() }, "speech_${com.androedit.model.newId()}.wav")
        val done = CompletableDeferred<Unit>()
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String?) = Unit
            override fun onDone(id: String?) { done.complete(Unit) }
            @Deprecated("Deprecated in Java") override fun onError(id: String?) { done.completeExceptionally(IOException("The voice couldn't read that. Try another one.")) }
            override fun onError(id: String?, code: Int) { done.completeExceptionally(IOException("The voice couldn't read that (error $code). Try another one.")) }
        })
        try {
            if (tts.synthesizeToFile(words, Bundle(), out, "say") != TextToSpeech.SUCCESS) throw IOException("The voice couldn't start.")
            withTimeoutOrNull(120_000) { done.await() } ?: throw IOException("The voice took too long to answer.")
            if (out.length() < 100) throw IOException("The voice made no sound. It may not know this language.")
            out
        } catch (e: Throwable) { out.delete(); throw e }
    }

    fun close() = tts.shutdown()

    companion object {
        suspend fun open(context: Context): Speaker {
            val ready = CompletableDeferred<Int>()
            val tts = withContext(Dispatchers.Main) { TextToSpeech(context.applicationContext) { ready.complete(it) } }
            if ((withTimeoutOrNull(12_000) { ready.await() } ?: TextToSpeech.ERROR) != TextToSpeech.SUCCESS) {
                tts.shutdown()
                throw IOException("This phone has no text-to-speech voice. You can install one, such as Google's Speech Services, and try again.")
            }
            return Speaker(tts)
        }
    }
}
