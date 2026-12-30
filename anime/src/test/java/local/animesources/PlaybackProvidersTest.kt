package local.animesources

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class PlaybackProvidersTest {
    @Test fun ignoresRemovedPreferencesAndCanonicalizesStillSupportedChoices() {
        assertEquals(setOf("CVH", "AnimeLIB"), supportedPlayerChoices(listOf("Removed player", "cvh", "animelib", "CVH")))
        assertTrue(supportedPlayerChoices(listOf("Removed player")).isEmpty())
        assertTrue(supportedPlayerChoices(emptyList()).isEmpty())
    }

    @Test fun sharedChoicesRemainReadableFromOlderClientsWithoutReintroducingRemovedPlayers() {
        val legacy = SharedPlaybackPreferences.parse(JSONObject("""{"players":["Removed player","Kodik"],"voices":["Студия A"]}"""))!!
        assertEquals(setOf("Kodik"), supportedPlayerChoices(legacy.players))
        assertEquals(setOf("Студия A"), legacy.voices)
    }

    @Test fun rejectsRestoredPlayerIntentsForUnknownProvidersAndAllowsPublicFiles() {
        assertFalse(supportedPlaybackProvider("Removed player"))
        assertTrue(supportedPlaybackProvider(""))
        playbackProviders.forEach { assertTrue(supportedPlaybackProvider(it)) }
    }

    @Test fun previousRemovedVariantDoesNotHideCurrentOptionsOrLoseEpisodeProgress() {
        val ref = TitleRef(AnimeSource.YummyAnime, "Тайтл", "https://old.yummyani.me/catalog/item/title")
        val saved = EpisodeProgress(ref, 1, positionMs = 139_723, variant = "retired:42:1080")
        val option = EpisodeOption(ref, 1, "Студия A", cvhId = "video_1")
        assertEquals(listOf(option), orderOptions(listOf(option), null, saved, setOf("Removed player")))
        assertEquals(139_723L, saved.positionMs)
    }
}
