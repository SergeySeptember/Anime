package local.animesources

import org.junit.Assert.*
import org.junit.Test

class EpisodeNavigationTest {
    @Test fun televisionPagesHaveTwentyEpisodesIncludingTheLastPartialPage() {
        val numbers = (1..1103).toList()
        assertEquals((1081..1100).toList(), numbers.drop(episodePageStart(numbers, 1100, 20)).take(20))
        assertEquals(listOf(1101, 1102, 1103), numbers.drop(episodePageStart(numbers, 1103, 20)).take(20))
    }

    @Test fun jumpsToAnExactEpisodeInALongShowAndOnlyBuildsItsPage() {
        val numbers = (1..1125).toList()
        val target = jumpEpisode("1100", numbers)!!
        val start = episodePageStart(numbers, target)
        assertEquals(1100, target)
        assertEquals((1089..1104).toList(), numbers.drop(start).take(16))
        assertEquals(listOf(1121,1122,1123,1124,1125), numbers.drop(episodePageStart(numbers, 1125)).take(16))
    }

    @Test fun rejectsGapsAndInvalidInputWithoutPickingADifferentEpisode() {
        val numbers = listOf(1, 3, 31, 1100)
        assertNull(jumpEpisode("2", numbers))
        assertNull(jumpEpisode("0", numbers))
        assertNull(jumpEpisode("99999999999999", numbers))
        assertNull(jumpEpisode("hello", numbers))
        assertEquals(31, jumpEpisode(" 31 ", numbers))
        assertEquals(0, episodePageStart(emptyList(), 1100))
    }
}
