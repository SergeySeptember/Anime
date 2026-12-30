package local.animesources

import org.junit.Assert.*
import org.junit.Test

class HistoryAndReleaseVoiceTest {
    private val ref = TitleRef(AnimeSource.YummyAnime, "Тайтл", "https://old.yummyani.me/catalog/item/title")

    @Test fun historyKeepsOneTitleUsingItsMostRecentEpisodeEvenAfterRewind() {
        val other = ref.copy(name = "Другой", url = "https://old.yummyani.me/catalog/item/other")
        val latest = EpisodeProgress(ref, 2, positionMs = 50_000, playedAt = 40)
        val history = titleHistory(listOf(EpisodeProgress(ref, 8, playedAt = 20), latest,
            EpisodeProgress(other, 1, playedAt = 30), EpisodeProgress(ref, 9)))
        assertEquals(listOf(latest, EpisodeProgress(other, 1, playedAt = 30)), history)
        assertEquals(2, history.first().number)
    }

    @Test fun newerEpisodeInAnotherVoiceDoesNotAnnouncePreferredVoice() {
        val rows = listOf(EpisodeOption(ref, 7, "AniLibria.TV"), EpisodeOption(ref, 8, "AniDub"))
        assertEquals(7, preferredReleaseNumber(rows, setOf("Анилибрия")))
        assertFalse(hasNewRelease(true, 7, preferredReleaseNumber(rows, setOf("AniLibria"))))
        assertEquals(8, preferredReleaseNumber(rows + EpisodeOption(ref, 8, "AniLibria"), setOf("AniLibria.TV")))
        assertEquals(8, preferredReleaseNumber(rows, emptySet()))
        assertNull(preferredReleaseNumber(rows, setOf("Dream Cast")))
    }

    @Test fun releasePreferenceUsesUnambiguousAliasesAndInvalidatesItsCacheScope() {
        assertEquals(3, preferredReleaseNumber(listOf(EpisodeOption(ref, 3, "Dream-Cast")), setOf("DreamCastX")))
        assertNull(preferredReleaseNumber(listOf(EpisodeOption(ref, 3, "StudioA"), EpisodeOption(ref, 4, "StudioB")), setOf("StudioX")))
        assertEquals(releaseVoiceScope(setOf("AniDub", "Анилибрия")), releaseVoiceScope(setOf("AniLibria.TV", "AniDub")))
        assertNotEquals(releaseVoiceScope(setOf("AniDub")), releaseVoiceScope(setOf("AniLibria")))
    }
}
