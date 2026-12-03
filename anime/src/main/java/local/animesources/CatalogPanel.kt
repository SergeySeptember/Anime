package local.animesources

import android.widget.LinearLayout

/** Content hosted below the shared navigation; the activity owns its lifecycle. */
internal interface CatalogPanel {
    val content: LinearLayout
    fun resume()
    fun pause() = Unit
    fun scrolled() = Unit
    fun close()
}
