package local.animesources

import android.app.Activity
import android.content.ContextWrapper
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView

internal const val SYNC_INTERVAL_MS = 20_000L

internal fun ContextSyncLabel(status: SyncStatus): Int = when (status) {
    SyncStatus.Local -> R.string.sync_local
    SyncStatus.Connecting -> R.string.sync_connecting
    SyncStatus.Synced -> R.string.sync_done
    SyncStatus.Unavailable -> R.string.sync_unavailable
}

private val openingContinuations = java.util.WeakHashMap<Activity, Boolean>()

internal fun Activity.continueEpisode(episode: EpisodeProgress, alternatives: List<TitleRef> = emptyList(), latest: Boolean = false) {
    if (openingContinuations.put(this, true) == true) return
    LibrarySync.request(this) {
        openingContinuations.remove(this)
        if (!isFinishing && !isDestroyed) {
            val store = LibraryStore.get(this)
            val fresh = if (latest) store.continueEntry() else store.episodes(episode.ref)
                .filter { it.playedAt > 0 && !it.watched }.maxByOrNull(EpisodeProgress::playedAt)
            val chosen = fresh ?: episode
            startActivity(android.content.Intent(this, TitleActivity::class.java).apply {
                putTitleRefs(chosen.ref, alternatives.filter { it.id == chosen.ref.id })
                putExtra(PAGE_EPISODE, chosen.number)
                putExtra(TitleActivity.RESUME, true)
            })
        }
    }
}

internal fun LibraryStore.continueEntry(): EpisodeProgress? =
    episodes().filter { it.playedAt > 0 && !it.watched }.maxByOrNull(EpisodeProgress::playedAt)

internal fun titleHistory(episodes: List<EpisodeProgress>): List<EpisodeProgress> =
    episodes.filter { it.playedAt > 0 }.sortedByDescending(EpisodeProgress::playedAt).distinctBy { it.ref.id }

class LibraryActivity : Activity() {
    private lateinit var panel: LibraryPanel

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        panel = LibraryPanel(this, state?.getInt("mode") ?: 0)
        val content = libraryContent()
        content.append(panel.content)
        (content.parent as android.widget.ScrollView).setOnScrollChangeListener { _, _, _, _, _ -> panel.scrolled() }
    }

    override fun onResume() { super.onResume(); panel.resume() }
    override fun onPause() { panel.pause(); super.onPause() }
    override fun onSaveInstanceState(outState: Bundle) { outState.putInt("mode", panel.viewMode); super.onSaveInstanceState(outState) }
    override fun onDestroy() { panel.close(); super.onDestroy() }
}

internal class LibraryPanel(private val activity: Activity, mode: Int = 0) : ContextWrapper(activity), CatalogPanel {
    override val content = column()
    private val store by lazy { LibraryStore.get(this) }
    private val handler = Handler(Looper.getMainLooper())
    private val posters by lazy { PosterLoader(this) }
    private lateinit var filters: LinearLayout
    private lateinit var list: LinearLayout
    private lateinit var syncLabel: TextView
    var viewMode = mode.coerceIn(0, LibraryStatus.entries.size + 2)
        private set
    private var displayed = emptyList<Row>()
    private var visible = false
    private val refresh = object : Runnable {
        override fun run() {
            LibrarySync.request(activity) {
                if (visible) render()
            }
            render()
            ReleaseMonitor.check(activity, changed = { if (visible && !activity.isDestroyed) render() })
            handler.postDelayed(this, SYNC_INTERVAL_MS)
        }
    }

    init {
        if (!isTablet) content.append(label(getString(R.string.library), 28f).apply { setTypeface(typeface, android.graphics.Typeface.BOLD) })
        syncLabel = label("", 10f).apply { setTextColor(MUTED) }
        content.append(syncLabel)
        filters = column()
        content.append(filters)
        renderFilters()
        list = column()
        content.append(list)
    }

    override fun resume() {
        if (visible) return
        visible = true
        refresh.run()
        content.post { if (visible) posters.updateVisible() }
    }

    override fun pause() {
        visible = false
        handler.removeCallbacks(refresh)
    }

    override fun scrolled() { posters.updateVisible() }

    private fun renderFilters() {
        val options = listOf(getString(R.string.all_titles), getString(R.string.history), getString(R.string.following)) +
            LibraryStatus.entries.map(::statusLabel)
        val order = listOf(0) + (3 until options.size).toList() + listOf(1, 2)
        val buttons = order.map { which ->
            val choose = {
                viewMode = which
                renderFilters()
                render()
                if (isTv) filters.findViewWithTag<View>(which)?.requestFocus()
                Unit
            }
            val button = cinemaPill(options[which], which == viewMode, choose)
            button.tag = which
            button
        }
        filters.removeAllViews()
        val columns = if (resources.configuration.screenWidthDp >= 820) 7 else 3
        buttons.chunked(columns).forEach { group -> filters.append(actionRow(*group.toTypedArray())) }
    }

    private fun render() {
        syncLabel.setText(ContextSyncLabel(LibrarySync.status))
        val titles = store.titles()
        val tracked = titles.filter(LibraryTitle::tracked)
        val entries = when (viewMode) {
            1 -> titleHistory(store.episodes()).map {
                Row(getString(R.string.episode_at, it.number, positionLabel(it.positionMs)), it.ref, it)
            }
            else -> {
                val status = LibraryStatus.entries.getOrNull(viewMode - 3)
                val preview = when (viewMode) {
                    0 -> titles.filter { it.status != null || it.tracked }
                    2 -> tracked
                    else -> titles.filter { it.status == status }
                }
                preview.sortedBy { it.ref.name.lowercase() }.map { title ->
                    val released = ReleaseMonitor.count(this, title.ref)
                    val newEpisodes = if (title.tracked && released != null && released > title.seenEpisodes) {
                        getString(R.string.tracked_new, released, title.ref.source.label)
                    } else {
                        null
                    }
                    val statusText = title.status?.let(::statusLabel) ?: getString(if (title.tracked) R.string.following else R.string.history)
                    Row(statusText, title.ref, badge = newEpisodes)
                }
            }
        }
        val rows = entries
        if (rows == displayed && list.childCount != 0) return
        val priorFocus = activity.currentFocus?.tag
        displayed = rows
        list.removeAllViews()
        if (rows.isEmpty()) list.addView(label(getString(R.string.library_empty)))
        list.cardGrid(rows) { row ->
            val entry = CatalogMetadata.entry(row.ref)
            catalogTile(entry, posters, row.label, row.badge, portrait = true) {
                val episode = row.episode
                if (episode != null && !episode.watched) activity.continueEpisode(episode, entry.refs) else openTitle(row.ref, entry.refs)
            }.apply { tag = row.ref.id + ":" + row.episode?.number }
        }
        if (isTv && priorFocus != null) list.findViewWithTag<View>(priorFocus)?.requestFocus()
    }

    override fun close() {
        pause()
        posters.close()
    }

    private data class Row(val label: String, val ref: TitleRef, val episode: EpisodeProgress? = null, val badge: String? = null)
}
