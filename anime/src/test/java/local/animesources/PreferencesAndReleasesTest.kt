package local.animesources

import org.junit.Assert.*
import org.junit.Test

class PreferencesAndReleasesTest {
    @Test fun matchesStudioFormattingAndKnownAliases() {
        assertTrue(voiceMatches("Озвучка AniLibria.TV! · Многоголосый", "AniLibria"))
        assertTrue(voiceMatches("ＡｎｉＬｉｂｒｉａ", "Анилибрия"))
        assertTrue(voiceMatches("Dream-Cast", "dream cast"))
        assertTrue(voiceMatches("Студийная Банда · Дубляж", "StudioBand"))
        assertFalse(voiceMatches("AniDub", "AniLibria"))
        assertFalse(voiceMatches("AniDub", "AniDubber"))
        assertFalse(voiceMatches("Студия A", ""))
    }

    @Test fun deduplicatesTheDirectoryWithoutLosingDistinctTeams() {
        val names = voiceChoices(listOf("Озвучка AniLibria", "AniLibria.TV", "Анилибрия", "Озвучка AniDub", "AniDubber"))
        assertEquals(3, names.size)
        assertEquals(setOf("anilibria", "anidub", "anidubber"), names.map(::voiceIdentity).toSet())
    }

    @Test fun onlyMarksActuallyNewTrackedEpisodes() {
        assertTrue(hasNewRelease(true, 7, 8))
        assertFalse(hasNewRelease(false, 7, 8))
        assertFalse(hasNewRelease(true, 7, 7))
        assertFalse(hasNewRelease(true, 7, 6))
        assertFalse(hasNewRelease(true, 7, null))
    }

    @Test fun preservesAlternativePostersForTheSameTitle() {
        val items = groupCatalog(mapOf(
            AnimeSource.AnimeLib to listOf(AnimeTitle("Тайтл", "https://animelib.org/ru/anime/1--title", "https://cover.mangalib.me/a.jpg")),
            AnimeSource.YummyAnime to listOf(AnimeTitle("Тайтл", "https://old.yummyani.me/catalog/item/title", "https://static.yani.tv/b.jpg"))
        ))
        assertEquals(listOf("https://cover.mangalib.me/a.jpg", "https://static.yani.tv/b.jpg"), items.single().posters)
        assertNull(posterUrl("https://cover.mangalib.me@other.example/a.jpg"))
        assertNull(posterUrl("http://cover.mangalib.me/a.jpg"))
    }

    @Test fun putsKnownFourKFirstWhileRespectingExplicitPlayerPreference() {
        val ref = TitleRef(AnimeSource.AnimeLib, "Тайтл", "https://animelib.org/ru/anime/1--title")
        val fourK = EpisodeOption(ref, 1, "Студия", files = listOf(PublicStream("https://cdn.example/4k.mp4", "2160p", "video/mp4")), nativeProvider = "AnimeLIB")
        val cvh = EpisodeOption(ref, 1, "Студия", cvhId = "old")
        val saved = EpisodeProgress(ref, 1, variant = "cvh:old:720")
        assertEquals(listOf(fourK, cvh), orderOptions(listOf(cvh, fourK), cvh.voiceKey, saved))
        assertEquals(listOf(cvh, fourK), orderOptions(listOf(cvh, fourK), null, saved, setOf("CVH")))
    }

    @Test fun preservesLibraryMarksWhenRebindingARemovedAdapter() {
        val ref = TitleRef(AnimeSource.AnimeLib, "Тайтл 2", "https://animelib.org/ru/anime/1--title-2")
        val old = org.json.JSONObject("""{"ref":{"source":"RemovedSource","name":"Тайтл 2","url":"https://retired.example/2"},"tracked":true,"seen":9,"status":"Completed"}""")
        val migrated = checkNotNull(rebindUnsupportedReference(old, listOf(ref)))
        assertEquals(ref, LibraryTitle.parse(migrated)?.ref)
        assertTrue(migrated.getBoolean("tracked"))
        assertEquals(9, migrated.getInt("seen"))
        assertEquals("Completed", migrated.getString("status"))
        assertNull(rebindUnsupportedReference(migrated, listOf(ref)))
        assertNull(rebindUnsupportedReference(old, listOf(ref.copy(name = "Тайтл 3"))))
    }

    @Test fun onlyAcceptsAnUnambiguousSingleLetterDifference() {
        assertEquals("anilibria", preferredVoiceIdentity("AniLibriaX", listOf("AniLibria.TV", "AniDub")))
        assertEquals("dreamcast", preferredVoiceIdentity("DreаmCast", listOf("Dream Cast", "AniStar")))
        assertNull(preferredVoiceIdentity("StudioX", listOf("StudioA", "StudioB")))
        assertNull(preferredVoiceIdentity("DEEB", listOf("DEEP")))
        assertEquals("studiox", preferredVoiceIdentity("StudioX", listOf("StudioX", "StudioA")))
    }
}
