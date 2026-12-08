package org.gospelhymns.jukebox.data

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.gospelhymns.jukebox.AudioMix
import java.util.UUID

private val Context.libraryDataStore by preferencesDataStore(name = "library")

@Serializable
data class HymnTag(val id: String, val name: String)

@Serializable
data class FavoriteHymn(val number: Int, val tagIds: List<String> = emptyList())

@Serializable
data class LibrarySnapshot(
    val preferredMix: String = AudioMix.Vocal.name,
    val tags: List<HymnTag> = emptyList(),
    val favorites: List<FavoriteHymn> = emptyList(),
    val wifiOnly: Boolean = true,
) {
    fun mix(): AudioMix = runCatching { AudioMix.valueOf(preferredMix) }.getOrDefault(AudioMix.Vocal)

    fun isFavorite(number: Int): Boolean = favorites.any { it.number == number }

    fun tagsFor(number: Int): List<HymnTag> {
        val ids = favorites.firstOrNull { it.number == number }?.tagIds.orEmpty()
        return tags.filter { it.id in ids }
    }
}

class LibraryStore(context: Context) {
    private val dataStore = context.libraryDataStore
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val key = stringPreferencesKey("snapshot")

    val library: Flow<LibrarySnapshot> = dataStore.data.map { prefs ->
        prefs[key]?.let { runCatching { json.decodeFromString<LibrarySnapshot>(it) }.getOrNull() }
            ?: LibrarySnapshot()
    }

    suspend fun setPreferred(mix: AudioMix) = update { it.copy(preferredMix = mix.name) }

    suspend fun setWifiOnly(wifiOnly: Boolean) = update { it.copy(wifiOnly = wifiOnly) }

    suspend fun setFavorite(number: Int, favorite: Boolean) = update { current ->
        if (!favorite) {
            current.copy(favorites = current.favorites.filterNot { it.number == number })
        } else if (current.isFavorite(number)) {
            current
        } else {
            current.copy(favorites = (current.favorites + FavoriteHymn(number)).sortedBy { it.number })
        }
    }

    suspend fun setHymnTags(number: Int, tagIds: List<String>) = update { current ->
        val kept = tagIds.distinct().filter { id -> current.tags.any { it.id == id } }
        val without = current.favorites.filterNot { it.number == number }
        current.copy(favorites = (without + FavoriteHymn(number, kept)).sortedBy { it.number })
    }

    suspend fun createTag(name: String): String? {
        val trimmed = name.trim()
        if (trimmed.isBlank()) return null
        var created: String? = null
        update { current ->
            current.tags.firstOrNull { it.name.equals(trimmed, ignoreCase = true) }?.let {
                created = it.id
                return@update current
            }
            val id = UUID.randomUUID().toString()
            created = id
            current.copy(tags = current.tags + HymnTag(id, trimmed))
        }
        return created
    }

    suspend fun renameTag(id: String, name: String) = update { current ->
        val trimmed = name.trim()
        if (trimmed.isBlank()) current
        else current.copy(tags = current.tags.map { if (it.id == id) it.copy(name = trimmed) else it })
    }

    suspend fun deleteTag(id: String) = update { current ->
        current.copy(
            tags = current.tags.filterNot { it.id == id },
            favorites = current.favorites.map { fav -> fav.copy(tagIds = fav.tagIds.filterNot { it == id }) },
        )
    }

    private suspend fun update(block: (LibrarySnapshot) -> LibrarySnapshot) {
        dataStore.edit { prefs ->
            val current = prefs[key]?.let { runCatching { json.decodeFromString<LibrarySnapshot>(it) }.getOrNull() }
                ?: LibrarySnapshot()
            prefs[key] = json.encodeToString(block(current))
        }
    }
}
