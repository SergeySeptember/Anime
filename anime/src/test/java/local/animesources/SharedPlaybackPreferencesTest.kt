package local.animesources

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class SharedPlaybackPreferencesTest {
    @Test fun sharesOnlyChoicesAndPreservesExplicitEmptySelection() {
        val choices = SharedPlaybackPreferences(setOf("Alloha", "AnimeLIB"), emptySet())
        val body = choices.json()
        assertEquals(setOf("players", "voices"), body.keys().asSequence().toSet())
        assertEquals(choices, SharedPlaybackPreferences.parse(body))
        val update = LibraryUpdate("p:playback", body.toString(), 123, "b".repeat(36))
        assertEquals(update, LibraryUpdate.read(update.json()))
        assertNull(LibraryUpdate.read(update.copy(key = "p:account").json()))
    }

    @Test fun supportsLargeVoiceSelectionAndRejectsMalformedPreferences() {
        val choices = SharedPlaybackPreferences(setOf("AnimeLIB"), (1..400).map { "Студия озвучки $it" }.toSet())
        val update = LibraryUpdate("p:playback", choices.json().toString(), 123, "b".repeat(36))
        assertTrue(update.body.length > 2800)
        assertEquals(update, LibraryUpdate.read(update.json()))
        assertNull(SharedPlaybackPreferences.parse(JSONObject("""{"players":[3],"voices":[]}""")))
        assertNull(SharedPlaybackPreferences.parse(JSONObject("""{"players":[],"voices":[""]}""")))
    }
}
