package org.gospelhymns.jukebox.player

import android.content.Context
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import okhttp3.OkHttpClient
import org.gospelhymns.jukebox.data.BROWSER_UA

class PlayerHolder(context: Context, httpClient: OkHttpClient) {
    val player: ExoPlayer
    var onError: ((String) -> Unit)? = null

    init {
        val http = OkHttpDataSource.Factory(httpClient)
            .setUserAgent(BROWSER_UA)
            .setDefaultRequestProperties(mapOf("Referer" to "https://www.hymnal.net/"))
        val sources = DefaultDataSource.Factory(context, http)
        player = ExoPlayer.Builder(context)
            .setMediaSourceFactory(DefaultMediaSourceFactory(sources))
            .build()
        player.setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                .build(),
            true,
        )
        player.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                onError?.invoke(error.errorCodeName)
            }
        })
    }

    fun play(number: Int, title: String, url: String) {
        val current = player.currentMediaItem
        val sameItem = current?.mediaId == number.toString() &&
            current.localConfiguration?.uri?.toString() == url
        if (!sameItem) {
            val item = MediaItem.Builder()
                .setMediaId(number.toString())
                .setUri(url)
                .setMediaMetadata(
                    MediaMetadata.Builder()
                        .setTitle(title)
                        .setArtist("第 $number 首")
                        .build(),
                )
                .build()
            player.setMediaItem(item)
            player.prepare()
        } else if (player.playbackState == Player.STATE_ENDED) {
            player.seekTo(0)
        } else if (player.playbackState == Player.STATE_IDLE) {
            player.prepare()
        }
        player.play()
    }

    fun isActive(): Boolean {
        return player.isPlaying ||
            (player.playWhenReady && player.playbackState == Player.STATE_BUFFERING)
    }

    fun toggle() {
        if (isActive()) player.pause() else if (player.playbackState != Player.STATE_IDLE) player.play()
    }

    fun seekTo(positionMs: Long) {
        player.seekTo(positionMs.coerceAtLeast(0L))
    }
}
