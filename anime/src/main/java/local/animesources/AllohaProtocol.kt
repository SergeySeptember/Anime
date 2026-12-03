package local.animesources

import org.json.JSONObject
import org.jsoup.nodes.Document
import java.net.URI
import java.net.URLDecoder

internal data class AllohaBootstrap(val fileId: Long, val viewport: String, val token: String)

/** Pure parsing of the published Alloha client protocol; no script execution. */
internal object AllohaProtocol {
    const val ORIGIN = "https://alloha.yani.tv"
    const val AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/153.0.0.0 Safari/537.36"
    private val fileList = Regex("const\\s+fileList\\s*=\\s*JSON\\.parse\\('((?:\\\\.|[^'\\\\])*)'\\)", RegexOption.DOT_MATCHES_ALL)
    private val asset = Regex("/build/app\\.[a-f0-9]{8,64}\\.js")
    private val guardLiteral = Regex("['\"]([A-Za-z0-9]{200,2048})['\"]")

    fun query(uri: URI): Map<String, String> {
        val parts = uri.rawQuery.orEmpty().split('&').filter(String::isNotEmpty).map { part ->
            URLDecoder.decode(part.substringBefore('='), "UTF-8") to URLDecoder.decode(part.substringAfter('=', ""), "UTF-8")
        }
        require(parts.distinctBy { it.first }.size == parts.size) { "Duplicate Alloha parameter" }
        return parts.toMap()
    }

    fun bootstrap(doc: Document, video: AllohaVideo): AllohaBootstrap {
        val q = query(URI(video.embed))
        val season = q["season"]?.toIntOrNull() ?: 1
        val episode = q.getValue("episode").toInt()
        val translation = q.getValue("translation").toInt()
        val raw = fileList.find(doc.html())?.groupValues?.get(1) ?: error("Alloha episode directory missing")
        val files = runCatching { JSONObject(raw) }.getOrElse { JSONObject(unescapeScriptString(raw)) }
        val selected = files.optJSONObject("all")?.optJSONObject("t$translation")?.optJSONObject("file")
            ?.optJSONObject(season.toString())?.optJSONObject(episode.toString())?.optLong("id") ?: 0
        val active = files.optJSONObject("active")
        val activeMatches = active != null && active.optInt("id_translation") == translation &&
            active.optInt("episode", 1) == episode &&
            (active.optInt("seasons", 1) == season || files.optString("type") != "serial")
        val id = selected.takeIf { it > 0 } ?: active?.optLong("id")?.takeIf { activeMatches && it > 0 }
            ?: error("Alloha selected episode missing")
        val viewport = doc.selectFirst("meta[name=viewporti]")?.attr("content").orEmpty()
        require(viewport.matches(Regex("[A-Za-z0-9+/=_-]{1,4096}"))) { "Alloha session marker missing" }
        val token = q["token"].orEmpty()
        require(token.length in 1..1500 && token.none { it.isISOControl() }) { "Alloha request token missing" }
        return AllohaBootstrap(id, viewport, token)
    }

    fun playerScript(doc: Document): String = doc.select("script[src]").asSequence().mapNotNull { runCatching { URI(ORIGIN).resolve(it.attr("src")) }.getOrNull() }
        .firstOrNull { it.scheme == "https" && it.host == "alloha.yani.tv" && it.userInfo == null &&
            it.port in listOf(-1, 443) && it.rawQuery == null && it.fragment == null && asset.matches(it.path) }
        ?.toASCIIString() ?: error("Alloha client script missing")

    fun guard(script: String): String = guardLiteral.findAll(script).map { it.groupValues[1] }.distinct().toList()
        .singleOrNull() ?: error("Alloha client signature not recognized")

    fun acceptsCdn(uri: URI): Boolean = uri.scheme == "https" && uri.host?.endsWith(".userplay.live") == true &&
        uri.userInfo == null && uri.port in listOf(-1, 443) && uri.fragment == null && uri.toASCIIString().length <= 4000

    fun streams(video: AllohaVideo, response: JSONObject, session: String): List<PublicStream> {
        val sources = response.optJSONArray("hlsSource") ?: return emptyList()
        val items = (0 until sources.length()).mapNotNull(sources::optJSONObject)
        val selected = items.firstOrNull { it.optBoolean("default") } ?: items.firstOrNull() ?: return emptyList()
        val qualities = selected.optJSONObject("quality") ?: return emptyList()
        return orderedQualities(qualities.keys().asSequence().flatMap { name ->
            val rank = name.removeSuffix("p").toIntOrNull()?.takeIf { it in 144..4320 }
            if (rank == null) emptySequence() else qualities.optString(name).split(" or ").asSequence().mapNotNull { raw ->
                val url = raw.trim().let { if (it.startsWith("//")) "https:$it" else it }
                val uri = runCatching { URI(url) }.getOrNull()
                if (uri == null || !acceptsCdn(uri)) null else publicStream(url, "${rank}p")?.copy(
                    playbackUserAgent = AGENT, referer = video.embed, resumeKey = "alloha:${video.id}:$rank", sessionKey = session)
            }
        }.toList())
    }

    fun borth(viewport: String, client: String): String {
        require(client.matches(Regex("[a-f0-9]{64}")))
        require(viewport.length in 1..4096)
        val maxGroup = Integer.SIZE - Integer.numberOfLeadingZeros(viewport.length - 1)
        var value = invert(viewport, true) { if (it == 0) 0 else Integer.SIZE - Integer.numberOfLeadingZeros(it) }
        value = invert(value, false) { if (it == 0) maxGroup else Integer.numberOfTrailingZeros(it) }
        var modulus = maxOf(2, value.length + 1)
        while ((2..kotlin.math.sqrt(modulus.toDouble()).toInt()).any { modulus % it == 0 }) modulus++
        val output = CharArray(value.length)
        var cursor = 0
        var index = 0
        while (index < value.length) {
            cursor = (cursor + 2) % modulus
            if (cursor < value.length && output[cursor] == '\u0000') output[cursor] = value[index++]
        }
        return "$client|${String(output)}"
    }

    private fun invert(value: String, descending: Boolean, group: (Int) -> Int): String {
        val groups = value.indices.map(group)
        val slices = mutableMapOf<Int, java.util.ArrayDeque<Char>>()
        var offset = 0
        for (key in groups.distinct().sorted().let { if (descending) it.reversed() else it }) {
            val count = groups.count { it == key }
            slices[key] = java.util.ArrayDeque(value.substring(offset, offset + count).toList())
            offset += count
        }
        return groups.map { slices.getValue(it).removeFirst() }.joinToString("")
    }

    private fun unescapeScriptString(raw: String): String = buildString {
        var i = 0
        while (i < raw.length) {
            val c = raw[i++]
            if (c != '\\') append(c) else {
                require(i < raw.length)
                when (val escaped = raw[i++]) {
                    '\\', '\'', '"', '/' -> append(escaped)
                    'n' -> append('\n')
                    'r' -> append('\r')
                    't' -> append('\t')
                    'u' -> { append(raw.substring(i, i + 4).toInt(16).toChar()); i += 4 }
                    else -> error("Unsupported Alloha script escape")
                }
            }
        }
    }
}
