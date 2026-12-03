package local.animesources

import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

internal data class DiscoverySection(val source: AnimeSource, val label: String, val titles: List<AnimeTitle>)
internal data class DiscoveryPage(val titles: List<AnimeTitle>, val newOffset: Int, val topOffset: Int,
    val hasMore: Boolean, val failed: Boolean)

internal fun interleaveTitles(first: List<AnimeTitle>, second: List<AnimeTitle>): List<AnimeTitle> {
    val seen = mutableSetOf<String>()
    return buildList {
        for (index in 0 until maxOf(first.size, second.size)) {
            for (item in listOfNotNull(first.getOrNull(index), second.getOrNull(index))) {
                if (seen.add(titleId(item.name))) add(item)
            }
        }
    }
}

internal object DiscoveryFeed {
    const val PAGE = 24
    fun front(source: AnimeSource): DiscoverySection {
        if (source == AnimeSource.AnimeLib) {
            val titles = AnimeLibPlayback.front().ifEmpty { AnimeLibPlayback.catalog("") }
            CatalogMetadata.remember(source, titles)
            return DiscoverySection(source, "Популярное аниме", titles)
        }
        val doc = SourceCatalog.page(source, source.homepage)
        val section = parseFront(source, doc)
        val result = if (section.titles.isEmpty()) DiscoverySection(source, source.label, SourceCatalog.load(source)) else section
        CatalogMetadata.remember(source, result.titles)
        return result
    }

    fun parseFront(source: AnimeSource, doc: Document): DiscoverySection {
        val header = if (source == AnimeSource.AnimeLib) {
            doc.select("h2,h3").firstOrNull { it.text().contains("популяр", true) }
        } else doc.select(".block-header,h2,h3").firstOrNull { it.text().contains("сезон", true) }
        val root: Element? = when (source) {
            AnimeSource.AnimeLib -> header?.closest("section")
            AnimeSource.YummyAnime -> header?.parent()
        }
        val titles = root?.let { SourceCatalog.titles(source, it, limit = 100) }.orEmpty()
        return DiscoverySection(source, header?.text()?.take(120).orEmpty().ifBlank { source.label }, titles)
    }

    fun more(newOffset: Int, topOffset: Int, fetch: (Boolean, Int) -> List<AnimeTitle> = { top, offset -> YummyPlayback.discoveryPage(top, offset) }): DiscoveryPage {
        val newest = runCatching { fetch(false, newOffset) }
        val top = if (topOffset < 100) runCatching { fetch(true, topOffset) } else Result.success(emptyList())
        val newTitles = newest.getOrDefault(emptyList())
        val topTitles = top.getOrDefault(emptyList())
        val failed = newest.isFailure || top.isFailure
        val nextNew = newOffset + newTitles.size
        val nextTop = if (top.isSuccess && topTitles.isEmpty()) 100 else topOffset + topTitles.size
        val hasMore = newest.isFailure || newTitles.size == PAGE || nextTop < 100
        val titles = interleaveTitles(newTitles, topTitles)
        CatalogMetadata.remember(AnimeSource.YummyAnime, titles)
        return DiscoveryPage(titles, nextNew, nextTop, hasMore, failed)
    }
}
