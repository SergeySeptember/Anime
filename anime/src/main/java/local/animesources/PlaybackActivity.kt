package local.animesources

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import android.widget.TextView
import java.util.concurrent.Executors
import java.util.concurrent.ConcurrentHashMap

internal const val REQUEST_PLAYER = 1
internal const val PLAYER_FAILED = Activity.RESULT_FIRST_USER
internal const val PLAYER_AUDIO = Activity.RESULT_FIRST_USER + 1
internal const val PLAYER_QUALITY = Activity.RESULT_FIRST_USER + 2
internal const val PLAYER_PREVIOUS = Activity.RESULT_FIRST_USER + 3
internal const val PLAYER_NEXT = Activity.RESULT_FIRST_USER + 4
internal const val PAGE_OPTION_KEY = "selectedOptionKey"
internal const val PAGE_PICK = "pickVoice"
internal const val PAGE_FAILURE = "playerFailure"
internal const val PAGE_VOICE = "voice"
internal const val PAGE_VOICE_KEY = "voiceKey"
internal const val PAGE_QUALITY_LABEL = "qualityLabel"
internal const val PAGE_PROVIDER = "provider"
internal const val PAGE_HAS_PREVIOUS = "hasPrevious"
internal const val PAGE_HAS_NEXT = "hasNext"

internal fun Activity.playerResult(code: Int, position: Long, detail: String = "") {
    setResult(code, Intent().putExtra(PAGE_POSITION, position.coerceIn(0, MAX_VIDEO_MS)).putExtra(PAGE_FAILURE, detail))
    finish()
}

@Suppress("DEPRECATION") // Media3 returns its current playback position to this activity.
class PlaybackActivity : Activity() {
    private val worker = Executors.newSingleThreadExecutor()
    private val store by lazy { LibraryStore.get(this) }
    private val preferences by lazy { PlaybackPreferences(this) }
    private lateinit var ref: TitleRef
    private lateinit var message: TextView
    private lateinit var episodeLabel: TextView
    private var episode = 1
    private var position = 0L
    private var waiting = false
    private var automatic = true
    private var dialog: AlertDialog? = null
    private var currentKey: String? = null
    private var currentVariant = ""
    private var currentStreams = emptyList<PublicStream>()
    private var currentStreamIndex = -1
    private val attempted = linkedSetOf<String>()
    private val refreshed = mutableSetOf<String>()
    private var options: List<EpisodeOption>? = null
    private var deferred: Pair<Int, Intent>? = null
    private var numbers = emptyList<Int>()
    private var appliedPreferences: Pair<Set<String>, Set<String>>? = null
    private data class QualityCheck(val streams: List<PublicStream>, val until: Long)
    private val checked = ConcurrentHashMap<Pair<Int, String>, QualityCheck>()

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val title = intent.titleRef()
        val number = state?.getInt(PAGE_EPISODE) ?: intent.getIntExtra(PAGE_EPISODE, 0)
        if (title == null || number !in 1..10000) {
            finish()
            return
        }
        ref = title
        episode = number
        automatic = state?.getBoolean("automatic") ?: !intent.getBooleanExtra(PAGE_PICK, false)
        waiting = state?.getBoolean("waiting") ?: false
        currentKey = state?.getString("option") ?: intent.getStringExtra(PAGE_OPTION_KEY)
        currentVariant = state?.getString(PAGE_VARIANT).orEmpty()
        attempted.addAll(state?.getStringArrayList("attempted").orEmpty())
        val saved = store.episode(ref, episode)
        position = state?.getLong(PAGE_POSITION) ?: saved.positionMs.takeUnless { saved.watched } ?: 0L

        val content = libraryContent()
        content.append(label(ref.name, 26f))
        episodeLabel = label(getString(R.string.episode_label, episode))
        content.append(episodeLabel)
        message = label(getString(R.string.loading_streams))
        content.append(message)
        content.append(action(getString(R.string.playback_filters)) {
            dialog?.dismiss()
            startActivity(Intent(this, PlaybackSettingsActivity::class.java))
        })

        LibrarySync.request(this) {
            if (!isFinishing && !isDestroyed) {
                val fresh = store.episode(ref, episode)
                if (state == null) position = fresh.positionMs.takeUnless { fresh.watched } ?: 0L
                loadEpisode(fresh)
            }
        }
    }

    private fun loadEpisode(saved: EpisodeProgress) {
        val requested = episode
        options = null
        episodeLabel.text = getString(R.string.episode_label, requested)
        message.setText(R.string.loading_streams)
        val refs = intent.titleRefs(ref)
        worker.execute {
            val indexes = refs.associateWith { EpisodeIndex.load(this, it) }
            val found = indexes.flatMap { (ref, index) -> index.forEpisode(ref, requested) }
            val available = indexes.values.flatMap(EpisodeAvailability::numbers).distinct().sorted()
            val previous = savedCvhOption(saved)?.takeIf { old -> found.none { it.ref == old.ref && it.cvhId == old.cvhId } }
            val selected = preferences.selectedPlayers to preferences.selectedVoices
            val ordered = orderOptions(mergeNativeOptions(found + listOfNotNull(previous)), preferences.preferred(ref), saved,
                selected.first, selected.second)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                numbers = available
                options = ordered
                appliedPreferences = selected
                preferences.remember(ordered)
                val result = deferred
                deferred = null
                when {
                    result != null -> handleResult(result.first, result.second)
                    waiting -> Unit
                    ordered.isEmpty() -> message.setText(R.string.no_native_video)
                    currentKey != null -> current()?.let { prepare(it, highest = true) } ?: next()
                    automatic -> next()
                    else -> pickVoice(null)
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        val before = appliedPreferences ?: return
        if (before != (preferences.selectedPlayers to preferences.selectedVoices)) {
            currentKey = null; currentVariant = ""; attempted.clear(); checked.clear()
            automatic = false
            loadEpisode(store.episode(ref, episode))
        }
    }

    private fun current() = options.orEmpty().firstOrNull { it.key == currentKey }

    private fun next() {
        val next = options.orEmpty().firstOrNull { it.supportsNativePlayback && it.key !in attempted }
        if (next == null || attempted.size >= 4) {
            message.setText(R.string.stream_error)
            pickVoice(null)
        } else {
            prepare(next)
        }
    }

    private fun pickVoice(returnTo: EpisodeOption?) {
        val choices = options.orEmpty()
        if (choices.isEmpty()) return
        dialog?.dismiss()
        val restore = { if (returnTo == null) finish() else prepare(returnTo) }
        val saved = store.episode(ref, episode)
        dialog = pickVoiceWithQuality(choices, ::resolve, restore, { rows, ranks ->
            orderOptions(rows, preferences.preferred(ref), saved, preferences.selectedPlayers, preferences.selectedVoices, ranks)
        }) { option ->
            automatic = true
            attempted.clear()
            prepare(option, highest = true)
        }
    }

    private fun resolve(option: EpisodeOption): List<PublicStream> {
        val key = option.number to option.key
        checked[key]?.takeIf { it.until > SystemClock.elapsedRealtime() }?.let { return it.streams }
        val streams = orderedQualities(option.resolve(playbackAgent()))
        if (streams.isNotEmpty()) checked[key] = QualityCheck(streams, SystemClock.elapsedRealtime() + 35_000)
        return streams
    }

    private fun prepare(option: EpisodeOption, pickQuality: Boolean = false, highest: Boolean = false) {
        currentKey = option.key
        attempted.add(option.key)
        message.text = getString(R.string.playback_opening, option.voice)
        worker.execute {
            val streams = runCatching { resolve(option) }.getOrDefault(emptyList())
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                currentStreams = streams
                currentStreamIndex = -1
                if (streams.isEmpty()) {
                    fail(option, "resolve")
                } else if (pickQuality) {
                    chooseQuality(option, streams)
                } else {
                    launch(option, if (highest) streams.first() else preferredStream(streams))
                }
            }
        }
    }

    private fun preferredStream(streams: List<PublicStream>): PublicStream {
        val saved = currentVariant
        return streams.firstOrNull { saved.isNotEmpty() && it.resumeKey == saved } ?: streams.first()
    }

    private fun chooseQuality(option: EpisodeOption, streams: List<PublicStream>) {
        val qualities = streams.distinctBy { qualityRank(it.label) }
        val labels = qualities.map { qualityLabel(it.label) }
        val restore = { launch(option, preferredStream(streams)) }
        dialog = AlertDialog.Builder(this).setTitle(getString(R.string.quality_for_voice, option.voice))
            .setItems(labels.toTypedArray()) { _, index -> launch(option, qualities[index]) }
            .setNegativeButton(android.R.string.cancel) { _, _ -> restore() }
            .setOnCancelListener { restore() }
            .show()
    }

    private fun launch(option: EpisodeOption, stream: PublicStream) {
        currentVariant = stream.resumeKey
        currentStreamIndex = currentStreams.indexOfFirst { it.url == stream.url }
        waiting = true
        Log.i("AnimePlayback", "open source=${option.ref.source.name} episode=$episode provider=${option.provider} quality=${qualityRank(stream.label)} engine=Media3")
        AppDiagnostics.event("player_open", option.ref, episode = episode, provider = option.provider,
            metrics = mapOf("quality" to qualityRank(stream.label).toLong(), "position" to position), variant = option.key)
        val launch = episodeIntent(option.ref, episode, position, stream)
            .putExtra(PAGE_VOICE, option.voice)
            .putExtra(PAGE_VOICE_KEY, option.voiceKey)
            .putExtra(PAGE_QUALITY_LABEL, stream.label)
            .putExtra(PAGE_PROVIDER, option.provider)
            .putExtra(PAGE_HAS_PREVIOUS, neighboringEpisode(numbers, episode, false) != null)
            .putExtra(PAGE_HAS_NEXT, neighboringEpisode(numbers, episode, true) != null)
            .putExtra("fileVariants", option.files.size > 1 || option.provider.isNotBlank())
        startActivityForResult(launch, REQUEST_PLAYER)
    }

    private fun fail(option: EpisodeOption, detail: String) {
        Log.w("AnimePlayback", "source=${option.ref.source.name} episode=$episode stage=${diagnosticLabel(detail)}")
        AppDiagnostics.event("player_fallback", option.ref, episode = episode, provider = option.provider,
            outcome = diagnosticLabel(detail), metrics = mapOf("attempts" to attempted.size.toLong()))
        if (automatic) {
            val lower = currentStreams.getOrNull(currentStreamIndex + 1).takeIf { currentStreamIndex >= 0 }
            if (lower != null) launch(option, lower) else next()
        } else {
            message.setText(R.string.stream_error)
            pickVoice(null)
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_PLAYER) return
        waiting = false
        if (data == null || resultCode == RESULT_CANCELED) {
            finish()
        } else if (options == null) {
            deferred = resultCode to data
        } else handleResult(resultCode, data)
    }

    private fun handleResult(code: Int, data: Intent) {
        position = data.getLongExtra(PAGE_POSITION, position).coerceIn(0, MAX_VIDEO_MS)
        val option = current()
        when (code) {
            PLAYER_AUDIO -> pickVoice(option)
            PLAYER_QUALITY -> if (option != null) prepare(option, pickQuality = true) else pickVoice(null)
            PLAYER_PREVIOUS, PLAYER_NEXT -> moveEpisode(code == PLAYER_NEXT)
            PLAYER_FAILED -> if (option != null) {
                if (refreshed.add(option.key)) {
                    checked.remove(option.number to option.key)
                    currentStreams = emptyList()
                    currentStreamIndex = -1
                    prepare(option, highest = true)
                } else fail(option, data.getStringExtra(PAGE_FAILURE) ?: "start")
            } else next()
            else -> finish()
        }
    }

    private fun moveEpisode(forward: Boolean) {
        val number = neighboringEpisode(numbers, episode, forward) ?: return
        episode = number
        val saved = store.episode(ref, number)
        position = if (saved.watched) 0L else saved.positionMs
        currentKey = null
        currentVariant = ""
        currentStreams = emptyList()
        currentStreamIndex = -1
        attempted.clear()
        refreshed.clear()
        checked.clear()
        automatic = true
        loadEpisode(saved)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt(PAGE_EPISODE, episode)
        outState.putLong(PAGE_POSITION, position)
        outState.putString(PAGE_VARIANT, currentVariant)
        outState.putBoolean("waiting", waiting)
        outState.putBoolean("automatic", automatic)
        outState.putString("option", currentKey)
        outState.putStringArrayList("attempted", ArrayList(attempted))
        super.onSaveInstanceState(outState)
    }

    override fun onDestroy() {
        dialog?.dismiss()
        worker.shutdownNow()
        super.onDestroy()
    }
}
