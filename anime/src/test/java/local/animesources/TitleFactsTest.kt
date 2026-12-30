package local.animesources

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class TitleFactsTest {
    @Test fun readsYummyContractAndLabelsRatingsWithoutInventingZeroScores() {
        val facts = TitleFacts.parse(JSONObject("""{
          "year":2009,"anime_status":{"title":"вышел"},"episodes":{"count":64,"aired":64},
          "genres":[{"title":"Драма"},{"title":"Фэнтези"},{"title":"Драма"}],
          "rating":{"average":9.13078,"kp_rating":8.6,"imdb_rating":0,"myanimelist_rating":9.11}
        }"""))
        assertEquals("Год: 2009 · Статус: вышел · Количество серий: 64", facts.summary)
        assertEquals("Жанры: Драма, Фэнтези", facts.genres)
        assertTrue(facts.ratings.contains("YummyAnime 9,13"))
        assertTrue(facts.ratings.contains("Кинопоиск 8,60"))
        assertFalse(facts.ratings.contains("IMDb"))
    }

    @Test fun distinguishesAiredFromPlannedAndHandlesMissingFields() {
        assertTrue(TitleFacts.parse(JSONObject("""{"episodes":{"count":24,"aired":7}}""")).summary.endsWith("7 из 24"))
        assertTrue(TitleFacts.parse(JSONObject("""{"episodes":{"count":12,"aired":0}}""")).summary.endsWith("0 из 12"))
        val empty = TitleFacts.parse(JSONObject("""{"year":0,"rating":{"average":11,"kp_rating":-1},"anime_status":null}"""))
        assertEquals("Год: — · Статус: — · Количество серий: —", empty.text)
    }
}
