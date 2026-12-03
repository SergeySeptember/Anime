package local.animesources

import org.json.JSONObject
import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryModelsTest {
    private val ref = TitleRef(AnimeSource.AnimeLib, "Голубая шкатулка 2", "https://animelib.org/ru/anime/title-17")

    @Test fun mergesSameTitleNameAcrossSourcesAndKeepsSeasonsSeparate() {
        assertEquals(titleId("Голубая шкатулка 2"), titleId("  голубая шкатулка: 2! "))
        assertFalse(titleId("Голубая шкатулка") == ref.id)
    }

    @Test fun episodeRoundTripsWithoutPublishingTheMediaStream() {
        val episode = EpisodeProgress(ref, 3, 754_000, 1_440_000, 123, false, ref.url, "Дубляж")
        val update = LibraryUpdate("e:${ref.id}:3", episode.json().toString(), 123, "b".repeat(36))
        assertEquals(update, LibraryUpdate.read(update.json()))
        assertEquals(episode, EpisodeProgress.parse(JSONObject(update.body)))
        assertEquals("12:34", positionLabel(episode.positionMs))
        assertNull(LibraryUpdate.read(update.copy(key = "e:${ref.id}:2").json()))
    }

    @Test fun versionsIgnoreOlderUpdatesAndResolveEqualTimesConsistently() {
        val base = LibraryUpdate("t:${ref.id}", LibraryTitle(ref).json().toString(), 123, "b".repeat(36))
        assertFalse(base.copy(changedAt = 122, writer = "f".repeat(36)).isAfter(base))
        assertTrue(base.copy(changedAt = 124).isAfter(base))
        assertTrue(base.copy(writer = "c".repeat(36)).isAfter(base))
    }

    @Test fun usesReleasedCountAndOnlyExplicitHttpsVideo() {
        val listing = Jsoup.parse("<dl><dt>Эпизодов</dt><dd>7 из 12</dd></dl>", ref.url)
        assertEquals(7, TitleDetails.parse(ref, listing).released)
        val movie = Jsoup.parse(
            """<meta property="og:type" content="video.movie">
                <video><source src="https://example.com/public/a.m3u8" data-quality="1080p">
                <source src="http://example.com/public/b.mp4"></video>
                <iframe src="https://example.com/iframe"></iframe>""",
            ref.url
        )
        val details = TitleDetails.parse(ref, movie)
        assertTrue(details.movie)
        assertEquals("1080p", details.streams.single().label)
        assertEquals("application/x-mpegURL", details.streams.single().mime)
    }

    @Test fun ignoresFilmLabelsFromRelatedYummyTitles() {
        val title = TitleRef(AnimeSource.YummyAnime, "Сериал", "https://old.yummyani.me/catalog/item/series")
        val html = """
            <meta property="og:type" content="video.movie">
            <li id="animeType"><span>Тип:</span><div>ONA</div></li>
            <span>Полнометражный фильм</span>
        """
        assertFalse(TitleDetails.parse(title, Jsoup.parse(html, title.url)).movie)
    }

    @Test fun resumePagesOnlySyncStableEpisodeNumbers() {
        assertEquals(
            "${ref.url}?episode=3",
            stablePlaybackPage(ref, "${ref.url}?episode=3&session=temporary#player")
        )
        assertEquals(ref.url, stablePlaybackPage(ref, "https://animelib.org/ru/anime/another-title-91"))
    }
}
