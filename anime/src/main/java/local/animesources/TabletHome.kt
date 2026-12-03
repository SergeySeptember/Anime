package local.animesources

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar

internal fun Context.tabletHero(entry: CatalogEntry, posters: PosterLoader, progress: EpisodeProgress?,
    resume: () -> Unit, about: () -> Unit): View = FrameLayout(this).apply {
    background = feature(); clipToOutline = true
    val art = ImageView(context).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
    addView(art, FrameLayout.LayoutParams(dp(440), fill, Gravity.END))
    posters.show(entry, art)
    addView(View(context).apply { background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
        intArrayOf(PANEL, 0xEF1C2026.toInt(), 0x991C2026.toInt())) }, FrameLayout.LayoutParams(fill, fill))
    val row = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(14), dp(14), dp(18), dp(14)) }
    if (isTabletWide) {
        val image = ImageView(context).apply { scaleType = ImageView.ScaleType.CENTER_CROP; clipToOutline = true; background = surface(PANEL, 10) }
        row.addView(image, LinearLayout.LayoutParams(dp(138), dp(184)).apply { marginEnd = dp(22) })
        posters.show(entry, image)
    }
    row.addView(column().apply {
        append(label(getString(if (progress == null) R.string.discover else R.string.continue_watching), 14f).apply { setTextColor(MUTED) })
        append(label(entry.title.name, 26f).apply {
            setTypeface(typeface, Typeface.BOLD); maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END
        }, 4)
        if (progress != null) {
            append(label(getString(R.string.episode_at, progress.number, positionLabel(progress.positionMs)), 14f), 4)
            if (progress.durationMs > 0) append(ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
                max = 1000; this.progress = ((progress.positionMs * 1000 / progress.durationMs).coerceIn(0, 1000)).toInt()
                progressTintList = ColorStateList.valueOf(ACCENT); progressBackgroundTintList = ColorStateList.valueOf(FIELD)
                minimumHeight = dp(4)
            }, 4)
        }
        append(cinemaActions(*listOfNotNull(
            if (progress != null) cinemaButton(getString(R.string.tablet_resume), true, resume).apply { tag = "resume" } else null,
            cinemaButton(getString(R.string.about_title), progress == null, about).apply { tag = "about" }
        ).toTypedArray()), 12)
    }, LinearLayout.LayoutParams(0, wrap, 1f))
    addView(row, FrameLayout.LayoutParams(fill, wrap, Gravity.CENTER_VERTICAL))
    minimumHeight = dp(218)
}

internal fun <T> LinearLayout.tabletShelf(items: List<T>, width: Int, posters: PosterLoader, create: (T) -> View) {
    val strip = LinearLayout(context)
    items.forEach { item -> strip.addView(create(item), LinearLayout.LayoutParams(context.dp(width), wrap).apply {
        if (strip.childCount > 0) marginStart = context.dp(12)
    }) }
    append(HorizontalScrollView(context).apply {
        isHorizontalScrollBarEnabled = false; isFocusable = false
        addView(strip)
        setOnScrollChangeListener { _, _, _, _, _ -> posters.updateVisible() }
    }, 6)
}

internal fun Context.tabletRelease(entry: CatalogEntry, posters: PosterLoader, maximum: Int, open: () -> Unit) =
    LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL; setPadding(dp(8), dp(8), dp(10), dp(8))
        background = surface(PANEL, 12); isClickable = true; isFocusable = true
        contentDescription = getString(R.string.new_episode_badge, maximum) + " · " + entry.title.name
        val image = ImageView(context).apply { scaleType = ImageView.ScaleType.CENTER_CROP; background = surface(FIELD, 8); clipToOutline = true }
        addView(image, LinearLayout.LayoutParams(dp(92), dp(80)).apply { marginEnd = dp(10) })
        posters.show(entry, image)
        addView(column().apply {
            append(label(entry.title.name, 14f).apply { maxLines = 2; setTypeface(typeface, Typeface.BOLD) })
            append(label(getString(R.string.new_episode_badge, maximum), 12f).apply { setTextColor(ACCENT) }, 2)
        }, LinearLayout.LayoutParams(0, wrap, 1f))
        setOnClickListener { open() }
    }
