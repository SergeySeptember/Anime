package local.animesources

import org.json.JSONObject
import org.jsoup.Connection
import org.jsoup.Jsoup
import java.io.IOException
import java.net.URI
import java.net.URLDecoder
import java.util.Base64

internal data class KodikVideo(val id: String, val embed: String, val publisher: AnimeSource = AnimeSource.YummyAnime)

internal object KodikPlayback {
    private val hosts = setOf("kodikplayer.com", "kodik.info")
    private val embedPath = Regex("/(?:season|serial|seria|video)/[A-Za-z0-9_-]{1,80}/[A-Za-z0-9_-]{1,120}(?:/[A-Za-z0-9_-]{1,12})?/?")
    private val token = Regex("[A-Za-z0-9_.-]{1,120}")
    private val manifestQuality = Regex("/([0-9]{3,4})\\.mp4:hls:manifest\\.m3u8(?:[?#]|$)", RegexOption.IGNORE_CASE)
    private val publishedFields = listOf("d", "d_sign", "pd", "pd_sign", "ref", "ref_sign")

    fun acceptsEmbed(url: String): Boolean {
        val uri = runCatching { URI(url) }.getOrNull() ?: return false
        return url.length <= 1500 && uri.scheme == "https" && uri.host in hosts && uri.userInfo == null &&
            uri.port in listOf(-1, 443) && uri.fragment == null && embedPath.matches(uri.path)
    }

    fun video(id: String, url: String, episode: Int): KodikVideo? {
        val embed = if (url.startsWith("//")) "https:$url" else url
        if (!token.matches(id) || !acceptsEmbed(embed)) return null
        val uri = URI(embed)
        val selected = uri.rawQuery.orEmpty().split('&').firstOrNull { it.startsWith("episode=") }
            ?.substringAfter('=')?.toIntOrNull()
        if (selected != null && selected != episode) return null
        if (uri.path.startsWith("/season/") && selected != episode) return null
        return KodikVideo(id, embed)
    }

    // The public embed provides the transient request fields for its own stream lookup.
    // Protocol reference: the Kodik adapter in YummyAnime's official Lampa extension.
    fun streams(video: KodikVideo, agent: String): List<PublicStream> {
        require(acceptsEmbed(video.embed))
        val referer = if (video.publisher == AnimeSource.YummyAnime) "https://yani.tv/" else video.publisher.homepage
        val page = Jsoup.connect(video.embed).userAgent(agent).referrer(referer)
            .followRedirects(false).timeout(8_000).maxBodySize(880_000).execute()
        val html = page.body()
        val uri = URI(video.embed)
        val origin = URI("https", uri.authority, null, null, null).toString()
        val result = Jsoup.connect("$origin/ftor").userAgent(agent).referrer(video.embed)
            .header("Accept", "application/json")
            .header("Origin", origin)
            .header("X-Requested-With", "XMLHttpRequest")
            .cookies(page.cookies())
            .ignoreContentType(true).followRedirects(false)
            .timeout(8_000).maxBodySize(600_000).data(form(html)).method(Connection.Method.POST).execute().body()
        return parseStreams(JSONObject(result), video, agent)
    }

    fun form(html: String): Map<String, String> {
        val raw = Regex("""\burlParams\s*=\s*'([^']+)'""").find(html)?.groupValues?.get(1)
            ?: throw IOException("Kodik embed parameters missing")
        val params = JSONObject(raw)
        val fields = publishedFields.associateWith(params::optString).toMutableMap()
        val ref = fields.getValue("ref")
        if ('%' in ref) fields["ref"] = runCatching { URLDecoder.decode(ref, Charsets.UTF_8.name()) }.getOrDefault(ref)
        for (key in listOf("type", "hash", "id")) {
            val field = Regex("""\b(?:videoInfo|vInfo)\.$key\s*=\s*'([^']+)'""")
                .find(html)?.groupValues?.get(1)?.takeIf(token::matches)
                ?: throw IOException("Kodik video field missing: $key")
            fields[key] = field
        }
        return fields + mapOf("bad_user" to "false", "cdn_is_working" to "true", "info" to "{}")
    }

    fun parseStreams(response: JSONObject, video: KodikVideo, agent: String): List<PublicStream> {
        val links = response.optJSONObject("links") ?: return emptyList()
        return links.keys().asSequence().flatMap { key ->
            val quality = key.toIntOrNull()?.takeIf { it in 144..4320 } ?: return@flatMap emptySequence()
            val mirrors = links.optJSONArray(key) ?: return@flatMap emptySequence()
            (0 until mirrors.length()).asSequence().mapNotNull { index ->
                val entry = mirrors.optJSONObject(index) ?: return@mapNotNull null
                val raw = decode(entry.optString("src"))
                val url = if (raw.startsWith("//")) "https:$raw" else raw
                val actual = manifestQuality.find(url)?.groupValues?.get(1)?.toIntOrNull() ?: quality
                publicStream(url, "${actual}p")?.copy(
                    playbackUserAgent = agent, resumeKey = "kodik:${video.id}:$actual", referer = video.embed
                )
            }
        }.toList().let(::orderedQualities)
    }

    private fun decode(src: String): String {
        if (src.startsWith("https://") || src.startsWith("//")) return src
        val rotated = src.map { char ->
            when (char) {
                in 'a'..'z' -> 'a' + (char - 'a' + 18) % 26
                in 'A'..'Z' -> 'A' + (char - 'A' + 18) % 26
                else -> char
            }
        }.joinToString("")
        return runCatching { String(Base64.getDecoder().decode(rotated), Charsets.UTF_8) }.getOrDefault("")
    }
}
