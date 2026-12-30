package local.animesources

import android.app.Activity
import android.content.ContextWrapper
import android.view.Gravity
import android.view.View
import android.view.KeyEvent
import android.view.ViewConfiguration
import android.widget.LinearLayout
import java.util.concurrent.Executors

/** Inline episode routes. UI holds stable option keys, never signed stream URLs. */
internal class TitleStreamsPanel(private val activity: Activity, private val title: TitleRef,
    private val play: (EpisodeOption) -> Unit) : ContextWrapper(activity) {
    val content = column()
    val watchControlId = View.generateViewId()
    private val expandControlId = View.generateViewId()
    private val firstStreamId = View.generateViewId()
    private val handler = android.os.Handler(android.os.Looper.getMainLooper())
    private val redraw = Runnable { redrawQueued = false; if (!closed) refreshOrder() }
    private val workers = Executors.newFixedThreadPool(3)
    private val loader = Executors.newFixedThreadPool(2)
    private val sorter = Executors.newSingleThreadExecutor()
    private var loadJob: java.util.concurrent.Future<*>? = null
    private var sortJob: java.util.concurrent.Future<*>? = null
    private var sortVersion = 0
    private var redrawQueued = false
    private val preferences = PlaybackPreferences(this)
    private val store = LibraryStore.get(this)
    private var revision = ""
    @Volatile private var generation = 0
    private var closed = false
    private var number = 1
    private var rows = emptyList<EpisodeOption>()
    private var orderedRows = emptyList<EpisodeOption>()
    private val ranks = mutableMapOf<String, Int>()
    private val labels = mutableMapOf<String, String>()
    var selectedKey: String? = null
    private var manual = false
    private var expanded = false
    private var visibleLimit = 12
    private var pendingFocus: Any? = null
    private var renderedState: List<Any>? = null
    val selectionWasManual: Boolean get() = manual

    fun restoreSelection(key: String?, manualSelection: Boolean = true) { selectedKey = key; manual = key != null && manualSelection }

    fun update(episode: Int, version: String, load: () -> List<EpisodeOption>) {
        val next = "$episode:$version:${preferences.selectedPlayers}:${preferences.selectedVoices}"
        if (next == revision) return
        revision = next
        handler.removeCallbacks(redraw)
        redrawQueued = false
        sortJob?.cancel(true)
        sortVersion++
        pendingFocus = activity.currentFocus?.takeIf { it.isDescendantOf(content) }?.tag
        val keepVisible = number == episode && rows.isNotEmpty()
        number = episode
        val request = ++generation
        if (!keepVisible) {
            renderedState = null
            rows = emptyList(); orderedRows = emptyList(); ranks.clear(); labels.clear()
            visibleLimit = 12
            content.removeAllViews()
            content.append(label(getString(R.string.loading_streams), 12f))
        }
        val knownRanks = ranks.toMap()
        val players = preferences.selectedPlayers
        val voices = preferences.selectedVoices
        loadJob?.cancel(true)
        loadJob = loader.submit request@{
            if (request != generation) return@request
            val found = runCatching { mergeNativeOptions(load()) }.getOrDefault(emptyList())
            val ordered = orderOptions(found, preferences.preferred(title), store.episode(title, episode), players, voices, knownRanks)
            activity.runOnUiThread {
                if (closed || request != generation || activity.isDestroyed) return@runOnUiThread
                rows = found
                orderedRows = ordered
                if (selectedKey !in rows.map(EpisodeOption::key)) { selectedKey = null; manual = false }
                render()
                for (option in found.filter { it.supportsNativePlayback && it.files.isEmpty() && it.key !in ranks }) workers.execute quality@{
                    if (request != generation) return@quality
                    val streams = runCatching { orderedQualities(option.resolve(playbackAgent())) }.getOrDefault(emptyList())
                    activity.runOnUiThread {
                        if (closed || request != generation || activity.isDestroyed) return@runOnUiThread
                        val best = streams.firstOrNull()
                        ranks[option.key] = best?.let { qualityRank(it.label) } ?: -1
                        labels[option.key] = best?.let { qualityLabel(it.label) } ?: getString(R.string.quality_unavailable)
                        if (!redrawQueued) {
                            redrawQueued = true
                            handler.postDelayed(redraw, 350)
                        }
                    }
                }
            }
        }
    }

    private fun refreshOrder() {
        val request = generation
        val version = ++sortVersion
        val snapshot = rows
        val quality = ranks.toMap()
        val episode = number
        val players = preferences.selectedPlayers
        val voices = preferences.selectedVoices
        sortJob?.cancel(true)
        sortJob = sorter.submit {
            val ordered = orderOptions(snapshot, preferences.preferred(title), store.episode(title, episode), players, voices, quality)
            activity.runOnUiThread {
                if (closed || request != generation || version != sortVersion || activity.isDestroyed) return@runOnUiThread
                orderedRows = ordered
                render()
            }
        }
    }

    private fun render() {
        val focused = activity.currentFocus?.takeIf { it.isDescendantOf(content) }?.tag
            ?: pendingFocus.takeIf { activity.currentFocus == null }
        val ordered = orderedRows
        if (!manual || selectedKey == null) selectedKey = ordered.firstOrNull { it.supportsNativePlayback }?.key
        val visibleRows = ordered.filterIndexed { index, option ->
            index < (if (expanded) visibleLimit else if (isTablet) 3 else 4) || option.key == selectedKey || "stream:${option.key}" == focused
        }
        val qualities = visibleRows.associate { option -> option.key to (
            labels[option.key] ?: option.files.maxByOrNull { qualityRank(it.label) }?.let { qualityLabel(it.label) }
                ?: getString(R.string.quality_checking)) }
        val watched = store.episode(title, number).watched
        val state = listOf(number, expanded, visibleLimit, selectedKey.orEmpty(), ordered.size, watched,
            visibleRows.map { it.key to qualities[it.key] })
        // A quality result below the visible portion must not recreate controls or disturb D-pad focus.
        if (state == renderedState) return
        renderedState = state
        content.removeAllViews()
        if (ordered.isEmpty()) { content.append(label(getString(R.string.no_native_video), 12f)); return }
        val chosen = ordered.firstOrNull { it.key == selectedKey }
        content.append(cinemaActions(
            cinemaButton("▶  Смотреть серию $number", true) { chosen?.let(play) }.apply {
                id = watchControlId
                tag = "watch-stream"; isEnabled = chosen?.supportsNativePlayback == true
                nextFocusDownId = if (ordered.size > (if (isTablet) 3 else 4)) expandControlId else firstStreamId
            },
            cinemaButton(getString(if (watched) R.string.episode_unmark_short else if (isTablet) R.string.tablet_mark_watched else R.string.episode_mark_short)) {
                val old = store.episode(title, number)
                store.markWatched(title, number, !old.watched); LibrarySync.request(activity); render()
            }.apply {
                tag = "mark-stream"
                nextFocusDownId = if (ordered.size > (if (isTablet) 3 else 4)) expandControlId else firstStreamId
            }
        ), 0)
        content.append(LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(label("Озвучка и поток", if (isTablet) 18f else 16f).apply { setTypeface(typeface, android.graphics.Typeface.BOLD) }, LinearLayout.LayoutParams(0, wrap, 1f))
            if (ordered.size > (if (isTablet) 3 else 4)) addView(cinemaPill(if (expanded) "Свернуть" else "Все варианты · ${ordered.size}", false) {
                expanded = !expanded; render()
            }.apply {
                id = expandControlId; tag = "expand-streams"
                nextFocusUpId = watchControlId; nextFocusDownId = firstStreamId
                minHeight = dp(if (isTablet) 48 else 30); minimumHeight = dp(if (isTablet) 48 else 30)
            })
        })
        if (isTablet) content.append(LinearLayout(this).apply {
            setPadding(dp(12), 0, dp(12), 0)
            listOf("" to 0.25f, getString(R.string.audio) to 2.4f, getString(R.string.tablet_source) to 1.4f,
                getString(R.string.tablet_player) to 1.1f, getString(R.string.tablet_quality) to 0.9f).forEach { (text, weight) ->
                addView(label(text, 12f).apply { setTextColor(MUTED) }, LinearLayout.LayoutParams(0, wrap, weight))
            }
        }, 2)
        visibleRows.forEachIndexed { index, option ->
            val max = qualities.getValue(option.key)
            val selected = option.key == selectedKey
            content.append(LinearLayout(this).apply {
                tag = "stream:${option.key}"
                if (index == 0) {
                    id = firstStreamId
                    nextFocusUpId = if (ordered.size > (if (isTablet) 3 else 4)) expandControlId else watchControlId
                }
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(if (isTablet) 48 else 34)
                setPadding(dp(12), dp(3), dp(12), dp(3))
                background = focusBackground(PANEL)
                isSelected = selected
                isFocusable = true; isClickable = true; isEnabled = option.supportsNativePlayback
                val cells = listOf((if (selected) "✓" else "") to 0.25f, option.voice to 2.4f,
                    option.ref.source.label to 1.4f, option.provider to 1.1f, max to 0.9f)
                cells.forEachIndexed { index, (text, weight) ->
                    addView(label(text, if (isTablet) { if (index == 1) 14f else 12f } else if (index == 1) 12f else 11f).apply {
                        setTextColor(if (index == 0) ACCENT else if (index in 2..3) MUTED else INK)
                        maxLines = 2
                        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    }, LinearLayout.LayoutParams(0, wrap, weight))
                }
                contentDescription = "${option.voice} · ${option.ref.source.label} · ${option.provider} · $max"
                setOnClickListener {
                    selectedKey = option.key; manual = true; render()
                    if (isTv) content.findViewWithTag<View>("stream:${option.key}")?.requestFocus()
                }
                val launchHeld = { selectedKey = option.key; manual = true; play(option) }
                if (isTv) {
                    var holdLaunched = false
                    setOnLongClickListener {
                        if (!holdLaunched) { holdLaunched = true; launchHeld() }
                        true
                    }
                    setOnKeyListener { view, code, event ->
                        if (code !in listOf(KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER)) false
                        else if (event.action == KeyEvent.ACTION_DOWN) {
                            if (event.repeatCount == 0) holdLaunched = false
                            val held = event.isLongPress || event.repeatCount > 0 &&
                                event.eventTime - event.downTime >= ViewConfiguration.getLongPressTimeout()
                            if (held && !holdLaunched) {
                                holdLaunched = true; view.cancelLongPress(); view.isPressed = false
                                launchHeld()
                            }
                            holdLaunched
                        } else if (event.action == KeyEvent.ACTION_UP && holdLaunched) {
                            holdLaunched = false; view.isPressed = false; true
                        } else false
                    }
                } else setOnLongClickListener { launchHeld(); true }
            }, 5)
        }
        if (expanded && ordered.size > visibleLimit) content.append(cinemaButton(getString(R.string.more_streams)) {
            visibleLimit += 12
            render()
        }.apply { tag = "more-streams" })
        focused?.let { content.findViewWithTag<View>(it)?.requestFocus() }
        pendingFocus = null
    }

    fun close() {
        closed = true; generation++; loadJob?.cancel(true); sortJob?.cancel(true)
        loader.shutdownNow(); sorter.shutdownNow(); handler.removeCallbacksAndMessages(null); workers.shutdownNow()
    }
}

private fun View.isDescendantOf(parent: View): Boolean {
    var current: android.view.ViewParent? = this.parent
    while (current != null) { if (current === parent) return true; current = current.parent }
    return false
}
