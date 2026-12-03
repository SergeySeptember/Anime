package local.animesources

import android.content.Context
import java.util.Locale

private val resolution = Regex("(?<![0-9])([0-9]{3,4})p", RegexOption.IGNORE_CASE)

internal fun qualityRank(label: String): Int {
    val value = label.uppercase(Locale.ROOT)
    return when {
        "4K" in value || "UHD" in value -> 2160
        "QHD" in value -> 1440
        "2K" in value -> 1200
        else -> resolution.find(value)?.groupValues?.get(1)?.toIntOrNull() ?: 0
    }
}

internal fun orderedQualities(streams: List<PublicStream>): List<PublicStream> =
    streams.sortedByDescending { qualityRank(it.label) }.distinctBy(PublicStream::url)

internal fun Context.qualityLabel(label: String): String = when {
    qualityRank(label) == 2160 -> getString(R.string.quality_4k)
    label.isBlank() -> getString(R.string.quality_auto)
    else -> label
}
