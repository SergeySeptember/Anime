package local.animesources

import org.junit.Assert.assertEquals
import org.junit.Test

class PlaybackRoutesTest {
    private val yummy = TitleRef(AnimeSource.YummyAnime, "Тайтл 2", "https://old.yummyani.me/catalog/item/title-2")
    private val animeLib = TitleRef(AnimeSource.AnimeLib, "Тайтл 2", "https://animelib.org/ru/anime/title-2")

    @Test fun leadsWithTheSavedEpisodeVariantBeforePreferredDubbing() {
        val previous = EpisodeProgress(yummy, 2, variant = "cvh:other_2:1080")
        val original = EpisodeOption(yummy, 2, "Оригинал", "original_2")
        val other = EpisodeOption(yummy, 2, "Дубляж", "other_2")
        assertEquals(
            listOf(other, original),
            orderOptions(listOf(original, other, other), original.voiceKey, previous)
        )
    }

    @Test fun countsRealEpisodesAcrossAllDubbingsWithoutFillingGaps() {
        val playlist = org.json.JSONObject("""
            {"isSerial":true,"items":[
                {"episode":1,"vkId":"a_1","voiceStudio":"Студия A"},
                {"episode":1,"vkId":"b_1","voiceStudio":"Студия B"},
                {"episode":3,"vkId":"a_3","voiceStudio":"Студия A"},
                {"episode":10,"vkId":"b_10","voiceStudio":"Студия B"},
                {"episode":99,"vkId":"https://invalid.example","voiceStudio":"Студия B"}
            ]}
        """.trimIndent())
        val options = CvhPlayback.parsePlaylist(playlist).map { EpisodeOption(yummy, it.number, it.label, it.id) }
        assertEquals(
            listOf(1, 3, 10),
            availableEpisodes(options)
        )
    }

    @Test fun readsCvhPlaylistIdFromApprovedYummyEmbedOnly() {
        val records = org.json.JSONArray("""
            [
              {"iframe_url":"//ru.yummyani.me/iframeCVH.html?episode=1&anime_id=61990"},
              {"iframe_url":"https://ru.yummyani.me/iframeCVH.html?episode=2&anime_id=61990"},
              {"iframe_url":"https://ru.yummyani.me@other.example/iframeCVH.html?anime_id=111"},
              {"iframe_url":"https://ru.yummyani.me/iframeCVH.html?anime_id=abc"}
            ]
        """.trimIndent())
        assertEquals(listOf("61990"), YummyPlayback.cvhIds(records))
    }

    @Test fun mergesSameTitleAndKeepsSeasonsSeparate() {
        val groups = groupCatalog(mapOf(
            AnimeSource.YummyAnime to listOf(AnimeTitle("Тайтл 2", yummy.url)),
            AnimeSource.AnimeLib to listOf(
                AnimeTitle("Тайтл 2", animeLib.url),
                AnimeTitle("Тайтл 3", "https://animelib.org/ru/anime/title-3")
            )
        ))
        assertEquals(listOf("Тайтл 2", "Тайтл 3"), groups.map { it.title.name })
        assertEquals(listOf(animeLib, yummy), groups.first().refs)
    }
}
