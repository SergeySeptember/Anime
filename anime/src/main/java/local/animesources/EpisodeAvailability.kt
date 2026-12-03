package local.animesources

import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.util.Log

internal data class EpisodeOption(
    val ref: TitleRef, val number: Int, val voice: String,
    val cvhId: String? = null, val files: List<PublicStream> = emptyList(), val kodik: KodikVideo? = null,
    val nativeProvider: String = "", val alloha: AllohaVideo? = null
) {
    val voiceKey get() = "${ref.source.name}:$voice"
    val supportsNativePlayback = alloha == null || AllohaPlayback.video(alloha.id, alloha.embed, number) != null
    val provider get() = when {
        cvhId != null -> "CVH"
        kodik != null -> "Kodik"
        alloha != null -> "Alloha"
        else -> nativeProvider
    }
    val key get() = "$voiceKey:$provider:${cvhId ?: kodik?.id ?: alloha?.id.orEmpty()}"
    fun resolve(agent: String): List<PublicStream> = AppDiagnostics.measure("stream_resolve", ref, episode = number, provider = provider, variant = key) { when {
        cvhId != null -> CvhPlayback.streams(cvhId, agent)
        kodik != null -> KodikPlayback.streams(kodik, agent)
        alloha != null -> AllohaPlayback.streams(alloha)
        else -> files
    } }
}

internal fun availableEpisodes(options: List<EpisodeOption>) = options.map(EpisodeOption::number).distinct().sorted()

internal data class EpisodeAvailability(
    val options: List<EpisodeOption>, val reported: Int?, val incomplete: Boolean = false,
    private val animeLibIds: Map<Int, String> = emptyMap()
) {
    val numbers = (availableEpisodes(options.filter(EpisodeOption::supportsNativePlayback)) + animeLibIds.keys).distinct().sorted()
    fun forEpisode(ref: TitleRef, number: Int): List<EpisodeOption> {
        val local = options.filter { it.ref == ref && it.number == number }
        if (ref.source == AnimeSource.AnimeLib) {
            val id = animeLibIds[number] ?: return local
            return local + runCatching { AppDiagnostics.measure("episode_options", ref, episode = number) { AnimeLibPlayback.forEpisode(ref, number, id) } }.getOrElse {
                Log.w("AnimePlayback", "source=AnimeLib episode=$number stage=episode-options error=${it.javaClass.simpleName}")
                emptyList()
            }
        }
        return local
    }
}

internal object EpisodeIndex {
    private data class Cached(val value: EpisodeAvailability, val until: Long)
    private val cache = linkedMapOf<TitleRef, Cached>()

    fun clear() { synchronized(cache) { cache.clear() } }

    fun invalidate(refs: List<TitleRef>) {
        synchronized(cache) { refs.forEach(cache::remove) }
    }

    fun load(context: Context, ref: TitleRef): EpisodeAvailability {
        return AppDiagnostics.measure("episodes", ref) { loadIndex(context, ref) }
    }

    private fun loadIndex(context: Context, ref: TitleRef): EpisodeAvailability {
        synchronized(cache) {
            cache[ref]?.takeIf { it.until > SystemClock.elapsedRealtime() }?.let {
                AppDiagnostics.event("episodes_cache", ref, outcome = "hit")
                return it.value
            }
        }
        val metadata = runCatching { if (ref.source == AnimeSource.AnimeLib) null else TitleDetails.load(ref) }
        val animeLib = runCatching {
            if (ref.source == AnimeSource.AnimeLib) AnimeLibPlayback.episodes(ref) else emptyMap()
        }
        val published = runCatching {
            if (ref.source != AnimeSource.YummyAnime) emptyList()
            else {
                val primary = runCatching { YummyPlayback.options(ref, playbackAgent()) }
                primary.getOrNull()?.takeIf { it.isNotEmpty() }
                    ?: PlaybackPreferences(context).cvhAnimeId(ref)?.let { id ->
                        CvhPlayback.episodes(id, playbackAgent()).map { EpisodeOption(ref, it.number, it.label, it.id) }
                    }
                    ?: primary.getOrThrow()
            }
        }
        val details = metadata.getOrNull()
        val options = published.getOrNull().orEmpty() +
            details?.streamsByEpisode.orEmpty().map { (number, streams) ->
                EpisodeOption(ref, number, context.getString(R.string.original_voice), files = streams)
            }
        val failed = when (ref.source) {
            AnimeSource.YummyAnime -> published.isFailure
            AnimeSource.AnimeLib -> animeLib.isFailure
        }
        if (failed) {
            val error = published.exceptionOrNull() ?: animeLib.exceptionOrNull() ?: metadata.exceptionOrNull()
            Log.w("AnimePlayback", "source=${ref.source.name} stage=episodes error=${error?.javaClass?.simpleName}")
            AppDiagnostics.event("episodes_index", ref, outcome = "partial", error = error)
        }
        val value = EpisodeAvailability(
            options, details?.released, failed, animeLib.getOrDefault(emptyMap())
        )
        synchronized(cache) {
            cache[ref] = Cached(value, SystemClock.elapsedRealtime() + if (failed) 10_000 else 120_000)
            if (cache.size > 40) cache.remove(cache.keys.first())
        }
        return value
    }
}

internal fun playbackAgent(): String = "AnimeSources/0.5 (Android ${Build.VERSION.RELEASE})"
