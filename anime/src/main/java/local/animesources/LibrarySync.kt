package local.animesources

import android.content.Context
import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.URI
import java.util.concurrent.Executors
import javax.net.ssl.HttpsURLConnection

internal enum class SyncStatus { Local, Connecting, Synced, Unavailable }

internal object LibrarySync {
    private val executor = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val callbacks = mutableListOf<() -> Unit>()
    private val observers = mutableSetOf<() -> Unit>()
    @Synchronized fun observe(observer: () -> Unit) { observers.add(observer) }
    @Synchronized fun stopObserving(observer: () -> Unit) { observers.remove(observer) }
    private var running = false
    private var queued = false
    @Volatile var status = SyncStatus.Local
        private set

    @Synchronized fun request(context: Context, finished: (() -> Unit)? = null) {
        if (finished != null) callbacks.add(finished)
        if (running) {
            queued = true
            return
        }
        running = true
        val application = context.applicationContext
        executor.execute {
            do {
                try {
                    val config = readConfig(application)
                    status = if (config == null) {
                        SyncStatus.Local
                    } else {
                        status = SyncStatus.Connecting
                        val store = LibraryStore.get(application)
                        store.prepareSync(config.identity)
                        val complete = exchange(store, config, application)
                        if (!complete) synchronized(this) { queued = true }
                        if (complete) SyncStatus.Synced else SyncStatus.Connecting
                    }
                } catch (error: Exception) {
                    status = SyncStatus.Unavailable
                    AppDiagnostics.event("library_sync", outcome = "failed", error = error)
                }
            } while (notifyAndContinue())
        }
    }

    @Synchronized private fun notifyAndContinue(): Boolean {
        val repeat = queued
        if (!repeat) {
            callbacks.forEach { main.post(it) }
            callbacks.clear()
            observers.forEach { main.post(it) }
        }
        queued = false
        running = repeat
        return repeat
    }

    private fun readConfig(context: Context): SyncConfig? {
        val config = context.noBackupFilesDir.resolve("anime-sync.json")
        if (!config.isFile) return null
        if (config.length() > 2048) throw IOException("Invalid sync configuration")
        val json = JSONObject(config.readText())
        val uri = URI(json.getString("url"))
        val token = json.getString("token")
        if (uri.scheme != "https" || uri.host == null || uri.userInfo != null ||
            uri.query != null || uri.fragment != null || !token.matches(Regex("[A-Za-z0-9_-]{32,128}"))) {
            throw IOException("Invalid sync configuration")
        }
        return SyncConfig(uri.resolve("/v1/sync"), token)
    }

    private fun exchange(store: LibraryStore, config: SyncConfig, context: Context): Boolean {
        repeat(4) {
            val cursor = store.cursor()
            val pending = store.pending()
            val request = JSONObject()
                .put("cursor", cursor)
                .put("updates", JSONArray(pending.map { it.json() }))
            val response = post(config, request)
            val nextCursor = response.getLong("cursor")
            if (nextCursor < cursor) throw IOException("Invalid sync cursor")
            val rows = response.getJSONArray("updates")
            val updates = (0 until rows.length()).map { index ->
                LibraryUpdate.read(rows.getJSONObject(index)) ?: throw IOException("Invalid sync row")
            }
            store.merge(pending, updates, nextCursor, context)
            AppDiagnostics.event("sync_batch", metrics = mapOf("sent" to pending.size.toLong(), "received" to updates.size.toLong(),
                "more" to if (response.optBoolean("more")) 1L else 0L))
            // Migrate old explicit preferences only after the first pull: a new installation
            // must not replace the established profile with its local defaults.
            store.capturePlaybackPreferences(context)
            if (!response.optBoolean("more") && store.pending().isEmpty()) return true
        }
        return false
    }

    private fun post(config: SyncConfig, payload: JSONObject): JSONObject = AppDiagnostics.measure("sync_http") {
        val connection = config.url.toURL().openConnection() as HttpsURLConnection
        try {
            connection.requestMethod = "POST"
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 5_000
            connection.readTimeout = 5_000
            connection.doOutput = true
            connection.setRequestProperty("Authorization", "Bearer ${config.token}")
            connection.setRequestProperty("Content-Type", "application/json")
            val bytes = payload.toString().toByteArray(Charsets.UTF_8)
            connection.setFixedLengthStreamingMode(bytes.size)
            connection.outputStream.use { it.write(bytes) }
            if (connection.responseCode != 200) throw HttpResponseFailure(connection.responseCode)
            val body = connection.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                val buffer = CharArray(8192)
                buildString {
                    while (true) {
                        val length = reader.read(buffer)
                        if (length < 0) break
                        if (this.length + length > 2_000_000) throw IOException("Sync response is too large")
                        append(buffer, 0, length)
                    }
                }
            }
            JSONObject(body)
        } finally {
            connection.disconnect()
        }
    }

    private data class SyncConfig(val url: URI, val token: String) {
        val identity: String = java.security.MessageDigest.getInstance("SHA-256")
            .digest("$url:$token".toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
    }
}
