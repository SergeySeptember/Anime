package local.animesources

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.TextUtils
import android.util.LruCache
import android.widget.ImageView
import android.widget.LinearLayout
import java.io.ByteArrayOutputStream
import java.lang.ref.WeakReference
import java.net.HttpURLConnection
import java.net.URI
import java.io.File
import java.util.concurrent.Executors

internal fun Context.catalogTile(entry: CatalogEntry, posters: PosterLoader, subtitle: String? = null, badge: String? = null, portrait: Boolean = false, imageHeightDp: Int? = null,
    open: () -> Unit) =
    column().apply {
        val inset = dp(3)
        setPadding(inset, inset, inset, inset)
        tag = entry.title.id
        background = focusBackground(SCREEN)
        isFocusable = true
        contentDescription = entry.title.name
        setOnClickListener { open() }

        val image = ImageView(context).apply {
            background = feature()
            clipToOutline = true
            scaleType = ImageView.ScaleType.CENTER_CROP
            importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        val tabletColumns = tabletGridColumns(tabletContentWidth)
        val tabletPosterHeight = ((tabletContentWidth - (tabletColumns - 1) * 16) / tabletColumns * 1.35).toInt()
        addView(image, LinearLayout.LayoutParams(fill, dp(imageHeightDp ?: if (isTablet && portrait) tabletPosterHeight else if (portrait) 235 else if (isTv) 130 else 150)))
        posters.show(entry, image)
        if (badge != null) append(label(badge, 12f).apply {
            setTextColor(ACCENT)
            importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, 2)
        append(label(entry.title.name, 13f).apply {
            ellipsize = TextUtils.TruncateAt.END
            setLines(2)
            importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, 2)
        if (!subtitle.isNullOrBlank()) append(label(subtitle, 10f).apply {
            setTextColor(MUTED)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, 0)
        contentDescription = listOfNotNull(entry.title.name, subtitle, badge).joinToString(" · ")
    }

internal fun <T> LinearLayout.cardGrid(items: List<T>, create: (T) -> android.view.View) {
    val columns = when {
        context.isTablet -> tabletGridColumns(context.tabletContentWidth)
        resources.configuration.screenWidthDp >= 900 -> 4
        resources.configuration.screenWidthDp >= 560 -> 3
        else -> 2
    }
    for (group in items.chunked(columns)) {
        val row = LinearLayout(context)
        group.forEachIndexed { index, item ->
            row.addView(create(item), LinearLayout.LayoutParams(0, wrap, 1f).apply {
                if (index > 0) marginStart = context.dp(16)
            })
        }
        repeat(columns - group.size) {
            row.addView(android.view.View(context), LinearLayout.LayoutParams(0, 0, 1f).apply { marginStart = context.dp(16) })
        }
        append(row)
    }
}

internal class PosterLoader(context: Context) {
    private val disk = File(context.cacheDir, "posters").apply { mkdirs() }
    private val workers = Executors.newFixedThreadPool(2)
    private val main = Handler(Looper.getMainLooper())
    private val cache = object : LruCache<String, Bitmap>(8 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    private val failed = LruCache<String, Long>(96)
    private val pending = mutableMapOf<String, MutableList<WeakReference<ImageView>>>()
    private data class Binding(val entry: CatalogEntry, val view: WeakReference<ImageView>)
    private val bindings = mutableListOf<Binding>()
    private val refreshVisible = Runnable {
        val iterator = bindings.iterator()
        while (iterator.hasNext()) {
            val binding = iterator.next()
            val view = binding.view.get()
            if (view == null) { iterator.remove(); continue }
            if (!view.isAttachedToWindow) continue
            if (visible(view)) {
                if (view.tag != binding.entry.title.id) loadFor(binding.entry, view)
            } else if (view.tag != null) { view.setImageDrawable(null); view.tag = null }
        }
    }
    private var closed = false

    fun show(entry: CatalogEntry, view: ImageView) {
        bindings.add(Binding(entry, WeakReference(view)))
        view.addOnLayoutChangeListener { _, l, t, r, b, oldL, oldT, oldR, oldB ->
            if (l != oldL || t != oldT || r != oldR || b != oldB) updateVisible()
        }
        updateVisible()
    }

    fun updateVisible() {
        if (closed) return
        main.removeCallbacks(refreshVisible)
        main.postDelayed(refreshVisible, 30)
    }

    private fun visible(view: ImageView) = view.isShown && view.getGlobalVisibleRect(android.graphics.Rect())

    private fun loadFor(entry: CatalogEntry, view: ImageView) {
        val id = entry.title.id
        cache.get(id)?.let {
            view.setImageBitmap(it)
            view.tag = id
            return
        }
        if ((failed.get(id) ?: 0) > SystemClock.elapsedRealtime()) return
        val existing = pending[id]
        if (existing != null) {
            if (existing.none { it.get() === view }) existing.add(WeakReference(view))
            return
        }
        pending[id] = mutableListOf(WeakReference(view))
        workers.execute {
            val image = runCatching { load(entry) }.getOrNull()
            main.post {
                val views = pending.remove(id) ?: return@post
                if (closed) return@post
                if (image == null) failed.put(id, SystemClock.elapsedRealtime() + 60_000) else {
                    cache.put(id, image)
                    views.forEach { reference -> reference.get()?.let { view ->
                        if (visible(view)) { view.setImageBitmap(image); view.tag = id }
                    } }
                }
            }
        }
    }

    private fun load(entry: CatalogEntry): Bitmap? {
        val saved = File(disk, entry.title.id + ".jpg")
        if (saved.isFile) BitmapFactory.decodeFile(saved.absolutePath)?.let { return it }
        val tried = mutableSetOf<String>()
        var urls = (entry.posters + CatalogMetadata.entry(entry.title).posters).distinct()
        repeat(4) {
            for (url in urls.filterNot(tried::contains)) {
                tried += url
                val image = runCatching { download(url) }.getOrNull() ?: continue
                runCatching { saved.outputStream().use { image.compress(Bitmap.CompressFormat.JPEG, 88, it) } }
                trimDisk()
                return image
            }
            urls = CatalogMetadata.findPosters(entry.title, tried).filterNot(tried::contains)
            if (urls.isEmpty()) return null
        }
        return null
    }

    private fun trimDisk() {
        val files = disk.listFiles()?.sortedByDescending(File::lastModified).orEmpty()
        var bytes = 0L
        files.forEach { file ->
            bytes += file.length()
            if (bytes > 32 * 1024 * 1024) file.delete()
        }
    }

    private fun download(url: String, redirects: Int = 0): Bitmap? {
        if (posterUrl(url) == null || redirects > 3) return null
        val connection = URI(url).toURL().openConnection() as HttpURLConnection
        val maximum = 2_500_000
        try {
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 5_000
            connection.readTimeout = 5_000
            connection.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 10) AppleWebKit/537.36 Chrome/120.0.0.0 Safari/537.36")
            connection.setRequestProperty("Accept", "image/webp,image/jpeg,image/png,*/*;q=0.5")
            connection.setRequestProperty("Referer", when (URI(url).host) {
                "static.yani.tv" -> "https://old.yummyani.me/"
                else -> "https://animelib.org/"
            })
            val status = connection.responseCode
            if (status in listOf(301, 302, 303, 307, 308)) {
                val location = connection.getHeaderField("Location") ?: return null
                return download(URI(url).resolve(location).toString(), redirects + 1)
            }
            if (status != 200 || connection.contentLength > maximum) return null
            val bytes = connection.inputStream.use { input ->
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    if (output.size() + count > maximum) return null
                    output.write(buffer, 0, count)
                }
                output.toByteArray()
            }
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            val size = maxOf(bounds.outWidth, bounds.outHeight)
            if (size !in 1..16_384) return null
            val options = BitmapFactory.Options()
            while (size / (options.inSampleSize.coerceAtLeast(1)) > 620) {
                options.inSampleSize = options.inSampleSize.coerceAtLeast(1) * 2
            }
            return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        } finally {
            connection.disconnect()
        }
    }

    fun close() {
        closed = true
        main.removeCallbacks(refreshVisible)
        bindings.clear()
        pending.clear()
        cache.evictAll()
        workers.shutdownNow()
    }
}
