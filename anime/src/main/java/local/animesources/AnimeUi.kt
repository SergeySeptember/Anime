package local.animesources

import android.app.UiModeManager
import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout

internal const val SCREEN = 0xFF101216.toInt()
internal const val PANEL = 0xFF1C2026.toInt()
internal const val FIELD = 0xFF292F37.toInt()
internal const val INK = 0xFFF4F3F0.toInt()
internal const val MUTED = 0xFFB6B9C2.toInt()
internal const val ACCENT = 0xFFE9C07B.toInt()
internal const val ON_ACCENT = 0xFF191B1E.toInt()
internal const val FEATURE = 0xFF152724.toInt()

internal val wrap = ViewGroup.LayoutParams.WRAP_CONTENT
internal val fill = ViewGroup.LayoutParams.MATCH_PARENT
internal val Context.isTv: Boolean
    get() = getSystemService(UiModeManager::class.java).currentModeType == Configuration.UI_MODE_TYPE_TELEVISION

internal fun Context.column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
internal fun Context.dp(value: Int): Int = (value * resources.displayMetrics.density + 0.5f).toInt()

internal fun Context.surface(color: Int, radius: Int = 10) = GradientDrawable().apply {
    setColor(color)
    cornerRadius = dp(radius).toFloat()
}

internal fun Context.feature() = GradientDrawable(
    GradientDrawable.Orientation.TL_BR, intArrayOf(PANEL, FEATURE, 0xFF203630.toInt())
).apply { cornerRadius = dp(14).toFloat() }

internal fun Context.focusBackground(color: Int): StateListDrawable = StateListDrawable().apply {
    addState(intArrayOf(android.R.attr.state_focused), surface(color).apply { setStroke(dp(3), ACCENT) })
    addState(intArrayOf(android.R.attr.state_pressed), surface(FEATURE))
    addState(intArrayOf(), surface(color))
}

internal fun Context.action(title: String, onClick: () -> Unit): Button = button(title, FIELD, INK, onClick)

internal fun Context.primaryAction(title: String, onClick: () -> Unit): Button = cinemaButton(title, true, onClick)

internal fun Context.cinemaButton(title: String, primary: Boolean = false, onClick: () -> Unit): Button =
    button(title, if (primary) INK else PANEL, if (primary) SCREEN else INK, onClick).apply {
        setTypeface(typeface, android.graphics.Typeface.BOLD)
        includeFontPadding = false
    }

internal fun Context.cinemaPill(title: String, selected: Boolean, onClick: () -> Unit): Button =
    cinemaButton(title, onClick = onClick).apply {
        isSelected = selected
        if (isTablet) {
            background = focusBackground(if (selected) ACCENT else PANEL)
            setTextColor(if (selected) ON_ACCENT else INK)
            return@apply
        }
        background = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), surface(PANEL, 8).apply { setStroke(dp(2), INK) })
            addState(intArrayOf(), surface(SCREEN, 8).apply { setStroke(dp(1), if (selected) ACCENT else FIELD) })
        }
        setTextColor(if (selected) ACCENT else MUTED)
    }

internal fun Context.cinemaActions(vararg controls: View) = LinearLayout(this).apply {
    gravity = Gravity.CENTER_VERTICAL
    controls.forEach { addView(it, LinearLayout.LayoutParams(wrap, wrap).apply { if (childCount > 0) marginStart = dp(10) }) }
}

private fun Context.button(title: String, color: Int, ink: Int, onClick: () -> Unit) = Button(this).apply {
    text = title
    textSize = if (isTablet) 14f else 12f
    isAllCaps = false
    minHeight = dp(if (isTablet) 48 else 36)
    stateListAnimator = null
    minWidth = 0
    maxLines = 2
    minimumHeight = dp(if (isTablet) 48 else 36)
    gravity = Gravity.CENTER
    setPadding(dp(12), dp(6), dp(12), dp(6))
    background = StateListDrawable().apply {
        addState(intArrayOf(-android.R.attr.state_enabled), surface(PANEL))
        addState(intArrayOf(android.R.attr.state_focused), surface(color).apply { setStroke(dp(2), ACCENT) })
        addState(intArrayOf(android.R.attr.state_pressed), surface(FEATURE))
        addState(intArrayOf(), surface(color))
    }
    setTextColor(ColorStateList(
        arrayOf(intArrayOf(-android.R.attr.state_enabled), intArrayOf(android.R.attr.state_focused), intArrayOf(android.R.attr.state_pressed), intArrayOf()),
        intArrayOf(0xFF777383.toInt(), ink, ink, ink)
    ))
    setOnClickListener { onClick() }
}

internal fun LinearLayout.append(view: View, gap: Int = 8) {
    val margin = if (childCount == 0) 0 else context.dp(gap)
    addView(view, LinearLayout.LayoutParams(fill, wrap).apply { topMargin = margin })
}

internal fun Context.actionRow(vararg controls: View): LinearLayout =
    LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        controls.forEach { view ->
            addView(view, LinearLayout.LayoutParams(0, wrap, 1f).apply {
                if (childCount > 0) marginStart = dp(6)
            })
        }
    }
