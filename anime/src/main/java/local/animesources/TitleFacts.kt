package local.animesources

import org.json.JSONObject
import java.util.Locale

internal data class TitleFacts(val summary: String, val genres: String, val ratings: String,
    val year: String, val status: String, val count: String, val scores: List<Pair<String, String>>) {
    val text: String get() = listOf(summary, genres, ratings).filter(String::isNotBlank).joinToString("\n")

    companion object {
        fun parse(item: JSONObject): TitleFacts {
            val episodes = item.optJSONObject("episodes")
            val total = episodes?.optInt("count")?.takeIf { it in 1..10000 }
            val aired = episodes?.optInt("aired", -1)?.takeIf { it in 0..10000 }
            val count = when {
                total != null && aired != null && aired < total -> "$aired из $total"
                total != null -> total.toString()
                aired != null && aired > 0 -> "$aired · всего пока неизвестно"
                else -> "—"
            }
            val year = item.optInt("year").takeIf { it in 1900..2200 }?.toString() ?: "—"
            val status = item.optJSONObject("anime_status")?.optString("title")?.trim()
                ?.takeIf { it.isNotBlank() && it != "null" }?.take(80) ?: "—"
            val genres = item.optJSONArray("genres")?.let { values ->
                (0 until minOf(values.length(), 40)).mapNotNull {
                    values.optJSONObject(it)?.optString("title")?.trim()?.takeIf { name -> name.isNotBlank() && name != "null" }?.take(80)
                }.distinct().joinToString(", ")
            }.orEmpty()
            val rating = item.optJSONObject("rating")
            val scores = listOf("average" to "YummyAnime", "shikimori_rating" to "Shikimori",
                "myanimelist_rating" to "MyAnimeList", "kp_rating" to "Кинопоиск", "imdb_rating" to "IMDb")
                .mapNotNull { (key, name) ->
                    rating?.optDouble(key)?.takeIf { it.isFinite() && it > 0 && it <= 10 }
                        ?.let { name to String.format(Locale.forLanguageTag("ru"), "%.2f", it) }
                }
            val ratings = scores.joinToString(" · ") { (name, value) -> "$name $value" }
            return TitleFacts("Год: $year · Статус: $status · Количество серий: $count",
                if (genres.isBlank()) "" else "Жанры: $genres",
                if (ratings.isBlank()) "" else "Оценки: $ratings", year, status, count, scores)
        }
    }
}

internal data class YummyTitlePage(val facts: TitleFacts, val order: List<WatchOrderEntry>)
