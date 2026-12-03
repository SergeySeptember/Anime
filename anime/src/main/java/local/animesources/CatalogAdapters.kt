package local.animesources

import org.jsoup.nodes.Element
import org.jsoup.nodes.Document
import java.net.URI
import java.net.URLEncoder

internal abstract class CatalogAdapter(
    val homepage: String,
    val titlePath: Regex,
    otherHosts: Set<String> = emptySet()
) {
    private val hosts = otherHosts + URI(homepage).host
    open val listing get() = homepage
    open val backupListing: String? = null
    open val searchesCatalog = false
    open val headers: Map<String, String> = emptyMap()
    open fun searchPage(query: String) = homepage
    open fun playerPage(title: URI): URI = title
    open fun posterImage(link: Element): Element? = link.selectFirst("img")
    open fun movie(document: Document): Boolean? = null
    open fun released(document: Document): Int? = null
    abstract fun titleText(link: Element): String

    fun allows(uri: URI): Boolean =
        uri.scheme == "https" && uri.userInfo == null && (uri.port == -1 || uri.port == 443) && uri.host in hosts

    protected fun encode(query: String): String = URLEncoder.encode(query, Charsets.UTF_8.name())
}

internal object AnimeLibCatalog : CatalogAdapter("https://animelib.org/ru", Regex("/ru/anime/[^/]+")) {
    override fun titleText(link: Element) = link.selectFirst("img[alt]")?.attr("alt").orEmpty().ifBlank { link.text() }
}

internal object YummyAnimeCatalog : CatalogAdapter(
    "https://old.yummyani.me/", Regex("/catalog/item/[^/]+"), setOf("yummyani.me")
) {
    override fun titleText(link: Element) = link.selectFirst("span[title]")?.attr("title").orEmpty().ifBlank { link.text() }

    override fun movie(document: Document) = document.selectFirst("#animeType > div")?.text()
        ?.equals("Полнометражный фильм", ignoreCase = true)

    override fun released(document: Document): Int? {
        if (document.selectFirst(".status-category a[href=/catalog/released]") == null) return null
        return document.select(".content-main-info .categories-list")
            .firstOrNull { it.selectFirst("span")?.text() == "Количество серий:" }
            ?.selectFirst("div")?.text()?.toIntOrNull()?.takeIf { it in 1..10000 }
    }
}
