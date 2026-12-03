package local.animesources

import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.nodes.Document
import java.net.URI

internal data class PublicStream(
    val url: String, val label: String, val mime: String?,
    val playbackUserAgent: String = "", val resumeKey: String = label, val referer: String = "", val sessionKey: String = ""
)

internal data class TitleDetails(
    val released: Int?, val movie: Boolean, val streams: List<PublicStream>,
    val streamsByEpisode: Map<Int, List<PublicStream>> = if (streams.isEmpty()) emptyMap() else mapOf(1 to streams)
) {
    companion object {
        fun load(ref: TitleRef): TitleDetails = parse(ref, SourceCatalog.page(ref.source, ref.url))

        fun parse(ref: TitleRef, document: Document): TitleDetails {
            val schema = document.select("script[type=application/ld+json]").mapNotNull {
                runCatching { JSONObject(it.data()) }.getOrNull()
            }
            val movie = ref.source.adapter.movie(document) ?: (
                schema.any { it.optString("@type") == "Movie" } ||
                    document.select("meta[property=og:type]").any { it.attr("content") == "video.movie" }
                )
            val released = if (movie) 1 else explicitEpisodeCount(document) ?: ref.source.adapter.released(document)
            val streams = if (movie) {
                val base = URI(document.location())
                val files = document.select("video[src], video source[src]").mapNotNull { element ->
                    val label = element.attr("label").ifBlank { element.attr("data-quality") }
                    publicStream(element.absUrl("src"), label, element.attr("type"))
                }
                val videos = schema.flatMap { item ->
                    if (item.optString("@type") == "VideoObject") listOf(item)
                    else when (val video = item.opt("video")) {
                        is JSONObject -> listOf(video)
                        is JSONArray -> (0 until video.length()).mapNotNull(video::optJSONObject)
                        else -> emptyList()
                    }
                }.mapNotNull { item ->
                    val url = runCatching { base.resolve(item.optString("contentUrl")).toString() }.getOrNull()
                    publicStream(url.orEmpty(), item.optString("name"), item.optString("encodingFormat"))
                }
                (files + videos).distinctBy(PublicStream::url)
            } else {
                emptyList()
            }
            if (movie) return TitleDetails(released, true, streams)
            val episodes = document.select("[data-episode-number]").mapNotNull { element ->
                val number = element.attr("data-episode-number").toIntOrNull()?.takeIf { it in 1..10000 }
                    ?: return@mapNotNull null
                val files = element.select("video[src], video source[src]").mapNotNull { file ->
                    publicStream(file.absUrl("src"), file.attr("label").ifBlank { file.attr("data-quality") }, file.attr("type"))
                }
                if (files.isEmpty()) null else number to files
            }.groupBy({ it.first }, { it.second }).mapValues { (_, matches) -> matches.flatten().distinctBy(PublicStream::url) }
            return TitleDetails(released, false, emptyList(), episodes)
        }

        private fun explicitEpisodeCount(document: Document): Int? {
            // The first number in "7 из 12" is the published count on AnimeLIB.
            val count = document.select("dt").firstOrNull { it.text().equals("Эпизодов", ignoreCase = true) }
                ?.nextElementSibling()?.takeIf { it.tagName() == "dd" }?.text()
                ?.let { Regex("^([0-9]{1,4})(?:\\s+из\\s+[0-9]{1,4})?$").matchEntire(it) }
                ?.groupValues?.get(1)?.toIntOrNull()
            if (count != null) return count
            val numbers = document.select("[data-episode-number], .episode_list a, .player-episode-picker a")
                .mapNotNull { row ->
                    row.attr("data-episode-number").toIntOrNull() ?: Regex(
                        "^(?:серия|эпизод)?\\s*([0-9]{1,4})\\s*(?:серия|эпизод)?$",
                        RegexOption.IGNORE_CASE
                    ).matchEntire(row.text())?.groupValues?.get(1)?.toIntOrNull()
                }
            return numbers.maxOrNull()
        }
    }
}

internal fun publicStream(url: String, label: String = "", declaredType: String = ""): PublicStream? {
    val uri = runCatching { URI(url) }.getOrNull() ?: return null
    if (uri.scheme != "https" || uri.host == null || uri.userInfo != null || url.length > 4000) return null
    val path = uri.path.orEmpty().lowercase()
    val mime = when {
        path.endsWith(".m3u8") || declaredType.equals("application/x-mpegURL", ignoreCase = true) ||
            declaredType.equals("application/vnd.apple.mpegurl", ignoreCase = true) -> "application/x-mpegURL"
        path.endsWith(".mp4") || declaredType.equals("video/mp4", ignoreCase = true) -> "video/mp4"
        path.endsWith(".webm") || declaredType.equals("video/webm", ignoreCase = true) -> "video/webm"
        else -> return null
    }
    return PublicStream(url, label.take(150), mime)
}
