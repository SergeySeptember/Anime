package local.animesources

import org.json.JSONObject
import java.net.URI
import java.security.MessageDigest
import java.text.Normalizer
import java.util.Locale

internal enum class LibraryStatus {
    Watching, Planned, Completed, OnHold
}

/** Keep library state when an adapter is removed and the same title is found elsewhere. */
internal fun rebindUnsupportedReference(body: JSONObject, available: List<TitleRef>): JSONObject? {
    val old = body.optJSONObject("ref") ?: return null
    if (AnimeSource.entries.any { it.name == old.optString("source") }) return null
    val name = old.optString("name").takeIf { it.isNotBlank() } ?: return null
    val ref = available.firstOrNull { it.id == titleId(name) } ?: return null
    return JSONObject(body.toString()).put("ref", ref.json())
}

internal data class TitleRef(val source: AnimeSource, val name: String, val url: String) {
    val id: String get() = titleId(name)

    fun watchPage(): String = source.adapter.playerPage(URI(url)).toASCIIString()

    fun acceptsPlayback(uri: URI): Boolean {
        if (!source.allows(uri)) return false
        val title = URI(url)
        val path = uri.path.trimEnd('/')
        return path == title.path.trimEnd('/') || path == source.adapter.playerPage(title).path.trimEnd('/')
    }

    fun json() = JSONObject().put("source", source.name).put("name", name).put("url", url)

    companion object {
        fun parse(json: JSONObject): TitleRef? {
            val source = AnimeSource.entries.firstOrNull { it.name == json.optString("source") } ?: return null
            val name = json.optString("name").trim()
            val url = json.optString("url")
            val uri = runCatching { URI(url) }.getOrNull() ?: return null
            if (name.isBlank() || name.length > 300 || url.length > 700 || !source.acceptsTitle(uri)) return null
            return TitleRef(source, name, url)
        }
    }
}

internal fun titleId(name: String): String {
    val normalized = Normalizer.normalize(name, Normalizer.Form.NFKC)
        .lowercase(Locale.ROOT).replace('ё', 'е').replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()
    val digest = MessageDigest.getInstance("SHA-256").digest(normalized.toByteArray())
    return buildString(digest.size * 2) {
        val digits = "0123456789abcdef"
        for (byte in digest) {
            val value = byte.toInt() and 0xff
            append(digits[value ushr 4])
            append(digits[value and 15])
        }
    }
}

internal data class LibraryTitle(
    val ref: TitleRef,
    val status: LibraryStatus? = null,
    val tracked: Boolean = false,
    val seenEpisodes: Int = 0
) {
    fun json() = JSONObject()
        .put("ref", ref.json())
        .put("status", status?.name ?: JSONObject.NULL)
        .put("tracked", tracked)
        .put("seen", seenEpisodes)

    companion object {
        fun parse(json: JSONObject): LibraryTitle? {
            val ref = json.optJSONObject("ref")?.let(TitleRef::parse) ?: return null
            val status = LibraryStatus.entries.firstOrNull { it.name == json.optString("status") }
            return LibraryTitle(ref, status, json.optBoolean("tracked"), json.optInt("seen").coerceIn(0, 10000))
        }
    }
}

internal data class EpisodeProgress(
    val ref: TitleRef,
    val number: Int,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val playedAt: Long = 0,
    val watched: Boolean = false,
    val pageUrl: String = ref.url,
    val variant: String = ""
) {
    fun json() = JSONObject()
        .put("ref", ref.json()).put("number", number).put("position", positionMs)
        .put("duration", durationMs).put("played", playedAt).put("watched", watched)
        .put("page", pageUrl).put("variant", variant)

    companion object {
        fun parse(json: JSONObject): EpisodeProgress? {
            val ref = json.optJSONObject("ref")?.let(TitleRef::parse) ?: return null
            val number = json.optInt("number")
            if (number !in 1..10000) return null
            val page = json.optString("page", ref.url)
            return EpisodeProgress(
                ref, number, json.optLong("position").coerceIn(0, MAX_VIDEO_MS),
                json.optLong("duration").coerceIn(0, MAX_VIDEO_MS),
                json.optLong("played").coerceAtLeast(0), json.optBoolean("watched"),
                stablePlaybackPage(ref, page),
                json.optString("variant").take(150)
            )
        }
    }
}

internal const val MAX_VIDEO_MS = 24 * 60 * 60 * 1_000L

internal fun stablePlaybackPage(ref: TitleRef, page: String): String {
    val uri = runCatching { URI(page) }.getOrNull() ?: return ref.url
    if (!ref.acceptsPlayback(uri)) return ref.url
    val episodeOptions = uri.rawQuery.orEmpty().split('&').filter {
        it.matches(Regex("(?:episode|series|seria|ep)=[0-9]{1,5}"))
    }.distinct().take(4)
    return URI(uri.scheme, uri.authority, uri.path, episodeOptions.joinToString("&").ifBlank { null }, null).toASCIIString()
}

internal data class LibraryUpdate(val key: String, val body: String, val changedAt: Long, val writer: String) {
    fun isAfter(other: LibraryUpdate) = changedAt > other.changedAt ||
        (changedAt == other.changedAt && writer > other.writer)

    fun json() = JSONObject().put("key", key).put("body", body).put("changedAt", changedAt).put("writer", writer)

    companion object {
        fun read(json: JSONObject): LibraryUpdate? {
            val key = json.optString("key")
            val body = json.optString("body")
            val version = json.optLong("changedAt")
            val writer = json.optString("writer")
            if (version <= 0 || body.length !in 1..(if (key == "p:playback") 300_000 else 2800) || !writer.matches(Regex("[a-f0-9-]{36}"))) return null
            val parsed = runCatching { JSONObject(body) }.getOrNull() ?: return null
            val validKey = when {
                key == "p:playback" -> SharedPlaybackPreferences.parse(parsed)?.let { key }
                key.startsWith("t:") -> LibraryTitle.parse(parsed)?.let { "t:${it.ref.id}" }
                key.startsWith("e:") -> EpisodeProgress.parse(parsed)?.let { "e:${it.ref.id}:${it.number}" }
                else -> null
            }
            return if (validKey == key) LibraryUpdate(key, body, version, writer) else null
        }
    }
}

internal fun positionLabel(ms: Long): String {
    val seconds = ms.coerceAtLeast(0) / 1000
    return if (seconds >= 3600) {
        "%d:%02d:%02d".format(Locale.ROOT, seconds / 3600, seconds / 60 % 60, seconds % 60)
    } else {
        "%02d:%02d".format(Locale.ROOT, seconds / 60, seconds % 60)
    }
}
