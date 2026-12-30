package local.animesources

import android.content.Context
import android.graphics.Typeface
import android.view.View
import android.widget.LinearLayout

/** Informational tiles never take focus away from the remote's actions. */
internal class TitleFactsPanel(private val context: Context) {
    val content = context.column().apply { visibility = View.GONE }

    fun show(facts: TitleFacts) = with(context) {
        content.removeAllViews()
        content.visibility = View.VISIBLE
        val compact = isTabletWide
        fun tile(caption: String, value: String, score: Boolean = false) = column().apply {
            background = surface(PANEL, 8)
            setPadding(dp(10), dp(6), dp(10), dp(6))
            append(label(caption, 9f).apply { setTextColor(MUTED); setPadding(0, 0, 0, dp(3)) })
            append(label(value, 13f).apply {
                setTextColor(if (score) ACCENT else INK)
                setTypeface(typeface, Typeface.BOLD); setPadding(0, 0, 0, 0)
            })
        }
        val factsRow = listOf("Год выхода" to facts.year, "Статус" to facts.status, "Серии" to facts.count)
        if (compact) factsRow.forEach { (caption, value) -> content.append(tile(caption, value), 4) }
        else content.append(LinearLayout(this).apply {
            factsRow.forEachIndexed { index, (caption, value) ->
                addView(tile(caption, value), LinearLayout.LayoutParams(0, wrap, 1f).apply { if (index > 0) marginStart = dp(8) })
            }
        }, 6)
        if (facts.genres.isNotBlank()) {
            content.append(label("ЖАНРЫ", 9f).apply { setTextColor(MUTED) }, 6)
            content.append(label(facts.genres.removePrefix("Жанры: "), 11f).apply { setPadding(0, 0, 0, dp(4)) })
        }
        facts.scores.chunked(if (compact) 2 else 5).forEach { scores ->
            content.append(LinearLayout(this).apply {
                scores.forEachIndexed { index, (name, score) ->
                    addView(tile(name, "★ $score", true), LinearLayout.LayoutParams(0, wrap, 1f).apply { if (index > 0) marginStart = dp(8) })
                }
            }, 6)
        }
    }
}
