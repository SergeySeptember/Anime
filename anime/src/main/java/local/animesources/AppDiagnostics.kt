package local.animesources

import android.content.Context
import android.os.SystemClock
import android.util.Log
import java.io.File
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/** Local bounded diagnostics. Only fixed labels, numeric metrics, hashed title IDs and safe errors. */
internal object AppDiagnostics {
    private val sequence = AtomicLong()
    private val storageFailureReported = java.util.concurrent.atomic.AtomicBoolean()
    private val writer = ThreadPoolExecutor(1, 1, 30, TimeUnit.SECONDS, ArrayBlockingQueue(256), ThreadPoolExecutor.DiscardPolicy())
    @Volatile private var directory: File? = null

    fun initialize(context: Context) {
        directory = context.noBackupFilesDir.resolve("diagnostics")
        event("app_start", metrics = mapOf("version" to BuildConfig.VERSION_CODE.toLong(), "sdk" to android.os.Build.VERSION.SDK_INT.toLong()))
    }

    fun event(operation: String, ref: TitleRef? = null, source: AnimeSource? = ref?.source, episode: Int? = null,
              provider: String? = null, outcome: String = "ok", error: Throwable? = null,
              metrics: Map<String, Long> = emptyMap(), trace: Long? = null, variant: String? = null) {
        val line = buildString {
            append("ts=${System.currentTimeMillis()} thread=${Thread.currentThread().id} op=${diagnosticLabel(operation)} outcome=${diagnosticLabel(outcome)}")
            trace?.let { append(" trace=$it") }
            source?.let { append(" source=${it.name}") }
            ref?.let { append(" title=${it.id.take(12)}") }
            episode?.let { append(" episode=$it") }
            provider?.let { append(" provider=${diagnosticLabel(it)}") }
            variant?.let { append(" variant=${diagnosticFingerprint(it)}") }
            metrics.forEach { (key, value) -> append(" ${diagnosticLabel(key)}=$value") }
            error?.let { append(" ${diagnosticFailure(it)}") }
        }
        if (error == null) Log.d("AnimeDiag", line) else Log.w("AnimeDiag", line)
        val folder = directory ?: return
        writer.execute {
            runCatching {
                appendDiagnosticLine(folder, line)
            }.onFailure {
                if (storageFailureReported.compareAndSet(false, true)) Log.w("AnimeDiag", "op=diagnostic_storage outcome=unavailable ${diagnosticFailure(it)}")
            }
        }
    }

    fun <T> measure(operation: String, ref: TitleRef? = null, source: AnimeSource? = ref?.source,
                    episode: Int? = null, provider: String? = null, variant: String? = null, block: () -> T): T {
        val trace = sequence.incrementAndGet()
        val start = SystemClock.elapsedRealtime()
        event(operation, ref, source, episode, provider, "start", trace = trace, variant = variant)
        try {
            val result = block()
            val metrics = mutableMapOf("ms" to (SystemClock.elapsedRealtime() - start))
            when (result) {
                is Collection<*> -> metrics["count"] = result.size.toLong()
                is Map<*, *> -> metrics["count"] = result.size.toLong()
                is EpisodeAvailability -> metrics["count"] = result.numbers.size.toLong()
            }
            event(operation, ref, source, episode, provider,
                outcome = if (result is EpisodeAvailability && result.incomplete) "partial" else "ok",
                metrics = metrics, trace = trace, variant = variant)
            return result
        } catch (error: Exception) {
            event(operation, ref, source, episode, provider, "failed", error, mapOf("ms" to (SystemClock.elapsedRealtime() - start)), trace, variant)
            throw error
        }
    }
}
