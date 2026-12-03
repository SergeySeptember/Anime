package local.animesources

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** Device-local metadata cache; library records and sync identities remain unchanged. */
internal object CatalogMetadata {
    private var state: android.content.SharedPreferences? = null
    var referencesFound: ((List<TitleRef>) -> Unit)? = null
    @Synchronized fun initialize(value: Context) { state = value.applicationContext.getSharedPreferences("catalog-metadata", Context.MODE_PRIVATE) }
    private fun prefs() = state

    @Synchronized fun remember(source: AnimeSource, titles: List<AnimeTitle>) {
        val state = prefs() ?: return
        val edit = state.edit()
        for (item in titles) {
            val ref = TitleRef(source, item.name, item.url)
            val previous = entry(ref)
            val refs = (previous.refs + ref).distinctBy(TitleRef::source)
            val posters = (previous.posters + listOfNotNull(item.poster)).distinct().filter { posterUrl(it) != null }.take(8)
            edit.putString(ref.id, JSONObject().put("refs", JSONArray(refs.map(TitleRef::json)))
                .put("posters", JSONArray(posters)).toString())
        }
        edit.apply()
        referencesFound?.invoke(titles.map { TitleRef(source, it.name, it.url) })
    }

    @Synchronized fun allReferences(): List<TitleRef> = prefs()?.all?.values.orEmpty().filterIsInstance<String>().flatMap { raw ->
        runCatching { JSONObject(raw).optJSONArray("refs") }.getOrNull()?.let { values ->
            (0 until values.length()).mapNotNull { values.optJSONObject(it)?.let(TitleRef::parse) }
        }.orEmpty()
    }.distinctBy(TitleRef::url)

    @Synchronized fun entry(ref: TitleRef): CatalogEntry {
        val saved = runCatching { JSONObject(prefs()?.getString(ref.id, null).orEmpty()) }.getOrNull()
        val storedRefs = saved?.optJSONArray("refs")?.let { values ->
            (0 until values.length()).mapNotNull { values.optJSONObject(it)?.let(TitleRef::parse)?.takeIf { it.id == ref.id } }
        }.orEmpty()
        val posters = saved?.optJSONArray("posters")?.let { values ->
            (0 until values.length()).mapNotNull { posterUrl(values.optString(it)) }
        }.orEmpty()
        return CatalogEntry((listOf(ref) + storedRefs).distinctBy(TitleRef::source), posters.firstOrNull(), posters)
    }

    fun findPosters(ref: TitleRef, excluded: Set<String> = emptySet()): List<String> {
        for (source in listOf(ref.source, AnimeSource.YummyAnime, AnimeSource.AnimeLib).distinct()) {
            runCatching {
                SourceCatalog.load(source, ref.name).filter { titleId(it.name) == ref.id }
                    .also { remember(source, it) }
            }
            if (entry(ref).posters.any { it !in excluded }) break
        }
        return entry(ref).posters
    }
}
