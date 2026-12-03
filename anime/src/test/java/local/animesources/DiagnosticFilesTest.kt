package local.animesources

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DiagnosticFilesTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun retainsRecentEventsAcrossRestartWithAtMostThreeBoundedFiles() {
        val folder = temporary.newFolder()
        repeat(12) { appendDiagnosticLine(folder, "event-$it", 16) }
        val lines = listOf("previous-2.log", "previous-1.log", "current.log").flatMap { folder.resolve(it).readLines() }
        assertEquals("event-11", lines.last())
        assertFalse(lines.contains("event-0"))
        assertEquals(lines.map { it.substringAfter('-').toInt() }.sorted(), lines.map { it.substringAfter('-').toInt() })
        appendDiagnosticLine(folder, "after-restart", 16)
        assertEquals("after-restart", folder.resolve("current.log").readLines().last())
        assertEquals(3, folder.listFiles()!!.size)
        assertTrue(folder.listFiles()!!.all { it.length() <= 16 })
    }

    @Test fun rejectsOversizedEventsWithoutExceedingStorageLimit() {
        val folder = temporary.newFolder()
        appendDiagnosticLine(folder, "small", 16)
        try { appendDiagnosticLine(folder, "x".repeat(100), 16); fail("Expected bounded event") }
        catch (_: java.io.IOException) { }
        assertEquals("small\n", folder.resolve("current.log").readText())
    }
}
