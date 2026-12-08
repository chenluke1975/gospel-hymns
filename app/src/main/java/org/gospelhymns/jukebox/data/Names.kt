package org.gospelhymns.jukebox.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.util.concurrent.ConcurrentHashMap

internal fun hasHan(text: String): Boolean {
    return text.any { Character.UnicodeScript.of(it.code) == Character.UnicodeScript.HAN }
}

@Serializable
internal data class StoredName(
    val chinese: String? = null,
    val english: String? = null,
)

/** Chinese only when a hymnal.net page actually gave a Han-script name. */
class NameDirectory(private val file: File) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val byKey = ConcurrentHashMap<String, StoredName>()

    init {
        if (file.exists()) {
            runCatching {
                json.decodeFromString<Map<String, StoredName>>(file.readText())
            }.getOrNull()?.let { byKey.putAll(it) }
        }
    }

    fun remember(left: String, right: String) {
        val a = left.trim()
        val b = right.trim()
        if (a.isBlank() || b.isBlank() || isUnknownCredit(a) || isUnknownCredit(b)) return
        val chinese: String
        val english: String
        when {
            hasHan(a) && !hasHan(b) -> {
                chinese = a
                english = b
            }
            hasHan(b) && !hasHan(a) -> {
                chinese = b
                english = a
            }
            else -> return
        }
        val stored = StoredName(chinese, english)
        var changed = false
        for (key in listOf(english.lowercase(), chinese)) {
            if (byKey.put(key, stored) != stored) changed = true
        }
        if (changed) persist()
    }

    fun display(name: String): String {
        val trimmed = name.trim()
        if (trimmed.isBlank()) return trimmed
        val known = byKey[trimmed] ?: byKey[trimmed.lowercase()]
        val chinese = known?.chinese?.takeIf { hasHan(it) } ?: trimmed.takeIf { hasHan(it) }
        val english = known?.english?.takeIf { it.isNotBlank() && !hasHan(it) }
            ?: trimmed.takeIf { !hasHan(it) }
        return when {
            !chinese.isNullOrBlank() && !english.isNullOrBlank() && chinese != english -> "$chinese　$english"
            !chinese.isNullOrBlank() -> chinese
            !english.isNullOrBlank() -> english
            else -> trimmed
        }
    }

    private fun persist() {
        file.parentFile?.mkdirs()
        file.writeText(json.encodeToString(byKey.toMap()))
    }
}

@Serializable
internal data class StoredBio(val paragraphs: List<String> = emptyList())

/** English bios copied from a hymnal.net page the device already opened. */
class AuthorBios(private val file: File) {
    private val json = Json { ignoreUnknownKeys = true }
    private val byName = ConcurrentHashMap<String, StoredBio>()

    init {
        if (file.exists()) {
            runCatching { json.decodeFromString<Map<String, StoredBio>>(file.readText()) }
                .getOrNull()?.let { byName.putAll(it) }
        }
    }

    fun remember(subject: String, paragraphs: List<String>) {
        val name = subject.trim()
        val body = paragraphs.map { it.trim() }.filter { it.isNotBlank() }
        if (name.isBlank() || body.isEmpty()) return
        if (byName.put(name, StoredBio(body)) == StoredBio(body)) return
        file.parentFile?.mkdirs()
        file.writeText(json.encodeToString(byName.toMap()))
    }

    fun paragraphs(name: String): List<String> = byName[name.trim()]?.paragraphs.orEmpty()
}

internal fun splitParagraphs(text: String): List<String> {
    return text.split(Regex("\\n\\s*\\n")).map { it.trim() }.filter { it.isNotBlank() }
}
