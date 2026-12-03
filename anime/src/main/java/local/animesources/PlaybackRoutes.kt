package local.animesources

import android.content.Context

internal fun neighboringEpisode(numbers: List<Int>, current: Int, forward: Boolean): Int? =
    if (forward) numbers.filter { it > current }.minOrNull() else numbers.filter { it < current }.maxOrNull()

internal fun seekPosition(position: Long, delta: Long, duration: Long): Long {
    val target = (position.coerceAtLeast(0) + delta).coerceAtLeast(0)
    return if (duration > 0) target.coerceAtMost(duration) else target
}
internal fun orderOptions(
    options: List<EpisodeOption>, preferred: String?, saved: EpisodeProgress,
    preferredPlayers: Set<String> = emptySet(), preferredVoices: Set<String> = emptySet(),
    qualityRanks: Map<String, Int> = emptyMap()
): List<EpisodeOption> {
    val savedId = CvhPlayback.savedId(saved.variant)
    val unique = options.distinctBy(EpisodeOption::key)
    val identities = unique.map(EpisodeOption::voice).distinct().associateWith(::voiceIdentity)
    val availableStudios = identities.values.toSet()
    val studios = preferredVoices.mapNotNull { preferredNormalizedVoice(voiceIdentity(it), availableStudios) }.toSet()
    val preferenceRanks = unique.associate { option -> option.key to (
        (if (preferredPlayers.any { it.equals(option.provider, true) }) 1 else 0) +
            (if (identities[option.voice] in studios) 1 else 0)) }
    val qualities = unique.associate { option -> option.key to (qualityRanks[option.key] ?: option.files.maxOfOrNull { qualityRank(it.label) } ?: 0) }
    return unique.sortedWith(
        compareByDescending<EpisodeOption> { it.supportsNativePlayback }
            .thenByDescending { preferenceRanks[it.key] ?: 0 }
            .thenByDescending { qualities[it.key] ?: 0 }
            .thenByDescending {
                it.ref == saved.ref && (
                    it.cvhId != null && it.cvhId == savedId ||
                        it.kodik?.let { video -> saved.variant.startsWith("kodik:${video.id}:") } == true ||
                        it.alloha?.let { video -> saved.variant.startsWith("alloha:${video.id}:") } == true
                    )
            }
            .thenByDescending { it.voiceKey == preferred }
            .thenByDescending { it.ref == saved.ref }
    )
}

internal fun mergeNativeOptions(options: List<EpisodeOption>): List<EpisodeOption> = options.groupBy { it.number to it.key }.values.map { rows ->
    val first = rows.first()
    if (rows.size > 1 && rows.any { it.files.isNotEmpty() }) first.copy(files = orderedQualities(rows.flatMap(EpisodeOption::files)))
    else first
}

internal fun voiceMatches(voice: String, preference: String): Boolean =
    voiceIdentity(preference).let { expected -> expected.isNotEmpty() &&
        voice.split(" · ").any { voiceIdentity(it) == expected } }

internal fun savedCvhOption(progress: EpisodeProgress): EpisodeOption? {
    if (progress.ref.source != AnimeSource.YummyAnime) return null
    val id = CvhPlayback.savedId(progress.variant) ?: return null
    return EpisodeOption(progress.ref, progress.number, "CVH", id)
}

internal class PlaybackPreferences(context: Context) {
    private val context = context.applicationContext
    private val state = context.getSharedPreferences("playback", Context.MODE_PRIVATE)

    fun preferred(ref: TitleRef): String? = state.getString(ref.id, null)
    fun cvhAnimeId(ref: TitleRef): String? = state.getString("cvh:${ref.url}", null)
    var player: String
        get() = state.getString("preferredPlayer", "").orEmpty()
        set(value) { state.edit().putString("preferredPlayer", value).apply() }
    var voice: String
        get() = state.getString("preferredVoice", "").orEmpty()
        set(value) { state.edit().putString("preferredVoice", value.trim().take(120)).apply() }

    var selectedPlayers: Set<String>
        get() = state.getStringSet("selectedPlayers", null)?.toSet() ?: setOf(player).filter(String::isNotBlank).toSet()
        set(value) { LibraryStore.get(context).setPlaybackChoices(context, players = value) }
    var selectedVoices: Set<String>
        get() = state.getStringSet("selectedVoices", null)?.toSet() ?: setOf(voice).filter(String::isNotBlank).toSet()
        set(value) { LibraryStore.get(context).setPlaybackChoices(context, voices = value) }

    fun voices(): List<String> = state.getStringSet("knownVoices", emptySet()).orEmpty().sorted()

    fun remember(options: List<EpisodeOption>) {
        val names = voiceChoices(voices() + options.map(EpisodeOption::voice)).take(2000)
        state.edit().putStringSet("knownVoices", names.toSet()).apply()
    }

    fun succeeded(ref: TitleRef, voice: String) {
        if (voice.length in 1..200) state.edit().putString(ref.id, voice).apply()
    }
}
