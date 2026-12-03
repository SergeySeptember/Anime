package local.animesources

import org.json.JSONObject
import org.jsoup.Jsoup
import java.io.IOException

internal data class CvhEpisode(val number: Int, val id: String, val label: String)

// Public CVH player interface also used by the official YummyAnime Lampa plugin.
internal object CvhPlayback {
    const val REFERER = "https://ru.yummyani.me/"
    private const val API = "https://plapi.cdnvideohub.com/api/v1/player/sv"
    private val videoId = Regex("[A-Za-z0-9_.-]{1,100}")
    private val qualities = listOf(
        Triple("Auto", "Авто (HLS)", "hlsUrl"),
        Triple("2160", "2160p", "mpeg4kUrl"),
        Triple("QHD", "QHD", "mpegQhdUrl"),
        Triple("2K", "2K", "mpeg2kUrl"),
        Triple("1080", "1080p", "mpegFullHdUrl"),
        Triple("720", "720p", "mpegHighUrl"),
        Triple("480", "480p", "mpegMediumUrl"),
        Triple("360", "360p", "mpegLowUrl"),
        Triple("240", "240p", "mpegLowestUrl")
    )

    fun episodes(animeId: String, userAgent: String): List<CvhEpisode> {
        require(animeId.matches(Regex("[0-9]{1,12}")))
        val publisher = 745
        val response = get("$API/playlist?pub=$publisher&id=$animeId&aggr=mali", userAgent)
        return parsePlaylist(response)
    }

    fun parsePlaylist(response: JSONObject): List<CvhEpisode> {
        val items = response.optJSONArray("items") ?: return emptyList()
        val serial = response.optBoolean("isSerial", true)
        return (0 until items.length()).mapNotNull { index ->
            val item = items.optJSONObject(index) ?: return@mapNotNull null
            val episode = if (serial) item.optInt("episode") else 1
            if (episode !in 1..10000) return@mapNotNull null
            val id = item.optString("vkId")
            if (!id.matches(videoId)) return@mapNotNull null
            val label = listOf(item.optString("voiceStudio"), item.optString("voiceType"))
                .filter(String::isNotBlank).distinct().joinToString(" · ").take(120)
            CvhEpisode(episode, id, label.ifBlank { "CVH" })
        }.distinctBy { it.number to it.id }
    }

    fun streams(id: String, userAgent: String): List<PublicStream> {
        require(id.matches(videoId))
        val sources = get("$API/video/$id", userAgent).optJSONObject("sources") ?: return emptyList()
        return qualities.mapNotNull { (key, label, field) ->
            val mime = if (key == "Auto") "application/x-mpegURL" else "video/mp4"
            publicStream(sources.optString(field), label, mime)?.copy(
                playbackUserAgent = userAgent, resumeKey = "cvh:$id:$key", referer = REFERER
            )
        }
    }

    fun savedId(key: String): String? {
        val parts = key.split(':')
        if (parts.size != 3 || parts[0] != "cvh" || !parts[1].matches(videoId)) return null
        return parts[1]
    }

    private fun get(url: String, userAgent: String): JSONObject {
        val agent = userAgent.takeIf(String::isNotBlank) ?: throw IOException("Missing playback user agent")
        val response = Jsoup.connect(url).userAgent(agent).referrer(REFERER)
            .header("Accept", "application/json").ignoreContentType(true).followRedirects(false)
            .timeout(10_000).maxBodySize(1_000_000).execute()
        if (response.statusCode() != 200) throw IOException("CVH response ${response.statusCode()}")
        return JSONObject(response.body())
    }
}
