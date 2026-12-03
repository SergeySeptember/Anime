package local.animesources

internal data class CatalogEntry(val refs: List<TitleRef>, val poster: String?, val posters: List<String> = listOfNotNull(poster)) {
    val title get() = refs.first()
}

internal fun groupCatalog(listings: Map<AnimeSource, List<AnimeTitle>>): List<CatalogEntry> {
    val entries = linkedMapOf<String, CatalogEntry>()
    val depth = listings.values.maxOfOrNull(List<AnimeTitle>::size) ?: 0
    for (rank in 0 until depth) {
        for (source in AnimeSource.entries) {
            val item = listings[source]?.getOrNull(rank) ?: continue
            val ref = TitleRef(source, item.name, item.url)
            val existing = entries[ref.id]
            entries[ref.id] = if (existing == null) {
                CatalogEntry(listOf(ref), item.poster)
            } else {
                CatalogEntry((existing.refs + ref).distinctBy(TitleRef::source), existing.poster ?: item.poster,
                    (existing.posters + listOfNotNull(item.poster)).distinct())
            }
        }
    }
    return entries.values.toList()
}
