package local.animesources

import android.app.Activity
import android.graphics.Typeface
import android.graphics.drawable.StateListDrawable
import android.view.Gravity
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import java.util.concurrent.Executors

/** A separate queue keeps franchise requests independent of episode/quality resolution. */
internal class WatchOrderPanel(private val activity: Activity, private val onFacts: (TitleFacts) -> Unit = {}) {
    val content = activity.column().apply { visibility = View.GONE }
    private val worker = Executors.newSingleThreadExecutor()
    private var requested: TitleRef? = null

    fun load(ref: TitleRef) {
        if (ref.source != AnimeSource.YummyAnime || requested != null) return
        requested = ref
        worker.execute {
            val result = runCatching { YummyPlayback.titlePage(ref) }
            activity.runOnUiThread {
                if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                result.fold({ onFacts(it.facts); render(it.order, ref) }, {
                    content.visibility = View.VISIBLE
                    content.append(activity.cinemaButton(activity.getString(R.string.watch_order_retry)) {
                        content.removeAllViews()
                        content.visibility = View.GONE
                        requested = null
                        load(ref)
                    })
                })
            }
        }
    }

    private fun render(entries: List<WatchOrderEntry>, current: TitleRef) = with(activity) {
        if (entries.size < 2) return@with
        val currentIndex = entries.indexOfFirst { it.isCurrent(current) }
        val cardNames = watchOrderCardNames(entries)
        content.visibility = View.VISIBLE
        content.append(LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(label(getString(R.string.watch_order), if (isTablet) 18f else 16f).apply { setTypeface(typeface, Typeface.BOLD) },
                LinearLayout.LayoutParams(0, wrap, 1f))
            addView(label(if (currentIndex >= 0) getString(R.string.watch_order_position, currentIndex + 1, entries.size)
                else getString(R.string.watch_order_source), 10f).apply { setTextColor(MUTED) })
        }, 0)
        val row = LinearLayout(this)
        val fullName = label("", 13f).apply {
            setTypeface(typeface, Typeface.BOLD)
            // Reserve equal space for long names so moving the focus never shifts the episode grid.
            minLines = if (isTablet) 1 else 2
        }
        fun describe(index: Int) {
            val entry = entries[index]
            fullName.text = "${index + 1}. ${entry.ref.name}"
        }
        val scroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            isFocusable = false
            addView(row, LinearLayout.LayoutParams(wrap, wrap))
        }
        val cards = entries.mapIndexed { index, entry ->
            val selected = entry.isCurrent(current)
            column().apply {
                id = View.generateViewId()
                tag = "watch-order-$index"
                isFocusable = true; isClickable = true
                isSelected = selected
                setPadding(dp(10), dp(7), dp(10), dp(7))
                background = StateListDrawable().apply {
                    addState(intArrayOf(android.R.attr.state_focused), surface(PANEL, 8).apply { setStroke(dp(2), INK) })
                    addState(intArrayOf(android.R.attr.state_pressed), surface(FEATURE, 8))
                    addState(intArrayOf(), surface(PANEL, 8).apply { if (selected) setStroke(dp(1), ACCENT) })
                }
                val caption = "${index + 1}. ${entry.ref.name}"
                contentDescription = listOf(caption, entry.description,
                    if (selected) getString(R.string.watch_order_current) else "").filter(String::isNotBlank).joinToString(" · ")
                addView(label("${index + 1}. ${cardNames[index]}", if (isTablet) 13f else 12f).apply {
                    setPadding(0, 0, 0, 0)
                    setTypeface(typeface, Typeface.BOLD)
                    setTextColor(if (selected) ACCENT else INK)
                    maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END
                }, LinearLayout.LayoutParams(fill, 0, 1f))
                addView(label(entry.description, if (isTablet) 11f else 9f).apply {
                    setPadding(0, dp(2), 0, 0); setTextColor(MUTED)
                    maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
                })
                if (selected) addView(label(getString(R.string.watch_order_current), if (isTablet) 10f else 8f).apply {
                    setPadding(dp(5), dp(1), dp(5), dp(1))
                    setTextColor(ON_ACCENT); setTypeface(typeface, Typeface.BOLD)
                    background = surface(ACCENT, 5)
                }, LinearLayout.LayoutParams(wrap, wrap).apply { topMargin = dp(3) })
                setOnClickListener { if (!selected) openTitle(entry.ref) }
                if (isTablet) setOnLongClickListener { describe(index); true }
                setOnFocusChangeListener { _, focused -> if (focused) describe(index) }
            }.also { row.addView(it, LinearLayout.LayoutParams(dp(if (isTablet) 144 else 135), dp(if (isTablet) 80 else 76)).apply {
                if (index > 0) marginStart = dp(6)
            }) }
        }
        cards.forEachIndexed { index, card ->
            card.nextFocusLeftId = cards[(index - 1).coerceAtLeast(0)].id
            card.nextFocusRightId = cards[(index + 1).coerceAtMost(cards.lastIndex)].id
        }
        content.append(scroll, 4)
        content.append(fullName, 2)
        describe(currentIndex.takeIf { it >= 0 } ?: 0)
        if (currentIndex >= 0) scroll.post {
            // Reveal the current part without stealing focus from the user's controls.
            scroll.scrollTo((cards[currentIndex].right - scroll.width + dp(24)).coerceAtLeast(0), 0)
        }
    }

    fun close() { worker.shutdownNow() }
}
