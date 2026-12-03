package local.animesources

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject

internal const val PAGE_REF = "titleRef"
internal const val PAGE_ALTERNATIVES = "titleAlternatives"
internal const val PAGE_EPISODE = "episode"
internal const val PAGE_POSITION = "position"
internal const val PAGE_STREAM = "stream"
internal const val PAGE_MIME = "mime"
internal const val PAGE_VARIANT = "variant"
internal const val PAGE_AGENT = "playbackAgent"
internal const val PAGE_REFERER = "playbackReferer"
internal const val PAGE_SESSION = "streamSession"

internal fun Intent.titleRef(): TitleRef? =
    getStringExtra(PAGE_REF)?.let { runCatching { TitleRef.parse(JSONObject(it)) }.getOrNull() }

internal fun Intent.putTitleRefs(ref: TitleRef, alternatives: List<TitleRef>) = apply {
    putExtra(PAGE_REF, ref.json().toString())
    putExtra(PAGE_ALTERNATIVES, JSONArray(alternatives.map { it.json() }).toString())
}

internal fun Intent.titleRefs(ref: TitleRef): List<TitleRef> {
    val alternatives = runCatching { JSONArray(getStringExtra(PAGE_ALTERNATIVES).orEmpty()) }.getOrNull()
    val matches = alternatives?.let { values ->
        (0 until minOf(values.length(), AnimeSource.entries.size)).mapNotNull { index ->
            values.optJSONObject(index)?.let(TitleRef::parse)?.takeIf { it.id == ref.id }
        }
    }.orEmpty()
    return (listOf(ref) + matches).distinctBy(TitleRef::source)
}

internal fun Context.openTitle(ref: TitleRef, alternatives: List<TitleRef> = emptyList()) {
    startActivity(Intent(this, TitleActivity::class.java).putTitleRefs(ref, alternatives))
    // A franchise change replaces the detail page, keeping its catalog/library parent.
    if (this is TitleActivity) finish()
}

internal fun Context.episodeIntent(
    ref: TitleRef, number: Int, savedPosition: Long, stream: PublicStream
): Intent = Intent(this, StreamActivity::class.java).apply {
    putExtra(PAGE_REF, ref.json().toString())
    putExtra(PAGE_EPISODE, number)
    putExtra(PAGE_POSITION, savedPosition)
    putExtra(PAGE_STREAM, stream.url)
    putExtra(PAGE_MIME, stream.mime)
    putExtra(PAGE_VARIANT, stream.resumeKey)
    putExtra(PAGE_AGENT, stream.playbackUserAgent)
    putExtra(PAGE_REFERER, stream.referer)
    putExtra(PAGE_SESSION, stream.sessionKey)
}

internal fun Activity.libraryContent(): LinearLayout {
    val content = column().apply {
        val edge = dp(20)
        setPadding(edge, edge, edge, edge)
    }
    if (isTablet) {
        val selected = if (this is PlaybackSettingsActivity) 4 else if (this is LibraryActivity) 2 else 1
        val title = if (this is TitleActivity || this is PlaybackActivity) intent.titleRef()?.name.orEmpty()
            else getString(if (selected == 4) R.string.settings else if (selected == 2) R.string.library else R.string.app_name)
        val page = TabletPage(this, selected, title, ::tabletDestination)
        page.body.addView(ScrollView(this).apply { isFillViewport = true; addView(content) }, LinearLayout.LayoutParams(fill, fill))
        return content
    }
    val root = column().apply { setBackgroundColor(SCREEN); fitsSystemWindows = true }
    root.addView(cinemaNavigation(if (this is PlaybackSettingsActivity) 4 else if (this is LibraryActivity) 2 else 0) { section ->
        startActivity(android.content.Intent(this, CatalogActivity::class.java)
            .addFlags(android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP).putExtra(OPEN_SECTION, section))
    }.apply { setPadding(dp(24), dp(8), dp(24), dp(8)) })
    root.addView(ScrollView(this).apply {
        isFillViewport = true
        fitsSystemWindows = true
        setBackgroundColor(SCREEN)
        addView(content)
    }, LinearLayout.LayoutParams(fill, 0, 1f))
    setContentView(root)
    return content
}

internal fun Context.label(value: String, size: Float = 16f) = TextView(this).apply {
    text = value
    textSize = size
    setTextColor(INK)
    setPadding(0, dp(4), 0, dp(4))
}

internal fun Context.statusLabel(status: LibraryStatus?): String = getString(when (status) {
    LibraryStatus.Watching -> R.string.status_watching
    LibraryStatus.Planned -> R.string.status_planned
    LibraryStatus.Completed -> R.string.status_completed
    LibraryStatus.OnHold -> R.string.status_hold
    null -> R.string.status_none
})
