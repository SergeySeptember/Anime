package local.animesources

import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder

internal object YummyPlayback {
    private const val BASE = "https://api.yani.tv"
    private val digits = Regex("[0-9]{1,12}")
    private val slugPattern = Regex("[a-z0-9_-]{1,180}")

    fun search(query: String): List<AnimeTitle> {
        val results = request("/anime?q=${encode(query)}&limit=20").optJSONArray("response") ?: return emptyList()
        return parseTitles(results)
    }

    fun watchOrder(ref: TitleRef): List<WatchOrderEntry> {
        require(ref.source == AnimeSource.YummyAnime)
        val slug = URI(ref.url).path.trimEnd('/').substringAfterLast('/')
        require(slugPattern.matches(slug))
        val title = request("/anime/${encode(slug)}").optJSONObject("response") ?: return emptyList()
        if (title.optString("anime_url") != slug) return emptyList()
        return parseWatchOrder(title.optJSONArray("viewing_order") ?: JSONArray())
    }

    fun discoveryPage(top: Boolean, offset: Int, count: Int = 24): List<AnimeTitle> {
        require(offset >= 0 && count in 1..100)
        if (top && offset >= 100) return emptyList()
        val limit = if (top) minOf(count, 100 - offset) else count
        val sort = if (top) "top&sort_forward=true" else "id&sort_forward=false"
        return parseTitles(request("/anime?sort=$sort&offset=$offset&limit=$limit").optJSONArray("response") ?: JSONArray())
    }

    fun parseTitles(results: JSONArray): List<AnimeTitle> {
        return (0 until results.length()).mapNotNull { index ->
            val result = results.optJSONObject(index) ?: return@mapNotNull null
            val title = result.optString("title").trim().takeIf { it.length in 1..300 } ?: return@mapNotNull null
            val slug = result.optString("anime_url").takeIf(slugPattern::matches) ?: return@mapNotNull null
            val art = result.optJSONObject("poster")?.optString("medium")?.takeIf(String::isNotBlank)
            val poster = art?.let { runCatching { URI("https://static.yani.tv").resolve(it) }.getOrNull() }
                ?.takeIf { it.scheme == "https" && it.host == "static.yani.tv" && it.userInfo == null &&
                    (it.port == -1 || it.port == 443) && it.toASCIIString().length in 1..1500 }
                ?.toASCIIString()
            AnimeTitle(title, "https://old.yummyani.me/catalog/item/$slug", poster)
        }.distinctBy(AnimeTitle::url)
    }

    fun options(ref: TitleRef, agent: String): List<EpisodeOption> {
        require(ref.source == AnimeSource.YummyAnime)
        val slug = URI(ref.url).path.trimEnd('/').substringAfterLast('/')
        val title = request("/anime/${encode(slug)}").optJSONObject("response") ?: return emptyList()
        val id = title.optString("anime_id").takeIf(digits::matches) ?: return emptyList()
        if (title.optString("anime_url") != slug) return emptyList()
        val videos = request("/anime/$id/videos").optJSONArray("response") ?: return emptyList()
        val kodik = kodikOptions(ref, videos)
        val alloha = allohaOptions(ref, videos)
        val playlist = runCatching {
            cvhIds(videos).flatMap { CvhPlayback.episodes(it, agent) }
                .map { EpisodeOption(ref, it.number, it.label, it.id) }
        }
        val cvh = if (kodik.isEmpty() && alloha.isEmpty()) playlist.getOrThrow() else playlist.getOrDefault(emptyList())
        return (cvh + kodik + alloha).distinctBy { it.number to it.key }
    }

    fun publishedVoices(ref: TitleRef): List<EpisodeOption> {
        val slug = URI(ref.url).path.trimEnd('/').substringAfterLast('/')
        val title = request("/anime/${encode(slug)}").optJSONObject("response") ?: return emptyList()
        val id = title.optString("anime_id").takeIf(digits::matches) ?: return emptyList()
        val videos = request("/anime/$id/videos").optJSONArray("response") ?: return emptyList()
        return (0 until videos.length()).mapNotNull { videos.optJSONObject(it)?.optJSONObject("data")?.optString("dubbing") }
            .filter(String::isNotBlank).distinct().map { EpisodeOption(ref, 1, it) }
    }

    fun allohaOptions(ref: TitleRef, videos: JSONArray): List<EpisodeOption> =
        (0 until videos.length()).mapNotNull { index ->
            val item = videos.optJSONObject(index) ?: return@mapNotNull null
            val number = item.optInt("number").takeIf { it in 1..10000 } ?: return@mapNotNull null
            val video = AllohaPlayback.video(item.optString("video_id"), item.optString("iframe_url"), number)
                ?: return@mapNotNull null
            val voice = item.optJSONObject("data")?.optString("dubbing").orEmpty()
                .trim().removePrefix("Озвучка ").take(120).ifBlank { "Alloha" }
            EpisodeOption(ref, number, voice, alloha = video)
        }

    fun kodikOptions(ref: TitleRef, videos: JSONArray): List<EpisodeOption> =
        (0 until videos.length()).mapNotNull { index ->
            val item = videos.optJSONObject(index) ?: return@mapNotNull null
            val episode = item.optInt("number").takeIf { it in 1..10000 } ?: return@mapNotNull null
            val video = KodikPlayback.video(item.optString("video_id"), item.optString("iframe_url"), episode)
                ?: return@mapNotNull null
            val dubbing = item.optJSONObject("data")?.optString("dubbing").orEmpty()
                .trim().removePrefix("Озвучка ").take(120).ifBlank { "Kodik" }
            EpisodeOption(ref, episode, dubbing, kodik = video)
        }.distinctBy { it.number to it.key }

    fun cvhIds(videos: JSONArray): List<String> = (0 until videos.length()).mapNotNull { index ->
        val raw = videos.optJSONObject(index)?.optString("iframe_url") ?: return@mapNotNull null
        val url = if (raw.startsWith("//")) "https:$raw" else raw
        val uri = runCatching { URI(url) }.getOrNull() ?: return@mapNotNull null
        if (uri.scheme != "https" || uri.host != "ru.yummyani.me" || uri.userInfo != null ||
            (uri.port != -1 && uri.port != 443) || uri.path != "/iframeCVH.html") return@mapNotNull null
        uri.rawQuery.orEmpty().split('&').firstNotNullOfOrNull { part ->
            val (key, value) = part.split('=', limit = 2).let { it.first() to it.getOrNull(1) }
            if (key != "anime_id" || value == null) return@firstNotNullOfOrNull null
            runCatching { URLDecoder.decode(value, Charsets.UTF_8.name()) }.getOrNull()?.takeIf(digits::matches)
        }
    }.distinct().take(4)

    private fun encode(value: String) = URLEncoder.encode(value, Charsets.UTF_8.name())

    private fun request(path: String): JSONObject {
        val request = Jsoup.connect(BASE + path).header("Accept", "application/json")
            .userAgent("AnimeSources/0.4").ignoreContentType(true).followRedirects(false)
            .timeout(8_000).maxBodySize(2_000_000)
        val body = SourceAccounts.execute(request, AnimeSource.YummyAnime, BASE + path).body()
        return JSONObject(body)
    }
}
