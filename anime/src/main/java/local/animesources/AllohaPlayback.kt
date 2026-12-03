package local.animesources

import java.net.URI
import org.jsoup.Jsoup
import org.jsoup.Connection
import org.json.JSONObject
import java.io.IOException
import java.security.SecureRandom
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import android.util.Log
import org.jsoup.HttpStatusException

internal data class AllohaVideo(val id: String, val embed: String)

internal object AllohaPlayback {
    private data class Signature(val asset: String, val value: String)
    private var signature: Signature? = null
    private val sessions = ConcurrentHashMap<String, AllohaAccess>()

    fun video(id: String, link: String, episode: Int): AllohaVideo? {
        if (episode !in 1..10000) return null
        val url = if (link.startsWith("//")) "https:$link" else link
        val uri = runCatching { URI(url) }.getOrNull() ?: return null
        if (uri.scheme != "https" || uri.host != "alloha.yani.tv" || uri.path != "/" ||
            uri.userInfo != null || uri.port !in listOf(-1, 443) || url.length > 2000 ||
            !id.matches(Regex("[0-9]{1,12}"))) return null
        val query = runCatching { AllohaProtocol.query(uri) }.getOrNull() ?: return null
        if (query["episode"]?.toIntOrNull() != episode || query["translation"]?.toIntOrNull()?.let { it > 0 } != true) return null
        if ("season" in query && query["season"]?.toIntOrNull()?.let { it in 1..10000 } != true) return null
        if (query["token"].orEmpty().length !in 1..1500 || query["token"].orEmpty().any(Char::isISOControl)) return null
        return AllohaVideo(id, url)
    }

    fun streams(video: AllohaVideo): List<PublicStream> {
        return try {
            resolve(video).also { streams ->
                Log.i("AnimePlayback", "source=Alloha stage=resolved qualities=${streams.map(PublicStream::label).distinct()}")
            }
        } catch (error: Exception) {
            Log.w("AnimePlayback", "source=Alloha stage=resolve error=${error.javaClass.simpleName} status=${(error as? HttpStatusException)?.statusCode ?: 0}")
            throw error
        }
    }

    private fun resolve(video: AllohaVideo): List<PublicStream> {
        require(video(video.id, video.embed, AllohaProtocol.query(URI(video.embed))["episode"]?.toIntOrNull() ?: 0) != null)
        val page = AppDiagnostics.measure("alloha_embed", provider = "Alloha") { request(video.embed).referrer("https://old.yummyani.me/").execute() }
        val doc = page.parse()
        val bootstrap = AllohaProtocol.bootstrap(doc, video)
        val script = AllohaProtocol.playerScript(doc)
        val guard = AppDiagnostics.measure("alloha_signature", provider = "Alloha") { signature(script) }
        val client = ByteArray(32).also(SecureRandom()::nextBytes).joinToString("") { "%02x".format(it.toInt() and 255) }
        val result = AppDiagnostics.measure("alloha_manifest", provider = "Alloha") { request("${AllohaProtocol.ORIGIN}/bnsi/movies/${bootstrap.fileId}")
            .cookies(page.cookies()).referrer(video.embed).header("Origin", AllohaProtocol.ORIGIN)
            .header("Borth", AllohaProtocol.borth(bootstrap.viewport, client)).header("X-Requested-With", "XMLHttpRequest")
            .header("Sec-Fetch-Dest", "empty").header("Sec-Fetch-Mode", "cors").header("Sec-Fetch-Site", "same-origin")
            .data("token", bootstrap.token, "av1", "false", "autoplay", "0", "audio", "", "subtitle", "")
            .method(Connection.Method.POST).execute() }
        val id = UUID.randomUUID().toString()
        val streams = AllohaProtocol.streams(video, JSONObject(result.body()), id)
        if (streams.isEmpty()) throw IOException("Alloha did not publish a playable quality")
        val now = System.nanoTime()
        sessions.entries.removeAll { now - it.value.used > 600_000_000_000L }
        if (sessions.size >= 128) sessions.entries.minByOrNull { it.value.used }?.let { sessions.remove(it.key, it.value) }
        sessions[id] = AllohaAccess(mapOf("Authorizations" to "Bearer $guard", "Accepts-Controls" to client,
            "Origin" to AllohaProtocol.ORIGIN, "Referer" to video.embed, "User-Agent" to AllohaProtocol.AGENT))
        return streams
    }

    private fun request(url: String): Connection = Jsoup.connect(url).userAgent(AllohaProtocol.AGENT)
        .followRedirects(false).ignoreContentType(true).timeout(12_000).maxBodySize(2_000_000)

    @Synchronized private fun signature(asset: String): String {
        signature?.takeIf { it.asset == asset }?.let { return it.value }
        return AllohaProtocol.guard(request(asset).execute().body()).also { signature = Signature(asset, it) }
    }

    fun access(id: String): AllohaAccess = sessions[id]?.also { it.used = System.nanoTime() }
        ?: throw IOException("Alloha stream session expired")
}

internal class AllohaAccess(val headers: Map<String, String>) {
    @Volatile var used = System.nanoTime()
}
