package local.animesources

import org.jsoup.HttpStatusException
import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class SourceCatalogTest {
    @Test fun onlyUsesPubliclyExposedVideoTaggedWithItsEpisode() {
        val ref = TitleRef(AnimeSource.AnimeLib, "Тайтл", "https://animelib.org/ru/anime/title-17")
        val html = """
            <video src="https://media.example/trailer.mp4"></video>
            <section data-episode-number="3"><video>
                <source src="https://media.example/series-3.m3u8" type="application/x-mpegURL">
            </video></section>
            <section data-episode-number="7"><iframe src="https://player.example/7"></iframe></section>
        """
        val details = TitleDetails.parse(ref, Jsoup.parse(html, ref.url))
        assertEquals(setOf(3), details.streamsByEpisode.keys)
        assertEquals("https://media.example/series-3.m3u8", details.streamsByEpisode.getValue(3).single().url)
    }

    @Test fun readsPublicCardNamesForEachSource() {
        assertTitle(AnimeSource.AnimeLib, """
            <a href="/ru/anime/17--title"><img alt="Первый тайтл"></a>
        """, "Первый тайтл")
        assertTitle(AnimeSource.YummyAnime, """
            <a href="/catalog/item/title"><span title="Первый тайтл">Сокращение</span></a>
        """, "Первый тайтл")

    }

    @Test fun ignoresForeignHostsAndKeepsOneCardPerTitle() {
        val source = AnimeSource.AnimeLib
        val html = """
            <a href="https://example.org/ru/anime/title-17" >Ссылка другого сайта</a>
            <a href="https://animelib.org@other.example/ru/anime/title-17" >Поддельный адрес</a>
            <a href="/ru/anime/title-17?ref=homepage" >Первый тайтл</a>
            <a href="/ru/anime/title-17#section" >Повтор карточки</a>
        """
        assertEquals(
            listOf(AnimeTitle("Первый тайтл", "https://animelib.org/ru/anime/title-17")),
            SourceCatalog.titles(source, Jsoup.parse(html, source.homepage))
        )
    }

    @Test fun skipsImagesFromUnlistedHosts() {
        val source = AnimeSource.AnimeLib
        val html = """<a href="/ru/anime/17--title"><img alt="Тайтл" src="https://example.org/poster.jpg"></a>"""
        assertNull(SourceCatalog.titles(source, Jsoup.parse(html, source.homepage)).single().poster)
    }

    @Test fun treatsYummyAnimeEpisodeTotalAsReleasedOnlyWhenFinished() {
        val ref = TitleRef(AnimeSource.YummyAnime, "Тайтл", "https://old.yummyani.me/catalog/item/title")
        val html = """
            <ul class="content-main-info">
                <li class="status-category"><a href="/catalog/released">вышел</a></li>
                <li id="animeType"><div>ONA</div></li>
                <li class="categories-list"><span>Количество серий:</span><div>10</div></li>
            </ul>
        """
        assertEquals(10, TitleDetails.parse(ref, Jsoup.parse(html)).released)
        assertNull(TitleDetails.parse(ref, Jsoup.parse(html.replace("/released", "/ongoing"))).released)
    }

    @Test fun keepsEpisodeProgressBoundToItsTitleAndSource() {
        val ref = TitleRef(AnimeSource.AnimeLib, "Тайтл", "https://animelib.org/ru/anime/title-17")
        val player = ref.url + "?episode=2"
        assertEquals(player, stablePlaybackPage(ref, player))
        assertEquals(ref.url, stablePlaybackPage(ref, player.replace("title-17?", "title-18?")))
        assertEquals(ref.url, stablePlaybackPage(ref, player.replace("animelib.org", "other.example")))
    }

    private fun assertTitle(source: AnimeSource, html: String, expected: String) {
        val titles = SourceCatalog.titles(source, Jsoup.parse(html, source.homepage))
        assertEquals(expected, titles.single().name)
    }
}
