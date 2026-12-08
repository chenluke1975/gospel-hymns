package org.gospelhymns.jukebox.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.Call
import okhttp3.Dns
import okhttp3.EventListener
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.util.concurrent.TimeUnit

private val AUDIO_PATH = Regex(
    """/(?:Hymns/[^?#]+\.(?:mp3|m4a)|a/[A-Za-z0-9_-]{40,160})(?:[?#]|$)""",
    RegexOption.IGNORE_CASE,
)

private val EXISTING_KEY = Regex("""([?&])hnak=[^&]*(&|$)""")

/** Same proof the hymn page sends with its playback-key request. */
internal fun audioProof(clientCode: String): String {
    val material = "hn|$clientCode|k7Q2"
    var hash = 0x811c9dc5L
    for (round in 0 until 97) {
        for (ch in material) {
            val mixed = hash.toInt() xor ch.code
            hash = (mixed.toLong() * 16777619L).toInt().toLong() and 0xffffffffL
        }
        val current = hash.toInt()
        hash = (current xor (current ushr 13) xor round).toLong() and 0xffffffffL
    }
    return hash.toString(36)
}

internal fun audioUrlNeedsKey(url: String): Boolean = AUDIO_PATH.containsMatchIn(url)

/** Attach hymnal.net's current playback key. Bare /a/ addresses are refused. */
internal fun signedAudioUrl(url: String, key: String?): String {
    if (key.isNullOrBlank() || !audioUrlNeedsKey(url)) return url
    val hashIndex = url.indexOf('#')
    val hash = if (hashIndex < 0) "" else url.substring(hashIndex)
    var base = if (hashIndex < 0) url else url.substring(0, hashIndex)
    base = EXISTING_KEY.replace(base) { match ->
        if (match.groupValues[2].isNotEmpty()) match.groupValues[1] else ""
    }.trimEnd('?', '&')
    val joiner = if ('?' in base) "&" else "?"
    return "$base$joiner" + "hnak=$key$hash"
}

/**
 * Later hymnal.net calls stay on the address that was issued the playback key.
 * The site rejects the stream when the player leaves from a different address.
 */
internal class HymnalDns(
    private val system: Dns = Dns.SYSTEM,
) : Dns {
    @Volatile var pinned: InetAddress? = null
        private set

    override fun lookup(hostname: String): List<InetAddress> {
        if (!hostname.equals(HYMNAL_HOST, ignoreCase = true)) return system.lookup(hostname)
        pinned?.let { return listOf(it) }
        return system.lookup(hostname)
    }

    fun pin(address: InetAddress) {
        if (pinned == null) pinned = address
    }
}

/**
 * Asks hymnal.net for the short-lived playback key its own page attaches to
 * a stream. The audio file is not stored. [httpClient] is the client the
 * player must use, so the audio request leaves from the same address.
 */
class AudioKeyClient internal constructor(
    dns: HymnalDns = HymnalDns(),
    val httpClient: OkHttpClient = hymnalClient(dns),
) {
    private val client = httpClient
    private val json = Json { ignoreUnknownKeys = true }
    private var clientCode: String? = null
    private var listener: String? = null
    private var token: String? = null
    private var expiresAtEpochSec: Long = 0L

    suspend fun sign(url: String): String = withContext(Dispatchers.IO) {
        synchronized(this@AudioKeyClient) { signBlocking(url) }
    }

    fun invalidate() {
        synchronized(this) {
            token = null
            expiresAtEpochSec = 0L
        }
    }

    private fun signBlocking(url: String): String {
        if (!audioUrlNeedsKey(url)) return url
        return signedAudioUrl(url, usableToken() ?: fetchToken())
    }

    private fun usableToken(): String? {
        val current = token ?: return null
        val now = System.currentTimeMillis() / 1000
        return if (now < expiresAtEpochSec - 600) current else null
    }

    private fun fetchToken(): String {
        repeat(3) {
            handshake()?.let { return it }
        }
        error("hymnal.net 沒有核發播放授權")
    }

    /** The challenge answer is only valid on the connection that issued it. */
    private fun handshake(): String? {
        var proof = clientCode?.let { "$it~${audioProof(it)}" } ?: "-"
        repeat(2) { attempt ->
            val body = post(proof)
            body.string("c")?.let { clientCode = it }
            body.string("l")?.let { listener = it }
            val mode = body.string("mode")
            val issued = body.string("q")
            if (!issued.isNullOrBlank() && mode != "need") {
                token = issued
                val now = System.currentTimeMillis() / 1000
                val ttl = body.long("ttl")
                val exp = body.long("exp")
                expiresAtEpochSec = if (ttl > 0) now + ttl else exp
                return issued
            }
            val code = clientCode
            if (mode == "need" && !code.isNullOrBlank() && attempt == 0) {
                proof = "$code~${audioProof(code)}"
            } else {
                return null
            }
        }
        return null
    }

    private fun post(proof: String): JsonObject {
        val request = Request.Builder()
            .url("https://www.hymnal.net/en/audio-key")
            .post(ByteArray(0).toRequestBody(null))
            .header("User-Agent", BROWSER_UA)
            .header("Referer", "https://www.hymnal.net/")
            .header("Origin", "https://www.hymnal.net")
            .header("Accept", "application/json")
            .header("X-Requested-With", "XMLHttpRequest")
            .header("X-Hn-Proof", proof)
            .apply {
                listener?.let { header("X-Hn-Listener", it) }
            }
            .build()
        client.newCall(request).execute().use { response ->
            val text = response.body?.string().orEmpty()
            if (!response.isSuccessful) error("audio-key ${response.code}")
            return json.parseToJsonElement(text).jsonObject
        }
    }

    private fun JsonObject.string(name: String) = this[name]?.jsonPrimitive?.contentOrNull

    private fun JsonObject.long(name: String) = this[name]?.jsonPrimitive?.longOrNull ?: 0L
}

private const val HYMNAL_HOST = "www.hymnal.net"

private fun hymnalClient(dns: HymnalDns): OkHttpClient = OkHttpClient.Builder()
    .dns(dns)
    .protocols(listOf(Protocol.HTTP_2, Protocol.HTTP_1_1))
    .connectTimeout(20, TimeUnit.SECONDS)
    .readTimeout(30, TimeUnit.SECONDS)
    .eventListenerFactory {
        object : EventListener() {
            override fun connectEnd(
                call: Call,
                inetSocketAddress: InetSocketAddress,
                proxy: Proxy,
                protocol: Protocol?,
            ) {
                if (call.request().url.host.equals(HYMNAL_HOST, ignoreCase = true)) {
                    dns.pin(inetSocketAddress.address)
                }
            }
        }
    }
    .build()
