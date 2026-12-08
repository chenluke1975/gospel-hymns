package org.gospelhymns.jukebox.data

import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext
import okhttp3.Request
import org.gospelhymns.jukebox.AudioMix
import java.io.File
import java.util.Locale

/** True for an MP3 or M4A header. HTML and other error pages are not audio. */
internal fun isAudioHeader(bytes: ByteArray): Boolean {
    if (bytes.size < 3) return false
    if (bytes[0] == 'I'.code.toByte() && bytes[1] == 'D'.code.toByte() && bytes[2] == '3'.code.toByte()) return true
    if (bytes.size >= 2 && bytes[0] == 0xFF.toByte() && (bytes[1].toInt() and 0xE0) == 0xE0) return true
    if (bytes.size >= 8 && String(bytes, 4, 4, Charsets.US_ASCII) == "ftyp") return true
    return false
}

internal fun formatBytes(bytes: Long): String {
    if (bytes < 1024) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024) return String.format(Locale.US, "%.0f KB", kb)
    return String.format(Locale.US, "%.1f MB", kb / 1024.0)
}

/** Completed audio files in app-private storage. Partial downloads stay as .part. */
internal class AudioFiles(private val dir: File) {
    init {
        dir.mkdirs()
        dir.listFiles()?.filter { it.name.endsWith(".part") }?.forEach { it.delete() }
    }

    fun location(number: Int, mix: AudioMix): File = File(dir, "$number-${mix.name.lowercase()}.mp3")

    fun part(number: Int, mix: AudioMix): File = File(dir, "$number-${mix.name.lowercase()}.mp3.part")

    fun ready(number: Int, mix: AudioMix): File? {
        val file = location(number, mix)
        return file.takeIf { it.isFile && it.length() >= MIN_BYTES }
    }

    fun readyAny(number: Int): Boolean = AudioMix.entries.any { ready(number, it) != null }

    fun bytes(): Long {
        val files = dir.listFiles() ?: return 0L
        return files.filter { it.isFile && !it.name.endsWith(".part") }.sumOf { it.length() }
    }

    fun clear() {
        dir.listFiles()?.forEach { it.delete() }
    }

    fun commitPart(number: Int, mix: AudioMix, part: File, minBytes: Long = MIN_BYTES): Boolean {
        if (!part.isFile || part.length() < minBytes) {
            part.delete()
            return false
        }
        val header = ByteArray(8)
        val read = part.inputStream().use { it.read(header) }
        if (read < 3 || !isAudioHeader(header)) {
            part.delete()
            return false
        }
        val dest = location(number, mix)
        if (dest.exists()) dest.delete()
        if (!part.renameTo(dest)) {
            part.copyTo(dest, overwrite = true)
            part.delete()
        }
        return dest.isFile && dest.length() >= minBytes
    }

    fun deleteIfInside(uri: Uri) {
        if (uri.scheme != "file") return
        val path = uri.path ?: return
        val file = File(path)
        if (file.parentFile?.absolutePath == dir.absolutePath) file.delete()
    }

    companion object {
        const val MIN_BYTES = 8_192L
    }
}

/**
 * Saves a hymn's audio with the same client that received the playback key.
 * Files stay on this device. Nothing is added to the install package.
 */
class AudioLibrary(
    dir: File,
    private val keys: AudioKeyClient,
) {
    private val files = AudioFiles(dir)
    private val gate = Mutex()
    private val revisions = MutableStateFlow(0)
    val revision: StateFlow<Int> = revisions

    fun ready(number: Int, mix: AudioMix): File? = files.ready(number, mix)

    fun readyAny(number: Int): Boolean = files.readyAny(number)

    fun bytes(): Long = files.bytes()

    fun clear() {
        files.clear()
        revisions.value += 1
    }

    fun deleteUri(uri: Uri) {
        files.deleteIfInside(uri)
        revisions.value += 1
    }

    /** Downloads the preferred recording first, then the other one when its address is already known. */
    suspend fun ensure(hymn: HymnDetail, first: AudioMix): Boolean {
        val order = if (first == AudioMix.Vocal) {
            listOf(AudioMix.Vocal, AudioMix.Instrumental)
        } else {
            listOf(AudioMix.Instrumental, AudioMix.Vocal)
        }
        var fetched = false
        for ((index, mix) in order.withIndex()) {
            val remote = remoteUrl(hymn, mix) ?: continue
            if (files.ready(hymn.number, mix) != null) continue
            if (index > 0 && fetched) delay(BETWEEN_FILES_MS)
            if (download(hymn.number, mix, remote)) fetched = true
        }
        return fetched
    }

    private suspend fun download(number: Int, mix: AudioMix, remote: String): Boolean = withContext(Dispatchers.IO) {
        gate.withLock {
            if (files.ready(number, mix) != null) return@withLock false
            val part = files.part(number, mix)
            try {
                val signed = keys.sign(remote)
                val request = Request.Builder()
                    .url(signed)
                    .header("User-Agent", BROWSER_UA)
                    .header("Referer", "https://www.hymnal.net/")
                    .header("Accept", "audio/mpeg,audio/mp4,*/*")
                    .build()
                val call = keys.httpClient.newCall(request)
                coroutineContext.job.invokeOnCompletion { call.cancel() }
                call.execute().use { response ->
                    if (!response.isSuccessful) error("audio ${response.code}")
                    val body = response.body ?: error("empty audio")
                    part.outputStream().use { out -> body.byteStream().copyTo(out) }
                }
                if (!files.commitPart(number, mix, part)) error("not audio")
                revisions.value += 1
                true
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                part.delete()
                throw cancelled
            } catch (_: Exception) {
                part.delete()
                false
            }
        }
    }

    private fun remoteUrl(hymn: HymnDetail, mix: AudioMix): String? = when (mix) {
        AudioMix.Vocal -> hymn.vocal()
        AudioMix.Instrumental -> hymn.instrumental()
    }

    companion object {
        private const val BETWEEN_FILES_MS = 400L
    }
}
