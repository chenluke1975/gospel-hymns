package org.gospelhymns.jukebox

import org.gospelhymns.jukebox.data.HymnalDns
import org.gospelhymns.jukebox.data.audioProof
import org.gospelhymns.jukebox.data.signedAudioUrl
import java.net.InetAddress
import org.gospelhymns.jukebox.data.Catalog
import org.gospelhymns.jukebox.data.HymnCache
import org.gospelhymns.jukebox.data.HymnDetail
import org.gospelhymns.jukebox.data.HymnRepository
import org.gospelhymns.jukebox.data.HymnalApi
import org.gospelhymns.jukebox.data.HymnParser
import org.gospelhymns.jukebox.data.PersonCredit
import org.gospelhymns.jukebox.data.SOURCE_UNKNOWN
import org.gospelhymns.jukebox.data.Stanza
import org.gospelhymns.jukebox.data.UNKNOWN_NAME
import org.gospelhymns.jukebox.data.AudioFiles
import org.gospelhymns.jukebox.data.NameDirectory
import org.gospelhymns.jukebox.data.formatBytes
import org.gospelhymns.jukebox.data.isAudioHeader
import org.gospelhymns.jukebox.data.hasHan
import org.gospelhymns.jukebox.data.mergeCredits
import org.gospelhymns.jukebox.data.resolvePreferredMix
import org.gospelhymns.jukebox.data.samePerson
import org.gospelhymns.jukebox.data.searchHymns
import org.gospelhymns.jukebox.data.splitParagraphs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class HymnLogicTest {
    @Test
    fun laterAudioUsesTheAddressThatReceivedTheKey() {
        val v4 = InetAddress.getByAddress(byteArrayOf(1, 2, 3, 4))
        val v6 = InetAddress.getByAddress(byteArrayOf(0x20, 0x01, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1))
        val other = InetAddress.getByAddress(byteArrayOf(8, 8, 8, 8))
        val dns = HymnalDns(object : okhttp3.Dns {
            override fun lookup(hostname: String): List<InetAddress> {
                return if (hostname == "example.com") listOf(other) else listOf(v6, v4)
            }
        })
        assertEquals(listOf(v6, v4), dns.lookup("www.hymnal.net"))
        dns.pin(v4)
        assertEquals(listOf(v4), dns.lookup("www.hymnal.net"))
        assertEquals(listOf(v4), dns.lookup("WWW.HYMNAL.NET"))
        assertEquals(listOf(other), dns.lookup("example.com"))
    }

    @Test
    fun playbackKeyMatchesTheHymnPageProof() {
        assertEquals("nidatc", audioProof("1796094195.BSyDRRmgn1NPlWAa"))
        assertEquals("41c0hw", audioProof("ab"))
    }

    @Test
    fun streamUrlCarriesTheCurrentPlaybackKey() {
        val bare = "https://www.hymnal.net/a/SJLf-cwfub7swgZvy1gOQXVYTsDP1Y3yhQVByHHzYjCicwC8V5zQ78g5_4U?k=tpg000.abc"
        val signed = signedAudioUrl(bare, "KEY")
        assertTrue(signed.startsWith(bare))
        assertTrue(signed.endsWith("&hnak=KEY"))
        val replaced = signedAudioUrl(signed, "NEXT")
        assertFalse(replaced.contains("hnak=KEY"))
        assertTrue(replaced.contains("k=tpg000.abc"))
        assertTrue(replaced.endsWith("&hnak=NEXT"))
        assertEquals("https://example.com/file.mp3", signedAudioUrl("https://example.com/file.mp3", "KEY"))
    }

    @Test
    fun parserReadsCreditsLyricsAndAudioWithoutBioLink() {
        val html = resource("sample-ch.html")
        val page = HymnParser.parse(html, "https://www.hymnal.net/en/hymn/ch/12")
        assertEquals("測試詩題", page.title)
        assertEquals(listOf("Ada Example"), page.lyricists.map { it.name })
        assertEquals("1900-1980", page.lyricists.single().years)
        assertTrue(page.composers.isEmpty())
        assertEquals(88, page.englishNumber)
        assertEquals("https://www.hymnal.net/a/example-full", page.audioUrl)
        assertEquals(null, page.vocalUrl)
        assertEquals("mp3", page.audioKind)
        assertEquals(listOf("第一行", "第二行"), page.stanzas[0].lines)
        assertEquals("副歌", page.stanzas[1].label)
        assertFalse(page.stanzas.joinToString { it.lines.joinToString() }.contains("Am"))
    }

    @Test
    fun parserPrefersTheSingingTrackAsVocal() {
        val html = """
            <html><body>
            <span id="song-title-text">有人聲</span>
            <audio id="main-audio-full"><source src="/a/piano-full" type="audio/mpeg" /></audio>
            <audio id="main-audio-singing"><source src="/a/sung" type="audio/mpeg" /></audio>
            </body></html>
        """.trimIndent()
        val page = HymnParser.parse(html, "https://www.hymnal.net/en/hymn/ch/1")
        assertEquals("https://www.hymnal.net/a/piano-full", page.audioUrl)
        assertEquals("https://www.hymnal.net/a/sung", page.vocalUrl)
    }

    @Test
    fun mergeUsesEnglishPageThenCatalogThenUnknown() {
        val live = mergeCredits(emptyList(), listOf(PersonCredit("Ada Example")), emptyList())
        assertEquals("Ada Example", live.single().name)
        val filled = mergeCredits(emptyList(), emptyList(), listOf(PersonCredit("Ben Tune", source = "hymnary.org")))
        assertEquals("hymnary.org", filled.single().source)
        val unknown = mergeCredits(listOf(PersonCredit("Anonymous")), emptyList(), emptyList())
        assertEquals(UNKNOWN_NAME, unknown.single().name)
        assertEquals(SOURCE_UNKNOWN, unknown.single().source)
    }

    @Test
    fun catalogCoversTheChineseHymnal() {
        val catalog = loadCatalog()
        assertEquals(30, catalog.categories.size)
        val numbers = catalog.orderedNumbers()
        assertTrue((1..780).all { it in numbers })
        assertTrue((1001..1006).all { it in numbers })
        assertEquals("藉恩得救", catalog.place(247)?.subcategory)
        assertEquals("頌讚三一神", catalog.place(1)?.category)
        assertEquals(786, catalog.hymns.size)
        assertEquals("John Newton", catalog.credit(247)?.lyricists?.single()?.name)
        assertTrue(catalog.author("李常受")?.hymns?.isNotEmpty() == true)
    }

    @Test
    fun bundledCatalogHasNoLyricsOrAudio() {
        val authors = File("src/main/assets/catalog/authors.json").readText()
        val categories = File("src/main/assets/catalog/categories.json").readText()
        listOf(authors, categories).forEach { text ->
            assertFalse(text.contains("\"lyrics\""))
            assertFalse(text.contains("\"stanzas\""))
            assertFalse(text.contains("\"audioUrl\""))
            assertFalse(text.contains(".mp3"))
        }
    }

    @Test
    fun searchUsesNumberAuthorCategoryAndCachedLyrics() {
        val catalog = Catalog.load(
            categoriesJson = """
                {"categories":[{"id":"5","name":"得救的證實與快樂","subcategories":[{"name":"藉恩得救","hymns":[247]}]}]}
            """.trimIndent(),
            authorsJson = """
                {"hymns":[{"number":247,"englishNumber":313,"lyricists":[{"name":"John Newton","years":"1725-1807"}],"composers":[{"name":"Traditional American melody"}]}]}
            """.trimIndent(),
            biosJson = """{"bios":{"John Newton":"牛頓小傳"},"aliases":{}}""",
        )
        val cached = listOf(
            HymnDetail(
                number = 247,
                chineseTitle = "測試恩典",
                englishTitle = "Example Grace",
                chineseStanzas = listOf(Stanza("verse", "第1節", listOf("這一行只存在快取"))),
            ),
        )
        assertEquals(247, searchHymns("247", catalog, emptyList()).single().number)
        assertEquals(247, searchHymns("Newton", catalog, emptyList()).single().number)
        assertEquals(247, searchHymns("藉恩得救", catalog, emptyList()).single().number)
        assertTrue(searchHymns("這一行只存在快取", catalog, emptyList()).isEmpty())
        val lyricHit = searchHymns("這一行只存在快取", catalog, cached).single()
        assertEquals("歌詞", lyricHit.detail)
        assertEquals("這一行只存在快取", lyricHit.matchLine)
        assertEquals(
            "Amazing grace, sweet the sound",
            searchHymns(
                "sweet",
                catalog,
                listOf(cached[0].copy(englishStanzas = listOf(Stanza("verse", "1", listOf("Amazing grace, sweet the sound"))))),
            ).single().matchLine,
        )
        assertEquals("牛頓小傳", catalog.bio("John Newton"))
    }

    @Test
    fun lyricDownloadSkipsHymnsAlreadyOnTheDevice() {
        val catalog = Catalog.load(
            categoriesJson = """{"categories":[{"id":"1","name":"甲","subcategories":[{"name":"子","hymns":[1,2]}]}]}""",
            authorsJson = """{"hymns":[{"number":1,"englishNumber":10},{"number":2,"englishNumber":20}]}""",
            biosJson = """{"bios":{},"aliases":{}}""",
        )
        val dir = File("build/test-lyric-sync").apply { deleteRecursively(); mkdirs() }
        val cache = HymnCache(dir)
        cache.write(HymnDetail(number = 1, chineseTitle = "已有", chineseStanzas = listOf(Stanza("verse", "第1節", listOf("已在裝置")))) )
        val api = CountingApi(resource("sample-ch.html"), resource("sample-en.html"))
        val repo = HymnRepository(api, cache, catalog)
        val progress = kotlinx.coroutines.runBlocking { 
            val seen = mutableListOf<org.gospelhymns.jukebox.data.LyricSyncProgress>()
            repo.downloadMissingLyrics(pauseMs = 0) { seen += it }
            seen
        }
        assertEquals(1, api.calls.count { it.contains("/hymn/ch/") })
        assertEquals(listOf(2), api.calls.filter { it.contains("/hymn/ch/") }.map { it.substringAfterLast('/').toInt() })
        assertTrue(cache.read(2)?.chineseStanzas?.isNotEmpty() == true)
        assertTrue(progress.last().complete)
        assertEquals(2, progress.last().saved)
    }

    @Test
    fun repositoryFallsBackToCacheWhenNetworkFails() {
        val catalog = loadCatalog()
        val dir = File("build/test-cache").apply { deleteRecursively(); mkdirs() }
        val cache = HymnCache(dir)
        cache.write(HymnDetail(number = 3, chineseTitle = "快取詩題", chineseStanzas = listOf(Stanza("verse", "第1節", listOf("快取一行")))))
        val repo = HymnRepository(FailingApi, cache, catalog)
        val loaded = kotlinx.coroutines.runBlocking { repo.open(3) }
        assertTrue(loaded.fromCache)
        assertEquals("快取詩題", loaded.detail.chineseTitle)
    }

    @Test
    fun bilingualNameOnlyWhenThePageHasHanScript() {
        val dir = NameDirectory(File.createTempFile("names", ".json"))
        dir.remember("Ira David Sankey", "Ira David Sankey")
        assertEquals("Ira David Sankey", dir.display("Ira David Sankey"))
        dir.remember("李常受", "Witness Lee")
        assertEquals("李常受　Witness Lee", dir.display("Witness Lee"))
        assertEquals("李常受　Witness Lee", dir.display("李常受"))
        assertFalse(hasHan("Ira David Sankey"))
        assertTrue(hasHan("李常受"))
    }

    @Test
    fun preferredMixFallsBackAndSaysSo() {
        val piano = resolvePreferredMix(AudioMix.Vocal, hasVocal = false, hasInstrumental = true)
        assertEquals(AudioMix.Instrumental, piano.mix)
        assertEquals("這首沒有演唱，改播鋼琴。", piano.note)
        val sung = resolvePreferredMix(AudioMix.Instrumental, hasVocal = true, hasInstrumental = false)
        assertEquals(AudioMix.Vocal, sung.mix)
        assertEquals("這首沒有鋼琴，改播演唱。", sung.note)
        assertEquals(AudioMix.Vocal, resolvePreferredMix(AudioMix.Vocal, hasVocal = true, hasInstrumental = true).mix)
        assertEquals(null, resolvePreferredMix(AudioMix.Vocal, hasVocal = true, hasInstrumental = false).note)
    }

    @Test
    fun savedAudioIsRecognizedAndCanBeCleared() {
        assertTrue(isAudioHeader(byteArrayOf(0x49, 0x44, 0x33, 0x03)))
        assertTrue(isAudioHeader(byteArrayOf(0xFF.toByte(), 0xFB.toByte(), 0x90.toByte(), 0x00)))
        assertFalse(isAudioHeader("<!DOCTYPE html>".toByteArray()))
        val dir = java.nio.file.Files.createTempDirectory("audio").toFile()
        val files = AudioFiles(dir)
        assertFalse(files.readyAny(12))
        val part = files.part(12, AudioMix.Vocal)
        part.writeBytes(byteArrayOf(0x49, 0x44, 0x33) + ByteArray(AudioFiles.MIN_BYTES.toInt()))
        assertTrue(files.commitPart(12, AudioMix.Vocal, part))
        assertTrue(files.ready(12, AudioMix.Vocal)!!.length() >= AudioFiles.MIN_BYTES)
        assertTrue(files.readyAny(12))
        assertTrue(files.bytes() >= 8)
        files.clear()
        assertEquals(0L, files.bytes())
        assertEquals("1.0 MB", formatBytes(1024 * 1024))
    }

    @Test
    fun paragraphsAndPersonMatching() {
        assertEquals(listOf("甲", "乙"), splitParagraphs("甲\n\n乙"))
        assertTrue(samePerson("Ira D. Sankey", "Ira David Sankey"))
        assertFalse(samePerson("John Newton", "John Wesley"))
    }

    private fun loadCatalog(): Catalog = Catalog.load(
        File("src/main/assets/catalog/categories.json").readText(),
        File("src/main/assets/catalog/authors.json").readText(),
        File("src/main/assets/catalog/bios.json").readText(),
    )

    private fun resource(name: String): String = javaClass.classLoader!!.getResource(name)!!.readText()

    private object FailingApi : HymnalApi {
        override fun get(url: String): String = error("offline")
    }

    private class CountingApi(private val chinese: String, private val english: String) : HymnalApi {
        val calls = mutableListOf<String>()
        override fun get(url: String): String {
            calls += url
            return if (url.contains("/hymn/h/")) english else chinese
        }
    }
}
