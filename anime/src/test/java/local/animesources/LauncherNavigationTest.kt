package local.animesources

import org.junit.Assert.*
import org.junit.Test

class LauncherNavigationTest {
    @Test fun launcherReentryKeepsTheTitleOrPlayerUnderneath() {
        assertTrue(duplicateLauncherStart(false, "android.intent.action.MAIN", true, false))
        assertFalse(duplicateLauncherStart(true, "android.intent.action.MAIN", true, false))
    }

    @Test fun explicitNavigationAndNonLauncherStartsAreNotDiscarded() {
        assertFalse(duplicateLauncherStart(false, "android.intent.action.MAIN", true, true))
        assertFalse(duplicateLauncherStart(false, "android.intent.action.VIEW", true, false))
        assertFalse(duplicateLauncherStart(false, null, false, false))
        assertFalse(duplicateLauncherStart(false, "android.intent.action.MAIN", false, false))
    }
}
