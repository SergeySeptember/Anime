package local.animesources

import org.json.JSONArray
import java.net.URI

internal data class WatchOrderEntry(val ref: TitleRef, val description: String) {
    fun isCurrent(current: TitleRef): Boolean {
        if (current.source != AnimeSource.YummyAnime) return false
        val slug = watchOrderSlug(current.url) ?: return false
        return slug == watchOrderSlug(ref.url)
    }
}

private fun watchOrderSlug(url: String): String? {
    val uri = runCatching { URI(url) }.getOrNull() ?: return null
    return uri.takeIf { AnimeSource.YummyAnime.acceptsTitle(it) }
        ?.path?.trimEnd('/')?.substringAfterLast('/')
}

/** Use the published base title as a compact prefix only when it is shared by most of the franchise. */
internal fun watchOrderCardNames(entries: List<WatchOrderEntry>): List<String> {
    val names = entries.map { it.ref.name }
    // A short side story (e.g. Kishibe Rohan) must not hide the base title shared by the main seasons.
    val base = names.filter { it.length >= 24 }.map { candidate ->
        candidate to names.count { it.startsWith(candidate, ignoreCase = true) }
    }.filter { it.second >= 2 && it.second * 2 > names.size }
        .sortedWith(compareByDescending<Pair<String, Int>> { it.second }.thenBy { it.first.length })
        .firstOrNull()?.first ?: return names
    return names.map { name ->
        if (!name.startsWith(base, ignoreCase = true)) name
        else name.drop(base.length).trimStart(' ', ':', '-', '—', '–', '|', '·').ifBlank { name }
    }
}

/** Keep the published sequence, including films and side stories, rather than guessing season numbers. */
internal fun parseWatchOrder(items: JSONArray): List<WatchOrderEntry> =
    (0 until minOf(items.length(), 200)).mapNotNull { index ->
        val item = items.optJSONObject(index) ?: return@mapNotNull null
        val name = item.optString("title").trim().takeIf { it.length in 1..300 } ?: return@mapNotNull null
        val slug = item.optString("anime_url").takeIf { it.matches(Regex("[a-z0-9_-]{1,180}")) }
            ?: return@mapNotNull null
        val detail = listOf(
            item.optJSONObject("type")?.optString("shortname").orEmpty().take(40),
            item.optJSONObject("data")?.optString("text").orEmpty().take(100),
            item.optInt("year").takeIf { it in 1900..2200 }?.toString().orEmpty()
        ).filter(String::isNotBlank).joinToString(" · ")
        WatchOrderEntry(TitleRef(AnimeSource.YummyAnime, name, "https://old.yummyani.me/catalog/item/$slug"), detail)
    }.distinctBy { it.ref.url }
