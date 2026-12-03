package local.animesources

import org.jsoup.HttpStatusException
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.net.URI

internal enum class AnimeSource(val label: String, val adapter: CatalogAdapter) {
    AnimeLib("AnimeLIB", AnimeLibCatalog),
    YummyAnime("YummyAnime", YummyAnimeCatalog);

    val homepage get() = adapter.homepage

    fun allows(uri: URI) = adapter.allows(uri)
    fun acceptsTitle(uri: URI) = allows(uri) && adapter.titlePath.matches(uri.path.trimEnd('/'))
}

internal data class AnimeTitle(val name: String, val url: String, val poster: String? = null)

internal object SourceCatalog {
    fun load(
        source: AnimeSource, query: String = "", fetch: (AnimeSource, String) -> Document = ::page
    ): List<AnimeTitle> = loadRaw(source, query, fetch).also { CatalogMetadata.remember(source, it) }

    private fun loadRaw(source: AnimeSource, query: String, fetch: (AnimeSource, String) -> Document
    ): List<AnimeTitle> {
        if (source == AnimeSource.AnimeLib) return AnimeLibPlayback.catalog(query)
        if (source == AnimeSource.YummyAnime && query.isNotBlank()) return YummyPlayback.search(query)
        val search = query.isNotBlank() && source.adapter.searchesCatalog
        val url = if (search) source.adapter.searchPage(query) else source.adapter.listing
        val document = try {
            fetch(source, url)
        } catch (error: HttpStatusException) {
            val backup = source.adapter.backupListing
            if (search || error.statusCode !in 500..599 || backup == null) throw error
            fetch(source, backup)
        }
        return titles(source, document, if (search) "" else query)
    }

    fun page(source: AnimeSource, url: String): Document {
        require(source.allows(URI(url)))
        var current = url
        repeat(4) {
            val request = Jsoup.connect(current).userAgent(playbackAgent()).followRedirects(false)
                .timeout(12_000).maxBodySize(2 * 1024 * 1024)
            source.adapter.headers.forEach { (name, value) -> request.header(name, value) }
            val response = SourceAccounts.execute(request, source, current)
            if (response.statusCode() in listOf(301, 302, 303, 307, 308)) {
                val target = response.header("Location")?.let { URI(current).resolve(it) }
                    ?: throw java.io.IOException("Catalog redirect missing")
                if (!source.allows(target)) throw java.io.IOException("Unexpected catalog host")
                current = target.toASCIIString()
            } else return response.parse()
        }
        throw java.io.IOException("Too many catalog redirects")
    }

    fun titles(source: AnimeSource, document: Element, filter: String = "", limit: Int = 8): List<AnimeTitle> =
        document.select("a[href]").asSequence()
            .mapNotNull { link ->
                val url = link.absUrl("href")
                val uri = runCatching { URI(url) }.getOrNull() ?: return@mapNotNull null
                if (!source.acceptsTitle(uri)) return@mapNotNull null
                val title = source.adapter.titleText(link).trim()
                if (title.length !in 1..300 || !title.contains(filter, ignoreCase = true)) return@mapNotNull null
                val page = URI(uri.scheme, uri.authority, uri.path, null, null).toASCIIString()
                if (page.length > 700) return@mapNotNull null
                AnimeTitle(title, page, poster(source.adapter.posterImage(link)))
            }
            .distinctBy(AnimeTitle::url)
            .take(limit.coerceIn(1, 200))
            .toList()

    private fun poster(image: Element?): String? {
        if (image == null) return null
        return listOf("data-src", "data-original", "src").asSequence()
            .map(image::absUrl)
            .firstOrNull { url ->
                posterUrl(url) != null
            }
    }

}

internal fun posterUrl(url: String): String? {
    val uri = runCatching { URI(url) }.getOrNull() ?: return null
    return url.takeIf { it.length in 1..1500 && uri.scheme == "https" && uri.userInfo == null &&
        uri.port in listOf(-1, 443) && uri.host in setOf("cover.hentaicdn.org", "cover.mangalib.me", "cover.cdnlibs.org", "static.yani.tv",
        "shikimori.io") }
}
