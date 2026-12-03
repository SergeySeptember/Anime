package local.animesources

import org.json.JSONObject
import org.jsoup.Jsoup
import org.junit.Assert.*
import org.junit.Test
import java.net.URI

class AllohaProtocolTest {
    private val embed = "https://alloha.yani.tv/?episode=2&translation=10&season=3&token=public"
    private val video = AllohaVideo("22", embed)
    private fun doc(files: String) = Jsoup.parse("""<meta name="viewporti" content="0123456789abcdef">
        <script src="/build/app.1234abcd.js"></script><script>const fileList = JSON.parse('$files');</script>""", AllohaProtocol.ORIGIN)
    private val files = """{"type":"serial","active":{"id":999,"episode":1,"seasons":3,"id_translation":10},
        "all":{"t10":{"file":{"3":{"2":{"id":1746116}}}}}}""".replace("\n", "")

    @Test fun usesTheRequestedSeasonAndEpisodeFileInsteadOfTheYummyIdOrActiveEpisode() {
        val data = AllohaProtocol.bootstrap(doc(files), video)
        assertEquals(1746116L, data.fileId)
        assertEquals("public", data.token)
        assertEquals("0123456789abcdef", data.viewport)
        assertThrows(IllegalStateException::class.java) {
            AllohaProtocol.bootstrap(doc(files), video.copy(embed = embed.replace("episode=2", "episode=4")))
        }
    }

    @Test fun onlyUsesAnActiveFallbackForTheSameEpisodeAndTranslation() {
        val active = """{"type":"serial","active":{"id":31,"episode":2,"seasons":3,"id_translation":10}}"""
        assertEquals(31L, AllohaProtocol.bootstrap(doc(active), video).fileId)
        assertThrows(IllegalStateException::class.java) {
            AllohaProtocol.bootstrap(doc(active.replace("\"id_translation\":10", "\"id_translation\":11")), video)
        }
        val escaped = JSONObject(active).put("title", "John's episode").toString().replace("'", "\\'")
        assertEquals(31L, AllohaProtocol.bootstrap(doc(escaped), video).fileId)
    }

    @Test fun mirrorsThePublishedSessionMarkerTransform() {
        val client = "0".repeat(64)
        assertEquals("$client|bd76f802e945ca13", AllohaProtocol.borth("0123456789abcdef", client))
        assertEquals("$client|cbade", AllohaProtocol.borth("abcde", client))
        assertThrows(IllegalArgumentException::class.java) { AllohaProtocol.borth("abc", "bad\r\nheader") }
    }

    @Test fun readsOnlyThePublishedClientAssetAndRejectsAmbiguousSignatures() {
        assertEquals("https://alloha.yani.tv/build/app.1234abcd.js", AllohaProtocol.playerScript(doc(files)))
        val bad = Jsoup.parse("""<script src="https://foreign.example/build/app.1234abcd.js"></script>""")
        assertThrows(IllegalStateException::class.java) { AllohaProtocol.playerScript(bad) }
        val marker = "a".repeat(380)
        assertEquals(marker, AllohaProtocol.guard("var tokens=['$marker'];"))
        assertThrows(IllegalStateException::class.java) { AllohaProtocol.guard("'$marker','${"b".repeat(300)}'") }
        assertThrows(IllegalStateException::class.java) { AllohaProtocol.guard("no marker") }
    }

    @Test fun keepsTheSelectedAudioQualitiesMirrorsAndStableResumeKeys() {
        val response = JSONObject("""{"hlsSource":[
            {"quality":{"4320":"https://other.userplay.live/wrong.m3u8"}},
            {"default":true,"quality":{
                "720":"//first.userplay.live/720/master.m3u8",
                "2160":"https://first.userplay.live/4k/master.m3u8 or https://second.userplay.live/4k/master.m3u8",
                "1080":"https://first.userplay.live/1080/master.m3u8",
                "garbage":"https://first.userplay.live/invalid.m3u8",
                "360":"https://foreign.example/private.m3u8"}}]}""")
        val result = AllohaProtocol.streams(video, response, "session")
        assertEquals(listOf("2160p", "2160p", "1080p", "720p"), result.map(PublicStream::label))
        assertEquals(listOf("alloha:22:2160", "alloha:22:2160", "alloha:22:1080", "alloha:22:720"), result.map(PublicStream::resumeKey))
        assertTrue(result.all { it.sessionKey == "session" && it.referer == embed && it.mime == "application/x-mpegURL" })
        assertTrue(AllohaProtocol.streams(video, JSONObject(), "session").isEmpty())
    }

    @Test fun confinesEmbedsAndCdnRequestsToTheirHttpsOrigins() {
        assertNotNull(AllohaPlayback.video("22", embed, 2))
        for (url in listOf(embed.replace("https:", "http:"), embed.replace("season=3", "season=bad"),
            embed.replace("translation=10", "translation=10&translation=11"), embed.replace("token=public", "token="))) {
            assertNull(AllohaPlayback.video("22", url, 2))
        }
        assertTrue(AllohaProtocol.acceptsCdn(URI("https://node.userplay.live/a.m3u8")))
        for (url in listOf("http://node.userplay.live/a", "https://node.userplay.live.evil.example/a", "https://127.0.0.1/a",
            "https://node.userplay.live:8443/a", "https://user@node.userplay.live/a")) {
            assertFalse(AllohaProtocol.acceptsCdn(URI(url)))
        }
    }
}
