package org.gospelhymns.jukebox.data

import android.content.Context
import android.icu.text.Transliterator
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.TranslatorOptions
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

enum class BioStatus { Ready, Unavailable }

data class TranslatedBio(
    val paragraphs: List<String>,
    val status: BioStatus,
)

/**
 * Translates an English hymnal.net bio on this device and keeps the Traditional
 * Chinese text in the app's files. The model is downloaded when needed, not shipped.
 */
class BioTranslator(context: Context) {
    private val cacheFile = File(context.filesDir, "bio-translations.json")
    private val json = Json { ignoreUnknownKeys = true }
    private val cache = linkedMapOf<String, String>()
    private val toTraditional = runCatching { Transliterator.getInstance("Hans-Hant") }.getOrNull()
    private val client by lazy {
        Translation.getClient(
            TranslatorOptions.Builder()
                .setSourceLanguage(TranslateLanguage.ENGLISH)
                .setTargetLanguage(TranslateLanguage.CHINESE)
                .build(),
        )
    }

    init {
        if (cacheFile.exists()) {
            runCatching { json.decodeFromString<Map<String, String>>(cacheFile.readText()) }
                .getOrNull()?.let { cache.putAll(it) }
        }
    }

    fun cached(englishParagraphs: List<String>): List<String>? {
        if (englishParagraphs.isEmpty()) return emptyList()
        val translated = englishParagraphs.map { cache[it] ?: return null }
        return translated
    }

    suspend fun translate(englishParagraphs: List<String>): TranslatedBio {
        if (englishParagraphs.isEmpty()) return TranslatedBio(emptyList(), BioStatus.Ready)
        cached(englishParagraphs)?.let { return TranslatedBio(it, BioStatus.Ready) }
        return try {
            downloadModel()
            val translated = englishParagraphs.map { paragraph ->
                cache[paragraph] ?: toTraditional(client.translate(paragraph).await())
                    .also { cache[paragraph] = it }
            }
            persist()
            TranslatedBio(translated, BioStatus.Ready)
        } catch (_: Exception) {
            TranslatedBio(emptyList(), BioStatus.Unavailable)
        }
    }

    private suspend fun downloadModel() {
        client.downloadModelIfNeeded(DownloadConditions.Builder().build()).await()
    }

    private fun toTraditional(simplified: String): String {
        return toTraditional?.transliterate(simplified) ?: simplified
    }

    private fun persist() {
        cacheFile.writeText(json.encodeToString(cache))
    }
}

private suspend fun <T> com.google.android.gms.tasks.Task<T>.await(): T {
    return suspendCancellableCoroutine { continuation ->
        addOnSuccessListener { result -> continuation.resume(result) }
        addOnFailureListener { error -> continuation.resumeWithException(error) }
        addOnCanceledListener { continuation.cancel() }
    }
}
