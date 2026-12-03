package local.animesources

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class WatchOrderTest {
    @Test fun compactCardNamesExposeDistinctJojoPartsWithoutLosingFullTitles() {
        val base = "Невероятное приключение ДжоДжо"
        val names = listOf(base, "$base (1993)", "$base: Рыцари звёздной пыли 2", "$base: Несокрушимый алмаз", "Так говорил Кишибэ Рохан")
        val entries = names.map { WatchOrderEntry(TitleRef(AnimeSource.YummyAnime, it, "https://old.yummyani.me/catalog/item/jojo"), "") }
        assertEquals(listOf(base, "(1993)", "Рыцари звёздной пыли 2", "Несокрушимый алмаз", "Так говорил Кишибэ Рохан"), watchOrderCardNames(entries))
        assertEquals(names, entries.map { it.ref.name })
        val mixed = parseWatchOrder(franchise())
        assertEquals(mixed.map { it.ref.name }, watchOrderCardNames(mixed))
    }

    private fun item(name: String, slug: String, type: String = "ТВ", year: Int = 2026, relation: String = "продолжение") =
        JSONObject().put("title", name).put("anime_url", slug).put("year", year)
            .put("type", JSONObject().put("shortname", type))
            .put("data", JSONObject().put("text", relation))

    // Compact contract fixture from /anime/monolog-farmacevta-3, including the ONA and film entries.
    private fun franchise() = JSONArray().apply {
        put(item("Монолог фармацевта", "monolog-farmatsevta", year = 2023, relation = "адаптация ранобэ"))
        put(item("Монолог Маомао", "monolog-maomao", "ONA", 2023, "дополнение"))
        put(item("Монолог фармацевта 2", "monolog-farmatsevta-2", year = 2025))
        put(item("Монолог Маомао 2", "monolog-maomao-2", "ONA", 2025, "дополнение"))
        put(item("Монолог фармацевта 3", "monolog-farmacevta-3"))
        put(item("Монолог фармацевта: Сокровище покойной наложницы", "monolog-farmacevta-film", "п/ф", 2026, "ответвление сюжета"))
        put(item("Монолог фармацевта 3 | Часть 2", "kusuriya-no-hitorigoto-3rd-season-part-2", year = 2027))
    }

    @Test fun preservesPublishedOrderIncludingExtrasAndFilms() {
        val parts = parseWatchOrder(franchise())
        assertEquals(7, parts.size)
        assertEquals("Монолог Маомао", parts[1].ref.name)
        assertEquals("ONA · дополнение · 2023", parts[1].description)
        assertTrue(parts[5].description.startsWith("п/ф · ответвление сюжета"))
        assertEquals("Монолог фармацевта 3 | Часть 2", parts.last().ref.name)
        assertTrue(parts.all { TitleRef.parse(it.ref.json()) == it.ref })
    }

    @Test fun marksExactCurrentPartAcrossYummyHostsAndUrlDecorations() {
        val parts = parseWatchOrder(franchise())
        val current = TitleRef(AnimeSource.YummyAnime, "Другое отображаемое имя",
            "https://yummyani.me/catalog/item/monolog-farmacevta-3/?from=search#video")
        assertEquals(listOf(4), parts.indices.filter { parts[it].isCurrent(current) })
        assertEquals(listOf(6), parts.indices.filter { parts[it].isCurrent(parts[6].ref) })
        assertFalse(parts[4].isCurrent(TitleRef(AnimeSource.AnimeLib, parts[4].ref.name,
            "https://animelib.org/ru/anime/1--monolog")))
        assertFalse(parts[4].isCurrent(current.copy(url = "https://foreign.example/catalog/item/monolog-farmacevta-3")))
    }

    @Test fun rejectsInvalidLinksAndNamesAndDeduplicatesWithoutReordering() {
        val input = JSONArray().apply {
            put(JSONObject.NULL)
            put(item("", "empty-name"))
            put(item("Unsafe", "https://foreign.example/title"))
            put(item("Traversal", "../another"))
            put(item("Query", "slug?x=1"))
            put(item("OK", "valid-slug"))
            put(item("Duplicate", "valid-slug"))
            put(item("Second", "next-slug"))
        }
        assertEquals(listOf("OK", "Second"), parseWatchOrder(input).map { it.ref.name })
        assertTrue(parseWatchOrder(JSONArray()).isEmpty())
        val minimal = parseWatchOrder(JSONArray().put(JSONObject().put("title", "Title").put("anime_url", "title"))).single()
        assertEquals("", minimal.description)
        assertFalse(minimal.isCurrent(minimal.ref.copy(url = "broken url")))
    }
}
