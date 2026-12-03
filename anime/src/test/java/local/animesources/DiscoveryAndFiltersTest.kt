package local.animesources

import org.jsoup.Jsoup
import org.junit.Assert.*
import org.junit.Test

class DiscoveryAndFiltersTest {
    private val ref = TitleRef(AnimeSource.AnimeLib, "Тайтл", "https://animelib.org/ru/anime/1--title")

    @Test fun cachedSortRanksKeepTheFirstDuplicateOptionConsistent() {
        fun stream(quality: String) = PublicStream("https://cdn.example/$quality.mp4", quality, "video/mp4")
        val first = EpisodeOption(ref, 1, "First", files = listOf(stream("720p")), nativeProvider = "AnimeLIB")
        val duplicate = first.copy(files = listOf(stream("2160p")))
        val other = EpisodeOption(ref, 1, "Other", files = listOf(stream("1080p")), nativeProvider = "AnimeLIB")
        assertEquals(listOf(other, first), orderOptions(listOf(first, duplicate, other), null, EpisodeProgress(ref, 1)))
    }

    @Test fun ranksMultiplePreferencesWithoutExcludingAnyOtherOptions() {
        val native = EpisodeOption(ref, 1, "AniLibria.TV", files = listOf(PublicStream("https://cdn.example/4k.mp4", "2160p", "video/mp4")), nativeProvider = "AnimeLIB")
        val cvh = EpisodeOption(ref, 1, "AniLiberty (AniLibria) · Многоголосый", cvhId = "c_1")
        val other = EpisodeOption(ref, 1, "Dream Cast", cvhId = "c_2")
        val options = listOf(other, cvh, native)
        val saved = EpisodeProgress(ref, 1)
        assertEquals(listOf(native, cvh, other), orderOptions(options, null, saved,
            setOf("AnimeLIB", "CVH"), setOf("AniLiberty (AniLibria)")))
        assertEquals(listOf(cvh, native, other), orderOptions(options, null, saved, setOf("CVH"), setOf("AniLibria")))
        assertEquals(options.toSet(), orderOptions(options, null, saved, setOf("Missing"), setOf("Missing studio")).toSet())
        assertEquals(listOf(native, other, cvh), orderOptions(options, null, saved))
        assertEquals(listOf(other, cvh, native), orderOptions(options, null, saved, setOf("CVH"), setOf("AniLibria", "Dream Cast")))
    }

    @Test fun sortsRealQualitiesInsideEachPreferenceGroupAndKeepsPartialMatches() {
        val fav720 = EpisodeOption(ref, 1, "AniLibria", cvhId = "fav")
        val fav4k = EpisodeOption(ref, 1, "Dream Cast", cvhId = "fav4k")
        val voiceOnly = EpisodeOption(ref, 1, "AniLibria.TV", files = listOf(PublicStream("https://cdn.example/4k", "2160p", "video/mp4")), nativeProvider = "AnimeLIB")
        val playerOnly = EpisodeOption(ref, 1, "Other", cvhId = "player")
        val neither = EpisodeOption(ref, 1, "Other", files = listOf(PublicStream("https://cdn.example/other", "2160p", "video/mp4")), nativeProvider = "AnimeLIB")
        val options = listOf(neither, playerOnly, fav720, voiceOnly, fav4k)
        val ranks = mapOf(fav720.key to 720, fav4k.key to 2160, playerOnly.key to 1080)
        assertEquals(listOf(fav4k, fav720, voiceOnly, playerOnly, neither),
            orderOptions(options, null, EpisodeProgress(ref, 1), setOf("CVH"), setOf("AniLiberty", "Dream Cast"), ranks))
        assertEquals(options.toSet(), orderOptions(options, null, EpisodeProgress(ref, 1),
            setOf("CVH"), setOf("AniLiberty"), ranks).toSet())
    }

    @Test fun mergesSeparateNativeUploadsAndKeepsAllRealQualitiesAndEpisodeBoundaries() {
        val response = org.json.JSONObject("""{"data":{"number":"1","players":[
          {"id":11,"team":{"name":"Студия"},"video":{"quality":[{"quality":2160,"href":"https://cdn.example/4k.mp4"}]}},
          {"id":12,"team":{"name":"Студия"},"video":{"quality":[{"quality":1080,"href":"https://cdn.example/1080.mp4"},{"quality":720,"href":"https://cdn.example/720.mp4"}]}},
          {"id":13,"team":{"name":"Другая"},"video":{"quality":[{"quality":360,"href":"https://cdn.example/other.mp4"}]}}
        ]}}""")
        val options = AnimeLibPlayback.parseEpisode(ref, 1, response)
        assertEquals(2, options.size)
        assertEquals(listOf("2160p", "1080p", "720p"), options.first().files.map(PublicStream::label))
        assertEquals("anilib:12:1080", options.first().files[1].resumeKey)
        assertEquals(2, mergeNativeOptions(listOf(options.first(), options.first().copy(number = 2))).size)
    }

    @Test fun extractsEachFrontSectionAndExcludesLinksOutsideIt() {
        val yummy = Jsoup.parse("""<a href="/catalog/item/outside"><span title="Чужое"></span></a>
          <div class="bordered"><div class="block-header">Аниме зимнего сезона</div><carousel-root>
          <carousel-cell><a href="/catalog/item/season"><img src="https://static.yani.tv/a.jpg"><span title="Сезон"></span></a></carousel-cell>
          </carousel-root></div>""", "https://old.yummyani.me/")
        assertEquals(listOf("Сезон"), DiscoveryFeed.parseFront(AnimeSource.YummyAnime, yummy).titles.map(AnimeTitle::name))
        val lib = Jsoup.parse("""<section><h2>Популярное аниме</h2><a href="/ru/anime/17--title"><img alt="Популярное"></a></section>
          <section><h2>Новинки</h2><a href="/ru/anime/18--other"><img alt="Новое"></a></section>""", "https://animelib.org/ru")
        assertEquals(listOf("Популярное"), DiscoveryFeed.parseFront(AnimeSource.AnimeLib, lib).titles.map(AnimeTitle::name))
    }

    @Test fun interleavesNewestAndTopWithoutDuplicatesOrSeasonMerging() {
        fun title(name: String) = AnimeTitle(name, "https://old.yummyani.me/catalog/item/$name")
        assertEquals(listOf("A", "B", "C", "A 2"), interleaveTitles(listOf(title("A"), title("C")), listOf(title("B"), title("A"), title("A 2"))).map(AnimeTitle::name))
    }

    @Test fun retriesFailedPagesWithoutSkippingTheirOffsetsAndStopsAtTop100() {
        val batch = DiscoveryFeed.more(24, 96) { top, _ ->
            if (!top) throw java.io.IOException("fixture")
            (97..100).map { AnimeTitle("Тайтл $it", "https://old.yummyani.me/catalog/item/t-$it") }
        }
        assertEquals(24, batch.newOffset)
        assertEquals(100, batch.topOffset)
        assertTrue(batch.failed)
        assertTrue(batch.hasMore)
        val end = DiscoveryFeed.more(24, 100) { top, _ -> assertFalse(top); emptyList() }
        assertFalse(end.hasMore)
    }

    @Test fun readsTheAnimeLibHomeApiCoverAndRejectsNonAnimeModels() {
        val items = org.json.JSONArray("""[
          {"model":"anime","slug_url":"17--title","rus_name":"Популярное", "cover":{"md":"https://cover.cdnlibs.org/uploads/a.jpg"}},
          {"model":"manga","slug_url":"18--other","rus_name":"Другое"}
        ]""")
        val title = AnimeLibPlayback.parseTitles(items).single()
        assertEquals("Популярное", title.name)
        assertEquals("https://cover.cdnlibs.org/uploads/a.jpg", title.poster)
    }
}
