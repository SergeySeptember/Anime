package local.animesources

import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout

internal const val OPEN_SECTION = "openSection"

internal fun Context.cinemaNavigation(selected: Int, navigate: (Int) -> Unit) = LinearLayout(this).apply {
    gravity = Gravity.CENTER_VERTICAL
    addView(label(getString(R.string.app_name), 22f).apply {
        setTypeface(typeface, Typeface.BOLD); setPadding(0, 0, dp(28), 0)
    })
    for ((index, title) in listOf(0 to R.string.home, 1 to R.string.catalog, 2 to R.string.library, 4 to R.string.settings)) {
        addView(cinemaButton(getString(title), onClick = { navigate(index) }).apply {
            tag = index; setPadding(dp(12), 0, dp(12), 0)
            background = android.graphics.drawable.StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_focused), surface(SCREEN, 6).apply { setStroke(dp(2), ACCENT) })
                addState(intArrayOf(), android.graphics.drawable.LayerDrawable(arrayOf(surface(SCREEN, 0),
                    surface(if (index == selected) ACCENT else SCREEN, 2))).apply {
                    setLayerGravity(1, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
                    setLayerSize(1, dp(22), dp(2))
                })
            }
            setTextColor(if (index == selected) INK else MUTED)
        }, LinearLayout.LayoutParams(wrap, dp(36)).apply { marginEnd = dp(10) })
    }
}

/** Shared native artwork surface; the poster follows the existing cache and lifecycle. */
internal fun Context.cinemaHero(entry: CatalogEntry, posters: PosterLoader, eyebrow: String,
    subtitle: String, controls: View): FrameLayout = FrameLayout(this).apply {
    background = surface(0xFF152724.toInt(), 16)
    clipToOutline = true
    val wide = resources.configuration.screenWidthDp >= 600
    val image = ImageView(context).apply {
        scaleType = ImageView.ScaleType.CENTER_CROP
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    addView(image, FrameLayout.LayoutParams(if (wide) dp(540) else fill, fill, Gravity.END))
    posters.show(entry, image)
    addView(View(context).apply {
        background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
            intArrayOf(0xFF152724.toInt(), 0xF0152724.toInt(), 0x40152724))
    }, FrameLayout.LayoutParams(if (wide) dp(540) else fill, fill, Gravity.END))
    val copy = column().apply {
        setPadding(dp(26), dp(18), dp(26), dp(18))
        append(label(eyebrow.uppercase(), 10f).apply { setTextColor(ACCENT); letterSpacing = 0.12f })
        append(label(entry.title.name, if (wide) 30f else 26f).apply {
            setTypeface(typeface, Typeface.BOLD)
            maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.END
        }, 12)
        if (subtitle.isNotBlank()) append(label(subtitle, 12f).apply { setTextColor(MUTED) }, 12)
        addView(controls, LinearLayout.LayoutParams(dp(if (wide) 330 else 250), wrap).apply { topMargin = dp(14) })
    }
    addView(copy, FrameLayout.LayoutParams(if (wide) dp(470) else fill, wrap, Gravity.CENTER_VERTICAL))
    minimumHeight = dp(if (wide) 215 else 260)
}
