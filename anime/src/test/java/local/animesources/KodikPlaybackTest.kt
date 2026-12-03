package local.animesources

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class KodikPlaybackTest {
    private val ref = TitleRef(AnimeSource.YummyAnime, "Тайтл 3", "https://old.yummyani.me/catalog/item/title-3")

    @Test fun readsPublishedDubTracksAndPreservesTheirEpisodeNumbers() {
        val videos = JSONArray("""
            [
              {"video_id":123,"number":"1","iframe_url":"//kodikplayer.com/season/42/hash/720p?episode=1",
               "data":{"dubbing":"Озвучка Студия A"}},
              {"video_id":124,"number":8,"iframe_url":"//kodikplayer.com/season/42/hash/720p?episode=8",
               "data":{"dubbing":"Дубляж Студия B"}},
              {"video_id":125,"number":9,"iframe_url":"//kodikplayer.com/season/42/hash/720p?episode=8"},
              {"video_id":126,"number":10,"iframe_url":"https://kodikplayer.com@other.example/season/42/hash?episode=10"}
            ]
        """.trimIndent())
        val options = YummyPlayback.kodikOptions(ref, videos)
        assertEquals(listOf(1, 8), availableEpisodes(options))
        assertEquals(listOf("Студия A", "Дубляж Студия B"), options.map(EpisodeOption::voice))
    }

    @Test fun readsPublicEmbedFieldsAndDoesNotRequestUnpublishedQualities() {
        val form = KodikPlayback.form("""
            <script>
              var urlParams = '{"d":"example.test","d_sign":"example", "ignored":"extra"}';
              vInfo.type = 'seria'; vInfo.hash = 'safe_hash'; vInfo.id = '123';
            </script>
        """.trimIndent())
        assertEquals("example.test", form["d"])
        assertEquals("seria", form["type"])
        assertEquals("123", form["id"])
        assertFalse(form.containsKey("ignored"))
        val video = KodikVideo("123", "https://kodikplayer.com/season/42/hash/720p?episode=1")
        val links = JSONObject("""
            {"links":{
                "720":[{"src":"//cdn.example/480.mp4:hls:manifest.m3u8"}],
                "1080":[{"src":"//cdn.example/1080.mp4:hls:manifest.m3u8"}],
                "2160":[{"src":"http://cdn.example/2160p.mp4"}]
            }}
        """.trimIndent())
        val streams = KodikPlayback.parseStreams(links, video, "agent")
        assertEquals(listOf("1080p", "480p"), streams.map(PublicStream::label))
        assertEquals("kodik:123:1080", streams.first().resumeKey)
    }

    @Test fun ordersQualityFromFourKAndPlacesAutoLast() {
        val labels = listOf("Авто (HLS)", "1080p", "2160p", "720p", "QHD", "2K")
        val streams = labels.mapIndexed { index, label -> PublicStream("https://cdn.example/$index.mp4", label, "video/mp4") }
        assertEquals(
            listOf("2160p", "QHD", "2K", "1080p", "720p", "Авто (HLS)"),
            orderedQualities(streams).map(PublicStream::label)
        )
    }
}
