package local.animesources

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import java.util.concurrent.Executors

class TitleActivity : Activity() {
    private val posters by lazy { PosterLoader(this) }
    private val workers = Executors.newFixedThreadPool(4)
    private val store by lazy { LibraryStore.get(this) }
    private lateinit var ref: TitleRef
    private lateinit var sourceInfo: TextView
    private lateinit var factsPanel: TitleFactsPanel
    private lateinit var actions: LinearLayout
    private var refs = emptyList<TitleRef>()
    private val availability = linkedMapOf<TitleRef, EpisodeAvailability>()
    private var pending = 0
    private var selected = 1
    private var resume = false
    private lateinit var streams: TitleStreamsPanel
    private lateinit var watchOrder: WatchOrderPanel
    private var pausedState: List<Any>? = null
    private var tabletPane: TabletTitlePane? = null
    private var visible = false
    private var renderedLibraryState: List<Any>? = null
    private val syncUpdated: () -> Unit = {
        if (visible && ::actions.isInitialized && renderedLibraryState != viewState()) render()
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val title = intent.titleRef()
        if (title == null) {
            finish()
            return
        }
        ref = title
        watchOrder = WatchOrderPanel(this) { facts -> factsPanel.show(facts) }
        streams = TitleStreamsPanel(this, title) { option ->
            startActivity(Intent(this, PlaybackActivity::class.java)
                .putTitleRefs(option.ref, refs)
                .putExtra(PAGE_EPISODE, option.number)
                .putExtra(PAGE_OPTION_KEY, option.key))
        }.apply { restoreSelection(state?.getString(PAGE_OPTION_KEY), state?.getBoolean("manualStream") ?: true) }
        refs = intent.titleRefs(ref)
        val progress = store.episodes(ref)
        selected = state?.getInt(PAGE_EPISODE)?.takeIf { it > 0 } ?: intent.getIntExtra(
            PAGE_EPISODE,
            progress.filter { it.playedAt > 0 && !it.watched }.maxByOrNull(EpisodeProgress::playedAt)?.number
                ?: ((progress.filter(EpisodeProgress::watched).maxOfOrNull(EpisodeProgress::number) ?: 0) + 1)
        ).coerceIn(1, 10000)
        resume = state?.getBoolean(RESUME) ?: intent.getBooleanExtra(RESUME, false)

        if (isTabletWide) {
            tabletPane = TabletTitlePane(this, ref, posters).also { sourceInfo = it.sourceInfo; factsPanel = it.factsPanel; actions = it.actions }
        } else createSingleColumn()

        val initial = refs
        val additional = listOf(AnimeSource.YummyAnime, AnimeSource.AnimeLib)
            .filter { source -> initial.none { it.source == source } }
        pending = initial.size + additional.size
        initial.forEach(::load)
        for (source in additional) {
            val name = ref.name
            workers.execute {
                val match = runCatching {
                    SourceCatalog.load(source, name).firstOrNull { titleId(it.name) == ref.id }?.let {
                        TitleRef(source, it.name, it.url)
                    }
                }.getOrNull()
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    if (match != null) {
                        refs = refs + match
                        load(match)
                    } else complete()
                }
            }
        }
        render()
    }

    private fun createSingleColumn() {
        val content = libraryContent()
        sourceInfo = label("", 10f).apply { setTextColor(MUTED) }
        factsPanel = TitleFactsPanel(this)
        val heading = LinearLayout(this).apply {
            gravity = android.view.Gravity.CENTER_VERTICAL
            val image = android.widget.ImageView(this@TitleActivity).apply {
                scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
                background = surface(PANEL, 10); clipToOutline = true
            }
            addView(image, LinearLayout.LayoutParams(dp(if (isTablet) 116 else 70), dp(if (isTablet) 154 else 90)).apply { marginEnd = dp(22) })
            posters.show(CatalogMetadata.entry(ref), image)
            addView(column().apply {
                append(label(refs.joinToString(" · ") { it.source.label }, 10f).apply { setTextColor(ACCENT) })
                append(label(ref.name, 24f).apply { setTypeface(typeface, android.graphics.Typeface.BOLD); maxLines = 2 })
                append(factsPanel.content)
                append(sourceInfo)
            }, LinearLayout.LayoutParams(0, wrap, 1f))
        }
        content.append(heading, 8)
        (content.parent as android.widget.ScrollView).setOnScrollChangeListener { _, _, _, _, _ -> posters.updateVisible() }
        actions = column()
        content.append(actions)
    }

    private fun load(candidate: TitleRef) {
        watchOrder.load(candidate)
        workers.execute {
            val result = EpisodeIndex.load(this, candidate)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                availability[candidate] = result
                complete()
            }
        }
    }

    private fun complete() {
        pending--
        if (pending == 0) {
            val count = liveNumbers().lastOrNull() ?: reported()
            if (count != null) {
                val seen = if (PlaybackPreferences(this).selectedVoices.isEmpty()) count else ReleaseMonitor.count(this, ref)
                // Seeing an episode in another team must not acknowledge the preferred dub's later release.
                if (seen != null) store.markSeen(ref, seen)
                ReleaseMonitor.acknowledge(this, ref)
            }
            if (resume) {
                resume = false
                if (selected in liveNumbers() || options().any { it.number == selected }) openPlayback(selected, false)
            }
        }
        render()
    }

    override fun onResume() {
        super.onResume()
        visible = true
        LibrarySync.observe(syncUpdated)
        if (::actions.isInitialized && pausedState?.let { it != viewState() } == true) render()
        pausedState = null
    }

    override fun onPause() {
        visible = false
        LibrarySync.stopObserving(syncUpdated)
        if (::actions.isInitialized) pausedState = viewState()
        super.onPause()
    }

    private fun viewState(): List<Any> {
        val prefs = PlaybackPreferences(this)
        return listOf(store.title(ref), store.episodes(ref), prefs.selectedPlayers, prefs.selectedVoices)
    }

    private fun liveOptions() = refs.flatMap { availability[it]?.options.orEmpty() }.filter(EpisodeOption::supportsNativePlayback)
    private fun liveNumbers() = availability.values.flatMap(EpisodeAvailability::numbers).distinct().sorted()

    private fun options(): List<EpisodeOption> {
        val found = liveOptions()
        val remembered = store.episodes(ref).mapNotNull(::savedCvhOption)
            .filter { saved ->
                availability[saved.ref]?.incomplete == true &&
                    found.none { it.ref == saved.ref && it.cvhId == saved.cvhId }
            }
        return found + remembered
    }

    private fun reported() = availability.values.mapNotNull(EpisodeAvailability::reported).maxOrNull()

    private fun render() {
        val priorFocus = currentFocus?.tag
        val status = store.title(ref)
        val progress = store.episodes(ref).associateBy(EpisodeProgress::number)
        val available = liveNumbers()
        val maximum = available.lastOrNull()
        val published = reported()
        sourceInfo.text = when {
            maximum != null && available.size == maximum -> getString(R.string.available_episodes, maximum)
            maximum != null -> getString(R.string.available_episodes_range, available.size, maximum)
            pending > 0 -> getString(R.string.loading_episodes)
            published != null -> getString(R.string.catalog_episode_count, published)
            else -> getString(R.string.no_native_video)
        }

        actions.removeAllViews()
        tabletPane?.sources?.text = refs.joinToString(" · ") { it.source.label }
        val changeTracking = {
                store.track(ref, !status.tracked, maximum ?: published ?: 0)
                if (status.tracked) ReleaseMonitor.acknowledge(this, ref)
                else if (android.os.Build.VERSION.SDK_INT >= 33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                    requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 8)
                }
                changed()
        }
        val listButton = cinemaButton(getString(R.string.status_action, statusLabel(status.status)), onClick = ::chooseStatus).apply { tag = "list" }
        val canTrack = status.tracked || pending == 0 && (maximum != null || published != null)
        val side = tabletPane?.status
        if (side != null) {
            side.removeAllViews(); side.append(listButton)
            side.append(android.widget.Switch(this).apply {
                text = getString(R.string.follow); textSize = 13f; setTextColor(INK)
                minHeight = dp(48); isChecked = status.tracked; isEnabled = canTrack; tag = "track"
                setOnCheckedChangeListener { _, checked -> if (checked != status.tracked) changeTracking() }
            })
        } else actions.append(cinemaActions(listButton,
            cinemaButton(getString(if (status.tracked) R.string.unfollow else R.string.follow), onClick = changeTracking)
                .apply { tag = "track"; isEnabled = canTrack }))
        actions.append(watchOrder.content, 10)
        if (maximum == null && pending == 0 && published != null) {
            actions.append(label(getString(R.string.no_native_video)).apply { setTextColor(MUTED) })
        }
        if (maximum != null && pending > 0) {
            actions.append(label(getString(R.string.loading_other_sources), 14f).apply { setTextColor(MUTED) })
        }
        if (maximum == null && pending == 0 && availability.values.any(EpisodeAvailability::incomplete)) {
            actions.append(action(getString(R.string.retry_streams)) {
                EpisodeIndex.invalidate(refs)
                recreate()
            }.apply { tag = "retry" })
        }
        val numbers = if (available.isNotEmpty()) available else if (pending == 0 && published != null && published > 0) {
            (1..published).toList()
        } else progress.keys.sorted()
        if (numbers.isNotEmpty()) {
            val heading = cinemaActions(label(getString(R.string.episodes), if (isTablet) 18f else 16f))
            if (numbers.size >= 30 || (numbers.lastOrNull() ?: 0) >= 30) heading.addView(
                cinemaButton(getString(R.string.jump_episode)) {
                    searchTitles(selected.toString(), R.string.jump_episode, R.string.jump_episode, numeric = true) { value ->
                        val target = jumpEpisode(value, numbers)
                        if (target == null) android.widget.Toast.makeText(this, R.string.episode_not_available, android.widget.Toast.LENGTH_SHORT).show()
                        else { selected = target; render(); actions.findViewWithTag<View>("select-$target")?.requestFocus() }
                    }
                }, LinearLayout.LayoutParams(wrap, wrap).apply { marginStart = dp(20) })
            actions.append(heading, 8)
            val pageSize = if (isTv) 20 else 16
            val start = episodePageStart(numbers, selected, pageSize)
            val page = numbers.drop(start).take(pageSize)
            if (numbers.size > pageSize) {
                actions.append(actionRow(
                    action(getString(R.string.previous_episodes)) {
                        selected = numbers[(start - pageSize).coerceAtLeast(0)]
                        render()
                    }.apply { isEnabled = start > 0; tag = "previous" },
                    label(getString(R.string.episode_range, page.first(), page.last()), 15f).apply { gravity = android.view.Gravity.CENTER },
                    action(getString(R.string.next_episodes)) {
                        selected = numbers[(start + pageSize).coerceAtMost(numbers.lastIndex)]
                        render()
                    }.apply { isEnabled = start + pageSize < numbers.size; tag = "next" }
                ))
            }
            val columns = if (isTv) 10 else if (resources.configuration.screenWidthDp >= 900) 9 else if (resources.configuration.screenWidthDp >= 600) 6 else 4
            page.chunked(columns).forEach { group ->
                val row = actionRow(*group.map { number ->
                    val suffix = if (isTablet) { if (progress[number]?.watched == true) "\n✓" else "" }
                        else if (number == selected) " •" else if (progress[number]?.watched == true) " ✓" else ""
                    cinemaPill(number.toString() + suffix, number == selected) { selected = number; render() }.apply {
                        minHeight = dp(if (isTablet) 54 else 32); minimumHeight = dp(if (isTablet) 54 else 32)
                        tag = "select-$number"
                        if (number in page.takeLast((page.size % columns).takeIf { it != 0 } ?: columns)) {
                            nextFocusDownId = streams.watchControlId
                        }
                        contentDescription = getString(R.string.episode_label, number)
                    }
                }.toTypedArray())
                repeat(columns - group.size) {
                    row.addView(View(this), LinearLayout.LayoutParams(0, 0, 1f).apply { marginStart = dp(6) })
                }
                actions.append(row)
            }
            val chosen = selected.takeIf { it in numbers } ?: page.first()
            actions.append(streams.content, 10)
            val indexes = availability.toMap()
            if (indexes.isNotEmpty()) streams.update(chosen, indexes.keys.joinToString { it.url }) {
                indexes.flatMap { (candidate, index) -> index.forEpisode(candidate, chosen) }
            }
        }
        if (isTv && priorFocus != null) actions.findViewWithTag<View>(priorFocus)?.requestFocus()
        renderedLibraryState = viewState()
    }

    private fun chooseStatus() {
        val choices = LibraryStatus.entries + listOf(null)
        AlertDialog.Builder(this).setTitle(R.string.library)
            .setItems(choices.map(::statusLabel).toTypedArray()) { _, index ->
                store.setStatus(ref, choices[index])
                changed()
            }.show()
    }

    private fun openPlayback(number: Int, chooseVoice: Boolean) {
        selected = number
        val previous = store.episode(ref, number)
        val playableRefs = (options().filter { it.number == number }.map(EpisodeOption::ref) +
            refs.filter { number in availability[it]?.numbers.orEmpty() }).distinct()
        val main = previous.ref.takeIf { previous.playedAt > 0 && !previous.watched && it in playableRefs }
            ?: playableRefs.firstOrNull() ?: return
        startActivity(Intent(this, PlaybackActivity::class.java)
            .putTitleRefs(main, (playableRefs + refs).distinctBy(TitleRef::source))
            .putExtra(PAGE_EPISODE, number)
            .putExtra(PAGE_PICK, chooseVoice))
    }

    private fun changed() {
        render()
        LibrarySync.request(this)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString(PAGE_OPTION_KEY, streams.selectedKey)
        outState.putBoolean("manualStream", streams.selectionWasManual)
        outState.putInt(PAGE_EPISODE, selected)
        outState.putBoolean(RESUME, resume)
        super.onSaveInstanceState(outState)
    }

    override fun onDestroy() {
        if (::streams.isInitialized) streams.close()
        if (::watchOrder.isInitialized) watchOrder.close()
        posters.close()
        workers.shutdownNow()
        super.onDestroy()
    }

    companion object {
        const val RESUME = "resumeOnLoad"
    }
}
