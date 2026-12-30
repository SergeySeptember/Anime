package local.animesources

import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.net.URLEncoder
import android.os.SystemClock

internal object AnimeLibPlayback {
    private val slug = Regex("[0-9]{1,10}--[A-Za-z0-9_-]{1,200}")
    private var videoServers = emptyList<String>()
    private var serversUntil = 0L

    @Synchronized private fun servers(): List<String> {
        if (videoServers.isNotEmpty() && serversUntil > SystemClock.elapsedRealtime()) return videoServers
        val data = get("/constants?fields%5B%5D=videoServers").optJSONObject("data")?.optJSONArray("videoServers") ?: JSONArray()
        val available = (0 until data.length()).mapNotNull { data.optJSONObject(it)?.optString("url") }.filter { url ->
            val uri = runCatching { URI(url) }.getOrNull()
            uri?.scheme == "https" && uri.userInfo == null && uri.port in listOf(-1, 443) &&
                (uri.host?.endsWith(".cdnlibs.org") == true || uri.host?.endsWith(".imglib.info") == true)
        }
        if (available.isNotEmpty()) { videoServers = available; serversUntil = SystemClock.elapsedRealtime() + 20 * 60_000 }
        return available
    }

    fun catalog(query: String): List<AnimeTitle> {
        val filter = if (query.isBlank()) "" else "&q=" + encode(query)
        val data = get("/anime?site_id=5$filter").optJSONArray("data") ?: return emptyList()
        return parseTitles(data).take(20)
    }

    fun front(): List<AnimeTitle> = parseTitles(get("/").optJSONObject("data")?.optJSONArray("popular") ?: JSONArray()).take(100)

    fun parseTitles(data: JSONArray): List<AnimeTitle> = (0 until data.length()).mapNotNull { index ->
            val item = data.optJSONObject(index) ?: return@mapNotNull null
            if (item.optString("model", "anime") != "anime") return@mapNotNull null
            val id = item.optString("slug_url").takeIf(slug::matches) ?: return@mapNotNull null
            val title = item.optString("rus_name").ifBlank { item.optString("name") }.trim()
            if (title.isBlank() || title.length > 300) return@mapNotNull null
            val poster = item.optJSONObject("cover")?.let { cover ->
                listOf("md", "default", "thumbnail").firstNotNullOfOrNull { posterUrl(cover.optString(it)) }
            }
            AnimeTitle(title, "https://animelib.org/ru/anime/$id", poster)
        }

    fun episodes(ref: TitleRef): Map<Int, String> {
        require(ref.source == AnimeSource.AnimeLib)
        val id = URI(ref.url).path.trimEnd('/').substringAfterLast('/')
        require(slug.matches(id))
        val entries = mutableListOf<JSONObject>()
        var page = 1
        do {
            val response = get("/episodes?anime_id=${encode(id)}&page=$page")
            val data = response.optJSONArray("data") ?: break
            for (index in 0 until data.length()) {
                val entry = data.optJSONObject(index) ?: continue
                entries += entry
            }
            page++
            val next = response.optJSONObject("links")?.optString("next").orEmpty()
        } while (next.isNotBlank() && next != "null" && page <= 30)
        return animeLibEpisodeIndex(entries)
    }

    fun forEpisode(ref: TitleRef, number: Int, id: String): List<EpisodeOption> {
        require(id.matches(Regex("[0-9]{1,12}")))
        val response = get("/episodes/$id")
        val players = response.optJSONObject("data")?.optJSONArray("players") ?: JSONArray()
        val hasNative = (0 until players.length()).any { players.optJSONObject(it)?.optJSONObject("video") != null }
        return parseEpisode(ref, number, response, if (hasNative) servers() else emptyList()).also { options ->
            android.util.Log.d("AnimePlayback", "source=AnimeLib episode=$number published=${response.optJSONObject("data")?.optJSONArray("players")?.length()} resolved=${options.size} providers=${options.groupingBy { it.provider }.eachCount()} nativeQualities=${options.filter { it.files.isNotEmpty() }.associate { it.voice to it.files.map(PublicStream::label).distinct() }}")
        }
    }

    fun parseEpisode(ref: TitleRef, number: Int, response: JSONObject, servers: List<String> = emptyList()): List<EpisodeOption> {
        val episode = response.optJSONObject("data") ?: return emptyList()
        if (episode.optString("number").toIntOrNull() != number) return emptyList()
        val players = episode.optJSONArray("players") ?: return emptyList()
        return mergeNativeOptions((0 until players.length()).mapNotNull { index ->
            val item = players.optJSONObject(index) ?: return@mapNotNull null
            val voice = item.optJSONObject("team")?.optString("name").orEmpty().trim().take(120)
                .ifBlank { item.optJSONObject("translation_type")?.optString("label").orEmpty() }
                .ifBlank { "AnimeLIB" }
            val video = KodikPlayback.video(item.optString("id"), item.optString("src"), number)
                ?.copy(publisher = AnimeSource.AnimeLib)
            if (video != null) return@mapNotNull EpisodeOption(ref, number, voice, kodik = video)
            val files = item.optJSONObject("video")?.optJSONArray("quality") ?: JSONArray()
            val streams = (0 until files.length()).flatMap { position ->
                val file = files.optJSONObject(position) ?: return@flatMap emptyList()
                val quality = file.optInt("quality").takeIf { it in 144..4320 } ?: return@flatMap emptyList()
                val href = file.optString("href")
                val uri = runCatching { URI(href) }.getOrNull() ?: return@flatMap emptyList()
                val urls = when {
                    uri.scheme == "https" -> listOf(href)
                    href.startsWith("//") -> listOf("https:$href")
                    uri.scheme == null && href.isNotBlank() -> servers.map { it + href }
                    else -> emptyList()
                }
                urls.mapNotNull { url -> publicStream(url, "${quality}p", "video/mp4")?.copy(
                    referer = "https://animelib.org/", resumeKey = "anilib:${item.optString("id")}:$quality"
                ) }
            }
            if (streams.isEmpty()) null else EpisodeOption(ref, number, voice, files = orderedQualities(streams), nativeProvider = "AnimeLIB")
        })
    }

    private fun encode(value: String) = URLEncoder.encode(value, Charsets.UTF_8.name())

    internal fun get(path: String): JSONObject = AnimeLibAccount.get(path)
}

/** Specials can reuse the main episode's number. Never replace that episode with a special. */
internal fun animeLibEpisodeIndex(entries: List<JSONObject>): Map<Int, String> {
    val result = linkedMapOf<Int, String>()
    entries.sortedBy { if (it.optJSONObject("status")?.optString("id") == "default") 0 else 1 }.forEach { entry ->
        val number = entry.optString("number").toIntOrNull()?.takeIf { it in 1..10000 } ?: return@forEach
        val id = entry.optLong("id").takeIf { it > 0 } ?: return@forEach
        result.putIfAbsent(number, id.toString())
    }
    return result.toSortedMap()
}
