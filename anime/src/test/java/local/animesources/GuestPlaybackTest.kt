package local.animesources

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GuestPlaybackTest {
    private val ref = TitleRef(AnimeSource.AnimeLib, "Тайтл", "https://animelib.org/ru/anime/316--title")

    @Test fun acceptsGuestKodikAndOnlyExposedNativeFiles() {
        val body = JSONObject("""
            {"data":{"number":"2","players":[
              {"id":12,"player":"Kodik","team":{"name":"Студия A"},
               "src":"//kodikplayer.com/seria/212155/safehash/720p"},
              {"id":13,"player":"Animelib","team":{"name":"Студия B"},
               "video":{"quality":[
                 {"quality":720,"href":"https://cdn.example/720.mp4"},
                 {"quality":2160,"href":"https://cdn.example/2160.mp4"}
               ]}},
              {"id":14,"player":"Animelib","team":{"name":"Закрытый вариант"},"src":null}
            ]}}
        """.trimIndent())
        val options = AnimeLibPlayback.parseEpisode(ref, 2, body)
        assertEquals(listOf("Kodik", "AnimeLIB"), options.map(EpisodeOption::provider))
        assertEquals(listOf("Студия A", "Студия B"), options.map(EpisodeOption::voice))
        assertEquals(listOf("2160p", "720p"), options.last().files.map(PublicStream::label))
        assertEquals(AnimeSource.AnimeLib, options.first().kodik?.publisher)
        assertEquals(emptyList<EpisodeOption>(), AnimeLibPlayback.parseEpisode(ref, 3, body))
    }

    @Test fun readsAllohaForThePublishedEpisodeAndRejectsOtherOrigins() {
        val yummy = ref.copy(source = AnimeSource.YummyAnime, url = "https://old.yummyani.me/catalog/item/title")
        val body = JSONArray("""
            [{"video_id":22,"number":"2","iframe_url":"//alloha.yani.tv/?episode=2&translation=10&season=3&token=public",
              "data":{"dubbing":"Озвучка Студия A"}},
             {"video_id":23,"number":"3","iframe_url":"//alloha.yani.tv/?episode=2&translation=10"}]
        """.trimIndent())
        val options = YummyPlayback.allohaOptions(yummy, body)
        assertEquals(listOf(2), availableEpisodes(options))
        assertEquals("Alloha", options.single().provider)
        assertTrue(options.single().supportsNativePlayback)
        assertEquals(listOf(2), EpisodeAvailability(options, null).numbers)
        assertNull(AllohaPlayback.video("22", "https://alloha.yani.tv@other.example/?episode=2&translation=10", 2))
    }

    @Test fun explicitProviderAndVoicePreferencesComeBeforePreviousPlayback() {
        val saved = EpisodeProgress(ref, 2, variant = "cvh:old:720")
        val old = EpisodeOption(ref, 2, "Студия A", cvhId = "old")
        val preferred = EpisodeOption(ref, 2, "Студия B · Многоголосый",
            kodik = KodikVideo("12", "https://kodikplayer.com/seria/12/hash/720p"))
        val other = EpisodeOption(ref, 2, "Студия A",
            kodik = KodikVideo("13", "https://kodikplayer.com/seria/13/hash/720p"))
        assertEquals(
            listOf(preferred, other, old),
            orderOptions(listOf(old, other, preferred), old.voiceKey, saved, setOf("Kodik"), setOf("студия b"))
        )
    }

    @Test fun keepsUnresolvedPlayersBelowPlayablePreferences() {
        val unavailable = EpisodeOption(ref, 1, "Студия A", alloha = AllohaVideo("1", "https://alloha.yani.tv/"))
        val playable = EpisodeOption(ref, 1, "Студия B", cvhId = "video_1")
        assertEquals(listOf(playable, unavailable),
            orderOptions(listOf(unavailable, playable), null, EpisodeProgress(ref, 1), setOf("Alloha"), setOf("Студия A")))
    }

    @Test fun keepsAlternateKodikMirrorsAtTheirDeclaredQuality() {
        val video = KodikVideo("12", "https://kodikplayer.com/seria/12/hash/720p")
        val response = JSONObject("""
            {"links":{"720":[{"src":"//first.example/720.m3u8"},{"src":"//second.example/720.m3u8"}],
                      "1080":[{"src":"//third.example/1080.m3u8"}]}}
        """.trimIndent())
        val streams = KodikPlayback.parseStreams(response, video, "agent")
        assertEquals(listOf("1080p", "720p", "720p"), streams.map(PublicStream::label))
    }

    @Test fun joinsAuthenticatedRelativeFilesToThePublishedVideoServers() {
        val response = JSONObject("""{"data":{"number":"1","players":[
          {"id":33,"player":"Animelib","team":{"name":"Студия"},"video":{"quality":[
            {"quality":1080,"href":"uploads/video/low.mp4?signature=fixture"},
            {"quality":2160,"href":"uploads/video/high.mp4?signature=fixture"}
          ]}}
        ]}}""")
        val streams = AnimeLibPlayback.parseEpisode(ref, 1, response,
            listOf("https://video1.cdnlibs.org/.аs/", "https://video2.cdnlibs.org/")).single().files
        assertEquals(listOf("2160p", "2160p", "1080p", "1080p"), streams.map(PublicStream::label))
        assertEquals("https://video1.cdnlibs.org/.аs/uploads/video/high.mp4?signature=fixture", streams.first().url)
        assertEquals("https://animelib.org/", streams.first().referer)
        assertEquals("anilib:33:2160", streams.first().resumeKey)
    }
}
