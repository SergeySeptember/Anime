package local.animesources

import org.junit.Assert.*
import org.junit.Test

class PlaybackResumeGateTest {
    @Test fun shorterEditionStartsAtZeroInsteadOfImmediatelyEnding() {
        assertEquals(0L, PlaybackResumeGate(1_351_496).resolve(1_288_330))
        assertEquals(0L, PlaybackResumeGate(1_288_330).resolve(1_288_330))
    }

    @Test fun validPositionIncludingTheLastSecondIsPreserved() {
        assertEquals(139_723L, PlaybackResumeGate(139_723).resolve(1_288_330))
        assertEquals(1_288_329L, PlaybackResumeGate(1_288_329).resolve(1_288_330))
    }

    @Test fun missingDurationDoesNotConsumeSavedPositionOrAllowCheckpoint() {
        val gate = PlaybackResumeGate(600_000)
        assertNull(gate.resolve(Long.MIN_VALUE + 1))
        assertNull(gate.resolve(0))
        assertTrue(gate.pending)
        assertEquals(600_000L, gate.resolve(1_200_000))
        assertFalse(gate.pending)
    }

    @Test fun laterTimelineUpdatesDoNotUndoUserSeeksOrRestorePositionAgain() {
        val gate = PlaybackResumeGate(600_000)
        assertEquals(600_000L, gate.resolve(1_200_000))
        assertNull(gate.resolve(500_000))
        assertNull(gate.resolve(1_200_000))
        assertEquals(0L, PlaybackResumeGate(-1).resolve(1_200_000))
    }
}
