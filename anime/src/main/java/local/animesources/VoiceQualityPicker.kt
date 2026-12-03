package local.animesources

import android.app.Activity
import android.app.AlertDialog
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.LinearLayout
import java.util.concurrent.Executors

internal fun Activity.pickVoiceWithQuality(
    choices: List<EpisodeOption>,
    resolve: (EpisodeOption) -> List<PublicStream>,
    cancel: () -> Unit,
    order: (List<EpisodeOption>, Map<String, Int>) -> List<EpisodeOption>,
    select: (EpisodeOption) -> Unit
): AlertDialog {
    val qualities = mutableMapOf<String, String>()
    val ranks = mutableMapOf<String, Int>()
    val ids = choices.mapIndexed { index, option -> option.key to index.toLong() }.toMap()
    var rows = order(choices, ranks)
    val workers = Executors.newFixedThreadPool(3)
    val main = Handler(Looper.getMainLooper())
    val context = this
    val adapter = object : BaseAdapter() {
        override fun getCount() = rows.size
        override fun getItem(position: Int) = rows[position]
        override fun getItemId(position: Int) = ids.getValue(rows[position].key)
        override fun hasStableIds() = true
        override fun areAllItemsEnabled() = false
        override fun isEnabled(position: Int) = rows[position].supportsNativePlayback

        override fun getView(position: Int, recycled: View?, parent: ViewGroup): View {
            val item = getItem(position)
            val source = listOf(item.ref.source.label, item.provider).filter(String::isNotBlank).joinToString(" · ")
            val quality = if (item.supportsNativePlayback) qualities[item.key]
                ?: item.files.maxByOrNull { qualityRank(it.label) }?.let { qualityLabel(it.label) }
                ?: getString(R.string.quality_checking)
            else getString(R.string.stream_not_resolved)
            return LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(42)
                setPadding(dp(16), 0, dp(16), 0)
                for ((value, weight) in listOf(item.voice to 4f, source to 3f, quality to 1.7f)) {
                    val cell = label(value, 13f).apply {
                        setSingleLine()
                        ellipsize = TextUtils.TruncateAt.END
                        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                        if (!item.supportsNativePlayback) setTextColor(MUTED)
                    }
                    addView(cell, LinearLayout.LayoutParams(0, wrap, weight))
                }
                contentDescription = getString(R.string.voice_row, item.voice, source, quality)
            }
        }
    }
    val dialog = AlertDialog.Builder(this).setTitle(R.string.audio)
        .setAdapter(adapter) { _, index -> select(rows[index]) }
        .setNegativeButton(android.R.string.cancel) { _, _ -> cancel() }
        .setOnCancelListener { cancel() }
        .create()
    val update = Runnable {
        if (dialog.isShowing) {
            val list = dialog.listView
            val selected = rows.getOrNull(list.selectedItemPosition)?.key
            val first = rows.getOrNull(list.firstVisiblePosition)?.key
            val top = list.getChildAt(0)?.top ?: 0
            rows = order(choices, ranks)
            adapter.notifyDataSetChanged()
            // Quality checks can move rows; keep the remote on the same dubbing.
            if (list.hasFocus() && selected != null) list.setSelection(rows.indexOfFirst { it.key == selected })
            else if (first != null) list.setSelectionFromTop(rows.indexOfFirst { it.key == first }, top)
        }
    }
    dialog.setOnDismissListener { main.removeCallbacksAndMessages(null); workers.shutdownNow() }
    dialog.show()
    dialog.window?.setBackgroundDrawable(surface(SCREEN, 14))
    if (isTv) dialog.window?.setLayout(minOf(resources.displayMetrics.widthPixels - dp(48), dp(830)), wrap)
    // Resolve preferred rows first, then the rest, so unknown CDN qualities also
    // participate in sorting instead of always staying below native files.
    for (option in rows.filter(EpisodeOption::supportsNativePlayback)) {
        workers.execute {
            val best = runCatching { resolve(option).maxByOrNull { qualityRank(it.label) } }.getOrNull()
            runOnUiThread {
                if (!dialog.isShowing) return@runOnUiThread
                qualities[option.key] = best?.let { qualityLabel(it.label) } ?: getString(R.string.quality_unavailable)
                ranks[option.key] = best?.let { qualityRank(it.label) } ?: -1
                main.removeCallbacks(update)
                main.postDelayed(update, 100)
            }
        }
    }
    return dialog
}
