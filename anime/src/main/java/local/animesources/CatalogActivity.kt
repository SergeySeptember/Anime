package local.animesources

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.View
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.HorizontalScrollView
import android.widget.Button
import org.jsoup.HttpStatusException
import java.io.IOException
import java.io.UncheckedIOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.Executors

class CatalogActivity : Activity() {
    private enum class Section(val label: Int) {
        Home(R.string.home), Catalog(R.string.catalog), Library(R.string.library), Network(R.string.network),
        Settings(R.string.settings)
    }

    private data class Listing(val titles: List<AnimeTitle>, val status: String, val sectionLabel: String = "")
    private class ListingState {
        val results = mutableMapOf<AnimeSource, Listing>()
        var generation = 0
        var pending = 0
    }

    private val workers = Executors.newFixedThreadPool(AnimeSource.entries.size)
    private val posterLoader by lazy { PosterLoader(this) }
    private val home = ListingState()
    private val search = ListingState()
    private val store by lazy { LibraryStore.get(this) }
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var nav: LinearLayout
    private lateinit var scroll: ScrollView
    private lateinit var content: LinearLayout
    private var tabletPage: TabletPage? = null
    private var section = Section.Home
    private var navigationRequest = 0
    private var query = ""
    private var catalogSource: AnimeSource? = null
    private var visible = false
    private var libraryMode = 0
    private val libraryPanel = lazy { LibraryPanel(this, libraryMode) }
    private val settingsPanel = lazy { PlaybackSettingsPanel(this) }
    private var activePanel: CatalogPanel? = null
    private var continuation: EpisodeProgress? = null
    private var releases = emptyList<NewRelease>()
    private var syncStatus = SyncStatus.Local
    private val tail = mutableListOf<AnimeTitle>()
    private var newOffset = 0
    private var topOffset = 0
    private var tailLoading = false
    private var tailHasMore = true
    private var tailFailed = false
    private var tailGeneration = 0
    private var tailBox: LinearLayout? = null
    private val syncTick = object : Runnable {
        override fun run() {
            if (section != Section.Library) {
                updateLibraryPreview()
                ReleaseMonitor.check(this@CatalogActivity, changed = { if (visible && !isDestroyed) updateLibraryPreview() })
                LibrarySync.request(this@CatalogActivity) {
                    if (visible) updateLibraryPreview()
                }
            }
            handler.postDelayed(this, SYNC_INTERVAL_MS)
        }
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        // Some TV launchers start another MAIN activity on top of the existing title/player.
        // Finish only that duplicate; singleTask/CLEAR_TOP would discard the page underneath.
        if (duplicateLauncherStart(isTaskRoot, intent.action,
                intent.hasCategory(Intent.CATEGORY_LAUNCHER) || intent.hasCategory(Intent.CATEGORY_LEANBACK_LAUNCHER),
                intent.hasExtra(OPEN_SECTION))) {
            finish()
            return
        }
        section = Section.entries.getOrElse(state?.getInt("section") ?: intent.getIntExtra(OPEN_SECTION, 0)) { Section.Home }
        query = state?.getString("query").orEmpty()
        catalogSource = AnimeSource.entries.firstOrNull { it.name == state?.getString("catalogSource") }
        libraryMode = state?.getInt("libraryMode") ?: 0
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            fitsSystemWindows = true
            setBackgroundColor(SCREEN)
        }
        nav = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(SCREEN)
            setPadding(dp(24), dp(8), dp(24), dp(8))
        }
        content = column().apply {
            val edge = dp(if (isTv) 24 else 16)
            setPadding(edge, edge, edge, edge)
        }
        scroll = ScrollView(this).apply {
            isFillViewport = true
            addView(content)
            setOnScrollChangeListener { _, _, _, _, _ ->
                posterLoader.updateVisible()
                activePanel?.scrolled()
                maybeLoadTail()
            }
        }
        if (isTablet) {
            tabletPage = TabletPage(this, section.ordinal, getString(section.label)) { navigate(Section.entries[it]) }.also { page ->
                val searchButton = cinemaButton(getString(R.string.tablet_search)) { showSearch() }.apply { tag = SEARCH_BUTTON }
                page.toolbar.addView(searchButton, LinearLayout.LayoutParams(dp(if (isTabletWide) 280 else 180), wrap).apply { marginStart = dp(20) })
                page.body.addView(scroll, LinearLayout.LayoutParams(fill, fill))
            }
        } else {
            root.addView(nav, LinearLayout.LayoutParams(fill, wrap))
            root.addView(scroll, LinearLayout.LayoutParams(fill, 0, 1f))
            setContentView(root)
        }
        continuation = store.continueEntry()
        renderNav()
        loadCatalog(home, "")
        if (section == Section.Catalog && query.isNotBlank()) loadCatalog(search, query)
        if (isTablet && state == null && intent.getBooleanExtra(OPEN_TABLET_SEARCH, false)) {
            intent.removeExtra(OPEN_TABLET_SEARCH)
            content.post { if (!isFinishing && !isDestroyed) showSearch() }
        }
        if (isTv && section == Section.Home) content.findViewWithTag<View>(RESUME_BUTTON)?.requestFocus()
    }

    override fun onResume() {
        super.onResume()
        if (!::content.isInitialized) return
        visible = true
        activePanel?.resume()
        syncTick.run()
        if (section == Section.Network) render()
    }

    override fun onPause() {
        visible = false
        activePanel?.pause()
        handler.removeCallbacks(syncTick)
        super.onPause()
    }

    override fun onNewIntent(newIntent: Intent) {
        super.onNewIntent(newIntent)
        intent = newIntent
        if (newIntent.hasExtra(OPEN_SECTION)) {
            navigate(Section.entries.getOrElse(newIntent.getIntExtra(OPEN_SECTION, 0)) { Section.Home })
        }
        if (isTablet && newIntent.getBooleanExtra(OPEN_TABLET_SEARCH, false)) {
            newIntent.removeExtra(OPEN_TABLET_SEARCH)
            showSearch()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt("section", section.ordinal)
        outState.putString("query", query)
        outState.putString("catalogSource", catalogSource?.name)
        outState.putInt("libraryMode", if (libraryPanel.isInitialized()) libraryPanel.value.viewMode else libraryMode)
        super.onSaveInstanceState(outState)
    }

    @Suppress("DEPRECATION")
    @Deprecated("Android TV uses the system Back key.")
    override fun onBackPressed() {
        if (section != Section.Home) navigate(Section.Home)
        else super.onBackPressed()
    }

    private fun navigate(destination: Section, ensureSearch: Boolean = true) {
        val request = ++navigationRequest
        if (destination == Section.Home) {
            LibrarySync.request(this) {
                // A late response must not take the user back from a newer navigation choice.
                if (!isFinishing && !isDestroyed && visible && request == navigationRequest) {
                    continuation = store.continueEntry()
                    releases = ReleaseMonitor.updates(this)
                    syncStatus = LibrarySync.status
                    navigateNow(Section.Home, force = true)
                    Log.d("AnimeSync", "home refreshed status=$syncStatus")
                }
            }
            return
        }
        navigateNow(destination, ensureSearch)
    }

    private fun navigateNow(destination: Section, ensureSearch: Boolean = true, force: Boolean = false) {
        if (section == destination && !force) return
        activePanel?.pause()
        section = destination
        renderNav()
        render()
        scroll.scrollTo(0, 0)
        if (isTv) nav.findViewWithTag<View>(section.ordinal)?.requestFocus()
        if (ensureSearch && section == Section.Catalog && query.isNotBlank() && search.generation == 0) {
            loadCatalog(search, query)
        }
    }

    private fun renderNav() {
        tabletPage?.let { page ->
            page.heading.setText(section.label)
            page.navigation(if (section == Section.Network) Section.Settings.ordinal else section.ordinal) { navigate(Section.entries[it]) }
            return
        }
        nav.removeAllViews()
        nav.addView(cinemaNavigation(if (section == Section.Network) Section.Settings.ordinal else section.ordinal) { ordinal ->
            navigate(Section.entries[ordinal])
        })
    }

    private fun updateLibraryPreview() {
        val previous = continuation
        val previousStatus = syncStatus
        val previousReleases = releases
        continuation = store.continueEntry()
        releases = ReleaseMonitor.updates(this)
        syncStatus = LibrarySync.status
        if ((section == Section.Home && (previous != continuation || releases != previousReleases)) ||
            (section == Section.Network && previousStatus != syncStatus)
        ) render()
    }

    private fun loadCatalog(target: ListingState, requested: String) {
        val request = ++target.generation
        if (target === search) target.results.clear()
        target.pending = AnimeSource.entries.size
        render()
        for (source in AnimeSource.entries) {
            workers.execute {
                val start = SystemClock.elapsedRealtime()
                var sectionLabel = ""
                val result = try {
                    val titles = if (target === home) DiscoveryFeed.front(source).let { section ->
                        sectionLabel = section.label
                        section.titles
                    } else SourceCatalog.load(source, requested)
                    Result.success(titles)
                } catch (error: IOException) {
                    Result.failure(error)
                } catch (error: UncheckedIOException) {
                    Result.failure(error.cause ?: error)
                } catch (error: RuntimeException) {
                    Log.w("AnimeCatalog", "source=${source.name} stage=parse type=${error.javaClass.simpleName}")
                    Result.failure(error)
                }
                val seconds = (SystemClock.elapsedRealtime() - start) / 1000.0
                AppDiagnostics.event(if (requested.isBlank()) "catalog_front" else "catalog_search", source = source,
                    outcome = if (result.isSuccess) "ok" else "failed", error = result.exceptionOrNull(),
                    metrics = mapOf("ms" to (SystemClock.elapsedRealtime() - start), "count" to result.getOrNull().orEmpty().size.toLong()))
                val listing = result.fold(
                    onSuccess = { titles ->
                        val status = when {
                            titles.isNotEmpty() -> getString(R.string.ready, titles.size, seconds)
                            requested.isNotBlank() -> getString(R.string.search_none)
                            else -> getString(R.string.no_cards, seconds)
                        }
                        Listing(titles, status, sectionLabel)
                    },
                    onFailure = { Listing(emptyList(), errorMessage(it)) }
                )
                runOnUiThread {
                    if (isDestroyed || isFinishing || request != target.generation) return@runOnUiThread
                    target.results[source] = listing
                    target.pending--
                    val displayed = if (section == Section.Catalog && query.isNotBlank()) search else home
                    if (target === displayed && section != Section.Library && section != Section.Settings) render()
                }
            }
        }
    }

    private fun entries(listing: ListingState) = groupCatalog(listing.results.mapValues { it.value.titles })

    private fun render() {
        val oldFocus = currentFocus?.tag
        content.removeAllViews()
        tailBox = null
        activePanel = null
        when (section) {
            Section.Home -> renderHome()
            Section.Catalog -> renderCatalog()
            Section.Network -> renderNetwork()
            Section.Library -> activePanel = libraryPanel.value
            Section.Settings -> {
                activePanel = settingsPanel.value
            }
        }
        activePanel?.let { panel ->
            content.append(panel.content)
            if (visible) panel.resume()
        }
        if (isTv && oldFocus != null) content.findViewWithTag<View>(oldFocus)?.requestFocus()
        if (isTv && currentFocus == null) {
            val initial = content.findViewWithTag<View>(RESUME_BUTTON) ?: nav.findViewWithTag(section.ordinal)
            initial?.requestFocus()
        }
    }

    private fun renderHome() {
        if (isTablet) { renderTabletHome(); return }
        continuation?.let { episode ->
            val entry = entries(home).firstOrNull { it.title.id == episode.ref.id }
            val refs = (listOf(episode.ref) + entry?.refs.orEmpty()).distinctBy(TitleRef::source)
            val heroEntry = entry ?: CatalogMetadata.entry(episode.ref)
            val hero = cinemaHero(heroEntry, posterLoader, getString(R.string.continue_watching),
                getString(R.string.episode_at, episode.number, positionLabel(episode.positionMs)),
                actionRow(
                    primaryAction("▶  " + getString(R.string.episode_at, episode.number, positionLabel(episode.positionMs))) { continueEpisode(episode, refs, latest = true) }.apply { tag = RESUME_BUTTON },
                    action(getString(R.string.about_title)) { openTitle(episode.ref, refs) }.apply { tag = ABOUT_BUTTON }
                ))
            content.append(hero)
        }
        if (continuation == null) entries(home).firstOrNull()?.let { entry ->
            content.append(cinemaHero(entry, posterLoader, getString(R.string.discover), "",
                action(getString(R.string.about_title)) { openTitle(entry.title, entry.refs) }.apply { tag = ABOUT_BUTTON }))
        }
        val personal = store.titles().filter { it.status != null || it.tracked }.take(4)
        if (personal.isNotEmpty()) {
            content.append(label("Сегодня в вашей библиотеке", 18f), 18)
            content.cardGrid(personal) { title ->
                val item = CatalogMetadata.entry(title.ref)
                catalogTile(item, posterLoader, subtitle = statusLabel(title.status)) { openTitle(title.ref, item.refs) }
            }
        }
        if (releases.isNotEmpty()) {
            content.append(label(getString(R.string.new_releases), 18f), 14)
            content.cardGrid(releases) { release ->
                val entry = CatalogMetadata.entry(release.title.ref)
                catalogTile(entry, posterLoader, badge = getString(R.string.new_episode_badge, release.maximum)) {
                    openTitle(release.title.ref, entry.refs)
                }
            }
        }
        for (source in AnimeSource.entries) {
            val listing = home.results[source] ?: continue
            if (listing.titles.isEmpty()) continue
            val heading = listing.sectionLabel.ifBlank { getString(R.string.discover) }
            content.append(label("$heading · ${source.label}", 18f), 14)
            val strip = LinearLayout(this)
            groupCatalog(mapOf(source to listing.titles)).forEach { item ->
                strip.addView(catalogTile(item, posterLoader) { openTitle(item.title, item.refs) }.apply {
                    tag = "front:${source.name}:${item.title.id}"
                }, LinearLayout.LayoutParams(dp(if (isTv) 210 else 180), wrap).apply { marginEnd = dp(8) })
            }
            content.append(HorizontalScrollView(this).apply {
                isHorizontalScrollBarEnabled = false
                isFocusable = false
                addView(strip)
                setOnScrollChangeListener { _, _, _, _, _ -> posterLoader.updateVisible() }
            })
        }
        if (entries(home).isEmpty()) showEmpty(home)
        content.append(label(getString(R.string.more_discovery), 18f), 14)
        appendTail()
        content.append(action(getString(R.string.all_catalog)) { navigate(Section.Catalog) }.apply { tag = CATALOG_BUTTON })
    }

    private fun renderTabletHome() {
        val progress = continuation
        val entry = progress?.let { CatalogMetadata.entry(it.ref) } ?: entries(home).firstOrNull()
        if (entry != null) content.append(tabletHero(entry, posterLoader, progress,
            resume = { progress?.let { continueEpisode(it, entry.refs, latest = true) } },
            about = { openTitle(entry.title, entry.refs) }))
        if (releases.isNotEmpty()) {
            content.append(label(getString(R.string.new_releases), 20f).apply { setTypeface(typeface, android.graphics.Typeface.BOLD) }, 18)
            content.tabletShelf(releases, if (isTabletWide) ((tabletContentWidth - 24) / 3).coerceAtLeast(250) else 280, posterLoader) { release ->
                val item = CatalogMetadata.entry(release.title.ref)
                tabletRelease(item, posterLoader, release.maximum) { openTitle(item.title, item.refs) }
            }
        }
        val personal = store.titles().filter { it.status != null || it.tracked }.take(12)
        if (personal.isNotEmpty()) {
            content.append(LinearLayout(this).apply {
                gravity = android.view.Gravity.CENTER_VERTICAL
                addView(label(getString(R.string.library), 20f).apply { setTypeface(typeface, android.graphics.Typeface.BOLD) }, LinearLayout.LayoutParams(0, wrap, 1f))
                addView(cinemaButton(getString(R.string.all_titles)) { navigate(Section.Library) })
            }, 18)
            val cardWidth = if (isTabletWide) ((tabletContentWidth - 48) / 5).coerceAtLeast(150) else 172
            content.tabletShelf(personal, cardWidth, posterLoader) { title ->
                val item = CatalogMetadata.entry(title.ref)
                catalogTile(item, posterLoader, statusLabel(title.status), imageHeightDp = cardWidth) { openTitle(item.title, item.refs) }
            }
        }
        for (source in AnimeSource.entries) {
            val listing = home.results[source] ?: continue
            if (listing.titles.isEmpty()) continue
            content.append(label("${listing.sectionLabel.ifBlank { getString(R.string.discover) }} · ${source.label}", 20f), 18)
            content.tabletShelf(groupCatalog(mapOf(source to listing.titles)), 166, posterLoader) { item ->
                catalogTile(item, posterLoader, imageHeightDp = 205) { openTitle(item.title, item.refs) }
            }
        }
        if (entry == null) showEmpty(home)
        content.append(label(getString(R.string.more_discovery), 20f), 18)
        appendTail()
    }

    private fun renderCatalog() {
        if (!isTablet) content.append(label("Найдите свою историю", 28f).apply { setTypeface(typeface, android.graphics.Typeface.BOLD) })
        val searchButton = cinemaButton(if (query.isBlank()) "⌕  Название аниме" else "⌕  $query", onClick = ::showSearch).apply {
            tag = SEARCH_BUTTON; gravity = android.view.Gravity.START or android.view.Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(10), dp(16), dp(10)); minHeight = dp(46)
        }
        content.append(if (query.isBlank()) searchButton else actionRow(
            searchButton,
            action(getString(R.string.search_clear)) {
                query = ""
                render()
            }.apply { tag = CLEAR_BUTTON }
        ))
        if (query.isNotBlank()) content.append(label(getString(R.string.query_for, query), 15f))
        val current = if (query.isBlank()) home else search
        content.append(cinemaActions(*listOf<AnimeSource?>(null, *AnimeSource.entries.toTypedArray()).map { source ->
            cinemaPill(source?.label ?: "Все источники", source == catalogSource) { catalogSource = source; render() }
        }.toTypedArray()), 16)
        val cards = entries(current).filter { item -> catalogSource == null || item.refs.any { it.source == catalogSource } }
        renderTiles(cards)
        if (query.isBlank() && catalogSource == null) appendTail()
        if (cards.isEmpty()) {
            showEmpty(current)
            if (query.isNotBlank() && search.pending == 0) {
                content.append(label(getString(R.string.search_partial), 14f))
            }
        }
    }

    private fun renderTiles(entries: List<CatalogEntry>) {
        content.cardGrid(entries) { item -> catalogTile(item, posterLoader, portrait = true) { openTitle(item.title, item.refs) } }
    }

    private fun tailEntries(): List<CatalogEntry> {
        val front = entries(home).map { it.title.id }.toSet()
        return groupCatalog(mapOf(AnimeSource.YummyAnime to tail)).filterNot { it.title.id in front }
    }

    private fun appendTail() {
        tailBox = column().also { content.append(it) }
        renderTail()
    }

    private fun renderTail() {
        val box = tailBox ?: return
        val focus = currentFocus?.tag
        box.removeAllViews()
        box.cardGrid(tailEntries()) { item -> catalogTile(item, posterLoader) { openTitle(item.title, item.refs) }.apply {
            tag = "tail:${item.title.id}"
        } }
        if (tailHasMore) box.append(action(getString(when {
            tailLoading -> R.string.discovery_loading
            tailFailed -> R.string.discovery_retry
            else -> R.string.discovery_more
        })) { loadTail() }.apply { tag = "loadTail"; isEnabled = !tailLoading })
        else if (tail.isNotEmpty()) box.append(label(getString(R.string.discovery_end)))
        if (focus != null && isTv) box.findViewWithTag<View>(focus)?.requestFocus()
        box.post { posterLoader.updateVisible() }
    }

    private fun maybeLoadTail() {
        if (!visible || tailLoading || !tailHasMore || tailFailed || home.pending > 0) return
        if (section != Section.Home && (section != Section.Catalog || query.isNotBlank())) return
        if (scroll.height > 0 && content.height - scroll.scrollY - scroll.height < dp(240)) loadTail()
    }

    private fun loadTail() {
        if (tailLoading || !tailHasMore) return
        tailLoading = true
        tailFailed = false
        val request = tailGeneration
        renderTail()
        workers.execute {
            val result = runCatching { DiscoveryFeed.more(newOffset, topOffset) }
            runOnUiThread {
                if (isDestroyed || isFinishing || request != tailGeneration) return@runOnUiThread
                tailLoading = false
                result.onSuccess { page ->
                    val ids = tail.map { titleId(it.name) }.toMutableSet()
                    tail += page.titles.filter { ids.add(titleId(it.name)) }
                    newOffset = page.newOffset
                    topOffset = page.topOffset
                    tailHasMore = page.hasMore
                    tailFailed = page.failed
                }.onFailure { tailFailed = true }
                renderTail()
                if (!tailFailed && tailEntries().isEmpty()) scroll.post { maybeLoadTail() }
            }
        }
    }

    private fun showEmpty(listings: ListingState) {
        val status = when {
            listings.pending > 0 -> R.string.loading
            listings === home -> R.string.no_catalog_results
            else -> R.string.search_none
        }
        content.append(label(getString(status)))
    }

    private fun renderNetwork() {
        content.append(label(getString(R.string.network), 26f))
        content.append(label(getString(ContextSyncLabel(syncStatus)), 14f))
        content.append(primaryAction(getString(R.string.refresh)) {
            tailGeneration++; tail.clear(); newOffset = 0; topOffset = 0; tailLoading = false; tailHasMore = true; tailFailed = false
            loadCatalog(home, "")
        }.apply { tag = "refresh" })
        for (source in AnimeSource.entries) {
            val status = if (home.pending > 0 && home.results[source] == null) getString(R.string.loading)
            else home.results[source]?.status ?: getString(R.string.network_error)
            content.append(label(getString(R.string.source_status, source.label, status)))
            val playback = when (source) {
                AnimeSource.YummyAnime -> "CVH / Kodik / Alloha"
                AnimeSource.AnimeLib -> getString(R.string.native_anilib)
            }
            content.append(label(getString(R.string.playback_capability, playback), 13f).apply { setTextColor(MUTED) }, 0)
            if (source == AnimeSource.YummyAnime) {
                content.append(label(getString(R.string.alloha_unavailable), 13f).apply { setTextColor(MUTED) }, 0)
            }
        }
    }

    private fun showSearch() {
        searchTitles(query) { text ->
            query = text
            if (isTablet && section != Section.Catalog) navigate(Section.Catalog, ensureSearch = false)
            if (query.isBlank()) render() else loadCatalog(search, query)
            if (isTv) content.findViewWithTag<View>(SEARCH_BUTTON)?.requestFocus()
        }
    }

    private fun errorMessage(error: Throwable): String = when (error) {
        is HttpStatusException -> getString(R.string.http_error, error.statusCode)
        is SocketTimeoutException -> getString(R.string.timeout)
        is UnknownHostException -> getString(R.string.dns_error)
        else -> getString(R.string.network_error)
    }

    override fun onDestroy() {
        if (libraryPanel.isInitialized()) libraryPanel.value.close()
        if (settingsPanel.isInitialized()) settingsPanel.value.close()
        posterLoader.close()
        workers.shutdownNow()
        super.onDestroy()
    }

    private companion object {
        const val ABOUT_BUTTON = "about"
        const val RESUME_BUTTON = "resume"
        const val CATALOG_BUTTON = "allCatalog"
        const val SEARCH_BUTTON = "search"
        const val CLEAR_BUTTON = "clearSearch"
    }
}
