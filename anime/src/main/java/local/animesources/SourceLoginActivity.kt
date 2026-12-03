package local.animesources

import android.app.Activity
import android.net.Uri
import android.os.Bundle
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.LinearLayout
import android.widget.TextView
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

class SourceLoginActivity : Activity() {
    private lateinit var web: WebView
    private lateinit var status: TextView
    private lateinit var source: AnimeSource
    private val worker = Executors.newSingleThreadExecutor()
    private val checking = AtomicBoolean(false)

    @Suppress("SetJavaScriptEnabled")
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        source = AnimeSource.entries.firstOrNull { it.name == intent.getStringExtra("source") && it != AnimeSource.AnimeLib }
            ?: run { finish(); return }
        val root = column().apply { setBackgroundColor(SCREEN); fitsSystemWindows = true }
        root.append(action(getString(R.string.account_finish)) { verify(true) })
        status = label(getString(R.string.account_site_login, source.label), 14f)
        root.append(status)
        web = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            CookieManager.getInstance().setAcceptCookie(true)
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                    !runCatching { source.allows(java.net.URI(request.url.toString())) }.getOrDefault(false)
                override fun onPageFinished(view: WebView, url: String) {
                    CookieManager.getInstance().flush()
                    if (source == AnimeSource.YummyAnime && CookieManager.getInstance().getCookie(SourceAccounts.root(source)).orEmpty().contains("yummy_token=")) verify(false)
                    else view.evaluateJavascript("!!document.querySelector('a[href*=\"/logout\"],form[action*=\"/logout\"],a[href^=\"/profile\"]')") { result ->
                        if (result == "true") verify(false)
                    }
                }
            }
        }
        if (BuildConfig.DEBUG) WebView.setWebContentsDebuggingEnabled(true)
        root.addView(web, LinearLayout.LayoutParams(fill, 0, 1f))
        setContentView(root)
        web.loadUrl(SourceAccounts.root(source))
    }

    private fun verify(explicit: Boolean) {
        if (!checking.compareAndSet(false, true)) return
        worker.execute {
            val ok = runCatching { SourceAccounts.capture(source) }.getOrDefault(false)
            runOnUiThread {
                checking.set(false)
                if (isDestroyed || isFinishing) return@runOnUiThread
                if (ok) { EpisodeIndex.clear(); finish() }
                else if (explicit) status.setText(R.string.account_not_confirmed)
            }
        }
    }

    override fun onDestroy() { web.destroy(); worker.shutdownNow(); super.onDestroy() }
}
