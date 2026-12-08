package org.gospelhymns.jukebox

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.work.WorkInfo
import androidx.work.WorkManager
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.gospelhymns.jukebox.data.AudioKeyClient
import org.gospelhymns.jukebox.data.AudioLibrary
import org.gospelhymns.jukebox.data.formatBytes
import org.gospelhymns.jukebox.data.AuthorBios
import org.gospelhymns.jukebox.data.BioStatus
import org.gospelhymns.jukebox.data.BioTranslator
import org.gospelhymns.jukebox.data.Catalog
import org.gospelhymns.jukebox.data.HymnDetail
import org.gospelhymns.jukebox.data.LibrarySnapshot
import org.gospelhymns.jukebox.data.LibraryStore
import org.gospelhymns.jukebox.data.NameDirectory
import org.gospelhymns.jukebox.data.resolvePreferredMix
import org.gospelhymns.jukebox.data.splitParagraphs
import org.gospelhymns.jukebox.data.HymnRepository
import org.gospelhymns.jukebox.data.LyricSyncProgress
import org.gospelhymns.jukebox.data.LyricSyncWorker
import org.gospelhymns.jukebox.data.OfflinePackWorker
import org.gospelhymns.jukebox.player.PlayerHolder
import org.gospelhymns.jukebox.ui.Zh

enum class LyricMode { Chinese, English, Both }

enum class AudioMix { Vocal, Instrumental }

data class AuthorBioUi(
    val name: String = "",
    val english: List<String> = emptyList(),
    val chinese: List<String> = emptyList(),
    val catalogNote: String = "",
    val status: BioStatus = BioStatus.Ready,
    val loading: Boolean = false,
)

data class PackProgress(
    val done: Int = 0,
    val total: Int = 0,
    val current: Int? = null,
    val running: Boolean = false,
    val waitingWifi: Boolean = false,
    val note: String? = null,
)

data class PlayerUiState(
    val number: Int = 1,
    val numberInput: String = "1",
    val hymn: HymnDetail? = null,
    val loading: Boolean = false,
    val offline: Boolean = false,
    val error: String? = null,
    val toast: String? = null,
    val lyricMode: LyricMode = LyricMode.Both,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val isPlaying: Boolean = false,
    val seeking: Boolean = false,
    val audioMix: AudioMix = AudioMix.Vocal,
    val mixNote: String? = null,
)

class MainViewModel(app: Application) : AndroidViewModel(app) {
    private val gospel = app as GospelApp
    val catalog: Catalog = gospel.catalog
    private val repository: HymnRepository = gospel.repository
    private val player: PlayerHolder = gospel.playerHolder
    private val audioKeys: AudioKeyClient = gospel.audioKeys
    private val audioLibrary: AudioLibrary = gospel.audioLibrary
    private val names: NameDirectory = gospel.names
    private val authorBios: AuthorBios = gospel.authorBios
    private val libraryStore = LibraryStore(app)
    private val bioTranslator = BioTranslator(app)
    var library = androidx.compose.runtime.mutableStateOf(LibrarySnapshot())
        private set
    var nameRevision = androidx.compose.runtime.mutableIntStateOf(0)
        private set
    var bioText = androidx.compose.runtime.mutableStateOf(AuthorBioUi())
        private set
    var returnToAuthor = androidx.compose.runtime.mutableStateOf<String?>(null)
        private set

    var state = androidx.compose.runtime.mutableStateOf(PlayerUiState())
        private set
    var lyricSync = androidx.compose.runtime.mutableStateOf(LyricSyncProgress(0, 0, null, false, null))
        private set
    var pack = androidx.compose.runtime.mutableStateOf(PackProgress())
        private set
    var audioRevision = androidx.compose.runtime.mutableIntStateOf(0)
        private set

    private var streamRetry = 0
    private var openToken = 0
    var returnToCategory = androidx.compose.runtime.mutableStateOf(false)
        private set
    var highlightNumber = androidx.compose.runtime.mutableStateOf<Int?>(null)
        private set
    var openCategoryId = androidx.compose.runtime.mutableStateOf<String?>(null)
        private set
    var categoryScrollIndex = androidx.compose.runtime.mutableIntStateOf(0)
        private set
    var categoryScrollOffset = androidx.compose.runtime.mutableIntStateOf(0)
        private set

    init {
        player.onError = {
            viewModelScope.launch {
                val uri = player.player.currentMediaItem?.localConfiguration?.uri
                if (uri != null && uri.scheme == "file") audioLibrary.deleteUri(uri)
                recoverPlayback()
            }
        }
        refreshLyricSync()
        viewModelScope.launch {
            audioLibrary.revision.collect { audioRevision.intValue = it }
        }
        viewModelScope.launch {
            libraryStore.library.collect { library.value = it }
        }
        viewModelScope.launch {
            WorkManager.getInstance(getApplication()).getWorkInfosForUniqueWorkFlow(LyricSyncWorker.NAME).collect { infos ->
                val info = infos.firstOrNull()
                val running = info?.state == WorkInfo.State.RUNNING || info?.state == WorkInfo.State.ENQUEUED
                val saved = info?.progress?.getInt("saved", -1)?.takeIf { it >= 0 } ?: repository.lyricsSavedCount()
                val total = info?.progress?.getInt("total", 0)?.takeIf { it > 0 } ?: repository.lyricLibrarySize()
                val current = info?.progress?.getInt("current", -1)?.takeIf { it >= 0 }
                val waiting = info?.state == WorkInfo.State.ENQUEUED
                lyricSync.value = LyricSyncProgress(
                    saved = saved,
                    total = total,
                    current = current,
                    running = running,
                    note = if (waiting && saved < total) "等待網路連線後繼續" else null,
                )
            }
        }
        viewModelScope.launch {
            WorkManager.getInstance(getApplication()).getWorkInfosForUniqueWorkFlow(OfflinePackWorker.NAME).collect { infos ->
                val info = infos.firstOrNull()
                val stateName = info?.state
                val active = stateName == WorkInfo.State.RUNNING ||
                    stateName == WorkInfo.State.ENQUEUED ||
                    stateName == WorkInfo.State.BLOCKED
                val waiting = library.value.wifiOnly &&
                    (stateName == WorkInfo.State.ENQUEUED || stateName == WorkInfo.State.BLOCKED)
                pack.value = PackProgress(
                    done = info?.progress?.getInt("done", 0) ?: 0,
                    total = info?.progress?.getInt("total", 0) ?: 0,
                    current = info?.progress?.getInt("current", -1)?.takeIf { it >= 0 },
                    running = active,
                    waitingWifi = waiting,
                    note = info?.progress?.getString("note")?.takeIf { it.isNotBlank() },
                )
            }
        }
        viewModelScope.launch {
            while (isActive) {
                val duration = player.player.duration
                val position = player.player.currentPosition.coerceAtLeast(0L)
                val playing = player.isActive()
                val current = state.value
                if (!current.seeking) {
                    state.value = current.copy(
                        positionMs = position,
                        durationMs = if (duration > 0) duration else 0L,
                        isPlaying = playing,
                    )
                }
                delay(250)
            }
        }
    }

    fun openNumber(raw: Int, autoplay: Boolean) {
        returnToAuthor.value = null
        if (!catalog.contains(raw) && raw !in 1..780 && raw !in 1001..1006) {
            state.value = state.value.copy(error = Zh.invalidNumber)
            return
        }
        val token = ++openToken
        val switching = player.player.currentMediaItem?.mediaId != raw.toString()
        if (autoplay && switching) player.player.pause()
        viewModelScope.launch {
            if (token != openToken) return@launch
            state.value = state.value.copy(
                number = raw,
                numberInput = raw.toString(),
                loading = true,
                error = null,
                offline = false,
            )
            try {
                val loaded = repository.open(raw)
                if (token != openToken) return@launch
                nameRevision.intValue += 1
                val choice = resolvePreferredMix(
                    library.value.mix(),
                    loaded.detail.vocal() != null,
                    loaded.detail.instrumental() != null,
                )
                state.value = state.value.copy(
                    hymn = loaded.detail,
                    loading = false,
                    offline = loaded.fromCache,
                    error = if (loaded.fromCache) Zh.offline else null,
                    audioMix = choice.mix,
                    mixNote = choice.note,
                )
                if (autoplay) playLoaded(loaded.detail, token)
            } catch (_: Exception) {
                if (token != openToken) return@launch
                state.value = state.value.copy(loading = false, hymn = null, error = Zh.network)
            }
        }
    }

    fun submitNumber(autoplay: Boolean) {
        val raw = state.value.numberInput.trim().toIntOrNull()
        if (raw == null) {
            state.value = state.value.copy(error = Zh.invalidNumber)
            return
        }
        openNumber(raw, autoplay)
    }

    fun onNumberInput(value: String) {
        state.value = state.value.copy(numberInput = value.filter { it.isDigit() }.take(4))
    }

    fun previous() = step(-1)

    fun next() = step(1)

    private fun step(delta: Int) {
        val target = catalog.step(state.value.number, delta)
        if (target == state.value.number) return
        openNumber(target, autoplay = state.value.isPlaying || player.isActive())
    }

    fun togglePlay() {
        val hymn = state.value.hymn
        if (hymn == null || hymn.number != state.value.number) {
            submitNumber(autoplay = true)
            return
        }
        if (player.isActive()) {
            player.toggle()
            return
        }
        viewModelScope.launch { playLoaded(hymn) }
    }

    fun onSeek(positionMs: Long) {
        state.value = state.value.copy(seeking = true, positionMs = positionMs)
    }

    fun finishSeek() {
        player.seekTo(state.value.positionMs)
        state.value = state.value.copy(seeking = false)
    }

    fun setLyricMode(mode: LyricMode) {
        state.value = state.value.copy(lyricMode = mode)
    }

    fun clearCache() {
        WorkManager.getInstance(getApplication()).cancelUniqueWork(LyricSyncWorker.NAME)
        repository.clearCache()
        refreshLyricSync()
        LyricSyncWorker.enqueue(getApplication(), replace = true)
        state.value = state.value.copy(toast = Zh.cacheCleared)
    }

    fun retryLyricDownload() {
        LyricSyncWorker.enqueue(getApplication(), replace = true)
    }

    fun openHymnFromCategory(number: Int, scrollIndex: Int, scrollOffset: Int) {
        categoryScrollIndex.intValue = scrollIndex
        categoryScrollOffset.intValue = scrollOffset
        highlightNumber.value = number
        openCategoryId.value = catalog.place(number)?.categoryId
        returnToCategory.value = true
        returnToAuthor.value = null
        openNumber(number, autoplay = true)
    }

    fun showCategoryOfCurrentHymn() {
        val number = state.value.number
        val place = catalog.place(number) ?: return
        openCategoryId.value = place.categoryId
        highlightNumber.value = number
        categoryScrollIndex.intValue = catalog.rowIndex(place.categoryId, number)
        categoryScrollOffset.intValue = 0
        returnToCategory.value = false
    }

    fun finishReturnToCategory() {
        returnToCategory.value = false
    }

    private fun refreshLyricSync() {
        lyricSync.value = LyricSyncProgress(
            saved = repository.lyricsSavedCount(),
            total = repository.lyricLibrarySize(),
            current = null,
            running = false,
            note = null,
        )
    }

    fun setAudioMix(mix: AudioMix) {
        val hymn = state.value.hymn ?: return
        val choice = resolvePreferredMix(mix, hymn.vocal() != null, hymn.instrumental() != null)
        if (choice.mix != mix) {
            state.value = state.value.copy(mixNote = choice.note ?: Zh.noAudio)
            return
        }
        viewModelScope.launch { libraryStore.setPreferred(mix) }
        state.value = state.value.copy(audioMix = mix, error = null, mixNote = null)
        val url = when (mix) {
            AudioMix.Vocal -> hymn.vocal()
            AudioMix.Instrumental -> hymn.instrumental()
        } ?: return
        if (state.value.isPlaying || player.isActive()) {
            viewModelScope.launch { startPlayback(hymn, url) }
        }
    }

    fun displayName(name: String): String {
        nameRevision.intValue
        return names.display(name)
    }

    fun displaySearchDetail(detail: String, number: Int): String {
        val credit = catalog.credit(number) ?: return detail
        val people = (credit.lyricists + credit.composers).map { it.name }
        val parts = detail.split("、").map { it.trim() }.filter { it.isNotBlank() }
        if (parts.isEmpty() || parts.any { part -> part !in people && !people.any { it.equals(part, true) } }) return detail
        return parts.joinToString("、") { displayName(it) }
    }

    fun toggleFavorite(number: Int) {
        val next = !library.value.isFavorite(number)
        viewModelScope.launch { libraryStore.setFavorite(number, next) }
    }

    fun assignTags(number: Int, tagIds: List<String>) {
        viewModelScope.launch { libraryStore.setHymnTags(number, tagIds) }
    }

    fun createTag(name: String, onCreated: (String) -> Unit = {}) {
        viewModelScope.launch {
            libraryStore.createTag(name)?.let { id -> onCreated(id) }
        }
    }

    fun renameTag(id: String, name: String) {
        viewModelScope.launch { libraryStore.renameTag(id, name) }
    }

    fun deleteTag(id: String) {
        viewModelScope.launch { libraryStore.deleteTag(id) }
    }

    fun openHymnFromAuthor(number: Int, author: String) {
        openNumber(number, autoplay = true)
        returnToAuthor.value = author
        returnToCategory.value = false
    }

    fun finishReturnToAuthor() {
        returnToAuthor.value = null
    }

    fun prepareAuthor(name: String) {
        viewModelScope.launch {
            bioText.value = AuthorBioUi(name = name, loading = true)
            if (authorBios.paragraphs(name).isEmpty()) {
                val number = catalog.author(name)?.hymns?.firstOrNull()?.number
                if (number != null) runCatching { repository.open(number) }
                nameRevision.intValue += 1
            }
            if (bioText.value.name != name) return@launch
            val live = authorBios.paragraphs(name)
            if (live.isEmpty()) {
                bioText.value = AuthorBioUi(
                    name = name,
                    chinese = splitParagraphs(catalog.bio(name)),
                    catalogNote = Zh.bioCatalogOnly,
                    status = BioStatus.Ready,
                )
                return@launch
            }
            val cached = bioTranslator.cached(live)
            if (cached != null) {
                bioText.value = AuthorBioUi(name = name, english = live, chinese = cached, status = BioStatus.Ready)
                return@launch
            }
            bioText.value = AuthorBioUi(name = name, english = live, loading = true)
            val result = bioTranslator.translate(live)
            if (bioText.value.name != name) return@launch
            bioText.value = AuthorBioUi(
                name = name,
                english = live,
                chinese = result.paragraphs,
                status = result.status,
            )
        }
    }

    fun consumeToast() {
        state.value = state.value.copy(toast = null)
    }

    fun cachedHymns() = repository.cached()

    fun peekTitle(number: Int): String? = repository.peek(number)?.chineseTitle?.takeIf { it.isNotBlank() }

    fun peekFirstLine(number: Int): String? = repository.peek(number)?.firstLyricLine()

    private suspend fun playLoaded(hymn: HymnDetail, token: Int? = null) {
        val mix = state.value.audioMix
        val url = when (mix) {
            AudioMix.Vocal -> hymn.vocal() ?: hymn.instrumental()
            AudioMix.Instrumental -> hymn.instrumental() ?: hymn.vocal()
        }
        if (url.isNullOrBlank()) {
            state.value = state.value.copy(error = Zh.noAudio)
            return
        }
        streamRetry = 0
        startPlayback(hymn, url, token)
    }

    private suspend fun recoverPlayback(token: Int? = null) {
        if (token != null && token != openToken) return
        val number = state.value.number
        val hymn = state.value.hymn?.takeIf { it.number == number }
        if (streamRetry == 0 && hymn != null) {
            streamRetry = 1
            audioKeys.invalidate()
            val url = urlFor(hymn, state.value.audioMix)
            if (!url.isNullOrBlank()) {
                state.value = state.value.copy(error = null)
                startPlayback(hymn, url, token)
                return
            }
        }
        val instrumental = hymn?.instrumental()
        if (streamRetry < 2 && hymn != null && state.value.audioMix == AudioMix.Vocal && !instrumental.isNullOrBlank()) {
            streamRetry = 2
            state.value = state.value.copy(audioMix = AudioMix.Instrumental, error = null)
            startPlayback(hymn, instrumental, token)
            return
        }
        state.value = state.value.copy(error = Zh.playFailed)
    }

    private fun urlFor(hymn: HymnDetail, mix: AudioMix): String? = when (mix) {
        AudioMix.Vocal -> hymn.vocal() ?: hymn.instrumental()
        AudioMix.Instrumental -> hymn.instrumental() ?: hymn.vocal()
    }

    private suspend fun startPlayback(hymn: HymnDetail, url: String, token: Int? = null) {
        val mix = mixOf(hymn, url)
        val local = audioLibrary.ready(hymn.number, mix)
        if (local != null) {
            if (token != null && token != openToken) return
            player.play(hymn.number, hymn.chineseTitle, local.toURI().toString())
            viewModelScope.launch { runCatching { audioLibrary.ensure(hymn, mix) } }
            return
        }
        val playable = runCatching { audioKeys.sign(url) }.getOrElse {
            if (token != null && token != openToken) return
            recoverPlayback(token)
            return
        }
        if (token != null && token != openToken) return
        player.play(hymn.number, hymn.chineseTitle, playable)
        viewModelScope.launch { runCatching { audioLibrary.ensure(hymn, mix) } }
    }

    private fun mixOf(hymn: HymnDetail, url: String): AudioMix {
        return when {
            hymn.vocal() == url -> AudioMix.Vocal
            hymn.instrumental() == url -> AudioMix.Instrumental
            else -> state.value.audioMix
        }
    }

    fun isOfflineReady(number: Int): Boolean {
        audioRevision.intValue
        return repository.peek(number) != null && audioLibrary.readyAny(number)
    }

    fun downloadBytesLabel(): String = formatBytes(audioLibrary.bytes())

    fun setWifiOnly(wifiOnly: Boolean) {
        viewModelScope.launch { libraryStore.setWifiOnly(wifiOnly) }
    }

    fun downloadNumbers(numbers: List<Int>) {
        val list = numbers.distinct().sorted()
        if (list.isEmpty()) {
            state.value = state.value.copy(toast = Zh.nothingToDownload)
            return
        }
        OfflinePackWorker.enqueue(getApplication(), list.toIntArray(), library.value.wifiOnly)
    }

    fun cancelPack() {
        WorkManager.getInstance(getApplication()).cancelUniqueWork(OfflinePackWorker.NAME)
    }

    fun clearDownloads() {
        audioLibrary.clear()
        state.value = state.value.copy(toast = Zh.downloadsCleared)
    }
}
