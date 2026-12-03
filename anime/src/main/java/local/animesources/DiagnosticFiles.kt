package local.animesources

import java.io.File
import java.io.IOException

/** Rotation failures stop file logging instead of letting current.log grow without a bound. */
internal fun appendDiagnosticLine(folder: File, line: String, limit: Long = 1_048_576) {
    val bytes = (line + "\n").toByteArray(Charsets.UTF_8)
    if (bytes.size > limit) throw IOException("Diagnostic event too large")
    if (!folder.isDirectory && !folder.mkdirs()) throw IOException("Diagnostic directory unavailable")
    val current = folder.resolve("current.log")
    if (current.length() + bytes.size > limit) {
        val older = folder.resolve("previous-2.log")
        val previous = folder.resolve("previous-1.log")
        if (older.exists() && !older.delete()) throw IOException("Diagnostic rotation unavailable")
        if (previous.exists() && !previous.renameTo(older)) throw IOException("Diagnostic rotation unavailable")
        if (current.exists() && !current.renameTo(previous)) throw IOException("Diagnostic rotation unavailable")
    }
    current.appendBytes(bytes)
}
