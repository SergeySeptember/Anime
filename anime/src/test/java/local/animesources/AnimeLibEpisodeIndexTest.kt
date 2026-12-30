package local.animesources

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class AnimeLibEpisodeIndexTest {
    private fun episode(id: Int, number: Int, status: String) = JSONObject().put("id", id).put("number", number.toString())
        .put("status", JSONObject().put("id", status))

    @Test fun brotherhoodSpecialDoesNotReplaceEpisodeOneRegardlessOfResponseOrder() {
        val main = episode(41005, 1, "default")
        val special = episode(45071, 1, "special")
        assertEquals(mapOf(1 to "41005"), animeLibEpisodeIndex(listOf(main, special)))
        assertEquals(mapOf(1 to "41005"), animeLibEpisodeIndex(listOf(special, main)))
    }

    @Test fun specialsOnlyTitlesRemainAvailableAndMalformedEpisodesAreIgnored() {
        assertEquals(mapOf(1 to "9", 2 to "10"), animeLibEpisodeIndex(listOf(
            episode(9, 1, "special"), episode(10, 2, "special"), episode(11, 0, "default"), episode(0, 3, "default"))))
    }
}
