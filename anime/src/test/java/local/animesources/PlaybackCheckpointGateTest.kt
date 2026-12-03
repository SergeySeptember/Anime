package local.animesources

import org.junit.Assert.*
import org.junit.Test

class PlaybackCheckpointGateTest {
    @Test fun pausedPlayerDoesNotPublishItsOldPositionAfterAnotherDeviceAdvances() {
        val player = PlaybackCheckpointGate()
        assertTrue(player.changed(60_000, 1_440_000, false))
        // Remote progress is now 90 seconds. Polling and leaving this paused player must not
        // turn its unchanged 60-second sample into a new local viewing action.
        repeat(4) { assertFalse(player.changed(60_000, 1_440_000, false)) }
        assertFalse(player.changed(60_007, 1_440_000, false)) // Audio clock settles after pause.
        assertFalse(player.changed(60_008, 1_440_100, false)) // Metadata alone is not fresh progress.
        assertTrue(player.changed(61_000, 1_440_000, false)) // Actual playback resumes locally.
        assertTrue(player.changed(51_000, 1_440_000, false)) // Intentional rewind is valid.
    }

    @Test fun invalidDurationDoesNotConsumeCheckpointAndCompletionIsWrittenOnce() {
        val player = PlaybackCheckpointGate()
        assertFalse(player.changed(60_000, -1, false))
        assertTrue(player.changed(60_000, 60_000, false))
        assertTrue(player.changed(60_000, 60_000, true))
        assertFalse(player.changed(60_000, 60_000, true))
    }
}
