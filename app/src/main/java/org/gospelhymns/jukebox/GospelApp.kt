package org.gospelhymns.jukebox

import android.app.Application
import org.gospelhymns.jukebox.data.AudioKeyClient
import org.gospelhymns.jukebox.data.AudioLibrary
import org.gospelhymns.jukebox.data.AuthorBios
import org.gospelhymns.jukebox.data.Catalog
import org.gospelhymns.jukebox.data.NameDirectory
import org.gospelhymns.jukebox.data.HymnCache
import org.gospelhymns.jukebox.data.HymnRepository
import org.gospelhymns.jukebox.data.LyricSyncWorker
import org.gospelhymns.jukebox.data.OkHttpHymnalApi
import org.gospelhymns.jukebox.data.defaultHttpClient
import org.gospelhymns.jukebox.player.PlayerHolder
import java.io.File

class GospelApp : Application() {
    lateinit var catalog: Catalog
        private set
    lateinit var repository: HymnRepository
        private set
    lateinit var playerHolder: PlayerHolder
        private set
    lateinit var audioKeys: AudioKeyClient
        private set
    lateinit var audioLibrary: AudioLibrary
        private set
    lateinit var names: NameDirectory
        private set
    lateinit var authorBios: AuthorBios
        private set

    override fun onCreate() {
        super.onCreate()
        catalog = Catalog.load(
            assets.open("catalog/categories.json"),
            assets.open("catalog/authors.json"),
            assets.open("catalog/bios.json"),
        )
        val memory = File(filesDir, "memory")
        names = NameDirectory(File(memory, "names.json"))
        authorBios = AuthorBios(File(memory, "author-bios.json"))
        repository = HymnRepository(
            api = OkHttpHymnalApi(defaultHttpClient()),
            cache = HymnCache(File(filesDir, "hymn-cache")),
            catalog = catalog,
            names = names,
            authorBios = authorBios,
        )
        audioKeys = AudioKeyClient()
        audioLibrary = AudioLibrary(File(filesDir, "audio"), audioKeys)
        playerHolder = PlayerHolder(this, audioKeys.httpClient)
        LyricSyncWorker.enqueue(this)
    }
}
