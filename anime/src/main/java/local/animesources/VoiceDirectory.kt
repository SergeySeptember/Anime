package local.animesources

import android.content.Context
import org.json.JSONArray
import java.text.Normalizer
import java.util.Locale

private val voicePrefix = Regex("^(?:озвучка|дубляж|субтитры)\\s+(?=\\S)")
private val voiceSuffix = Regex("\\s*[·|]\\s*(?:многоголосый|одноголосый|двухголосый|дубляж|субтитры).*$")
private val voiceDomain = Regex("(?:\\.tv|\\.ru|\\.me)$")
private val voicePunctuation = Regex("[^\\p{L}\\p{N}]+")

/** Formatting is ignored, while unrelated short studio names are never fuzzy-merged. */
internal fun voiceIdentity(raw: String): String {
    var value = Normalizer.normalize(raw, Normalizer.Form.NFKC).lowercase(Locale.ROOT).replace('ё', 'е').trim()
    value = value.replace(voicePrefix, "").replace(voiceSuffix, "")
        .replace(voiceDomain, "").replace(voicePunctuation, "")
    return when (value) {
        "anilibriatv", "anilibria", "анилибрия", "анилибриа", "anilibriatvstudio", "aniliberty", "anilibertyanilibria", "анилиберти" -> "anilibria"
        "anidub", "anidubtv", "анидаб" -> "anidub"
        "anistar", "анистар" -> "anistar"
        "studioband", "студийнаябанда", "студийнаябандадубляж" -> "studioband"
        "свдубль", "svdouble" -> "свдубль"
        else -> value
    }
}

internal fun voiceDisplay(raw: String): String = raw.trim()
    .replace(Regex("^(?:Озвучка|Дубляж|Субтитры)\\s+(?=\\S)", RegexOption.IGNORE_CASE), "")
    .split(" · ").first().trim()

internal fun voiceChoices(names: Collection<String>): List<String> = names.filter { it.length in 1..120 }
    .map(::voiceDisplay).filter(String::isNotBlank).distinctBy(::voiceIdentity).sortedWith(String.CASE_INSENSITIVE_ORDER)

internal fun preferredVoiceIdentity(preference: String, available: List<String>): String? {
    val expected = voiceIdentity(preference).takeIf(String::isNotBlank) ?: return null
    val studios = available.map(::voiceIdentity).distinct()
    return preferredNormalizedVoice(expected, studios)
}

internal fun preferredNormalizedVoice(expected: String, studios: Collection<String>): String? {
    if (expected.isBlank()) return null
    if (expected in studios) return expected
    // An ambiguous typo must not silently prefer two different studios.
    return studios.filter { minOf(it.length, expected.length) >= 6 && oneEditApart(it, expected) }.singleOrNull()
}

private fun oneEditApart(left: String, right: String): Boolean {
    if (kotlin.math.abs(left.length - right.length) > 1) return false
    var a = 0
    var b = 0
    var edits = 0
    while (a < left.length && b < right.length) {
        if (left[a] == right[b]) { a++; b++; continue }
        if (++edits > 1) return false
        when {
            left.length > right.length -> a++
            right.length > left.length -> b++
            else -> { a++; b++ }
        }
    }
    return edits + (left.length - a) + (right.length - b) <= 1
}

internal object VoiceDirectory {
    fun choices(context: Context): List<String> {
        val seed = runCatching {
            val data = JSONArray(context.assets.open("voice-directory.json").bufferedReader().use { it.readText() })
            (0 until data.length()).map(data::getString)
        }.getOrDefault(emptyList())
        val prefs = PlaybackPreferences(context)
        return voiceChoices(seed + prefs.voices() + prefs.voice)
    }

    /** A bounded refresh from actual public video records; offline seed remains usable. */
    fun refresh(context: Context) {
        val state = context.getSharedPreferences("voice-directory", Context.MODE_PRIVATE)
        if (System.currentTimeMillis() - state.getLong("updated", 0) < 7 * 24 * 60 * 60_000L) return
        val options = mutableListOf<EpisodeOption>()
        for (item in runCatching { YummyPlayback.search("") }.getOrDefault(emptyList()).take(12)) {
            options += runCatching { YummyPlayback.publishedVoices(TitleRef(AnimeSource.YummyAnime, item.name, item.url)) }
                .getOrDefault(emptyList())
        }
        if (options.isNotEmpty()) {
            PlaybackPreferences(context).remember(options)
            state.edit().putLong("updated", System.currentTimeMillis()).apply()
        }
    }
}
