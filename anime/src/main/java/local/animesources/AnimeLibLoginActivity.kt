package local.animesources

import android.app.Activity
import android.net.Uri
import android.os.Bundle
import android.util.Base64
import android.view.View
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.LinearLayout
import android.widget.TextView
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.Executors

/** The website is used only for the account challenge; playback stays native. */
class AnimeLibLoginActivity : Activity() {
    private lateinit var web: WebView
    private lateinit var status: TextView
    private val worker = Executors.newSingleThreadExecutor()
    private var exchanging = false
    private lateinit var verifier: String
    private lateinit var nonce: String

    @Suppress("SetJavaScriptEnabled")
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        verifier = state?.getString("verifier") ?: random()
        nonce = state?.getString("nonce") ?: random()
        val root = column().apply { setBackgroundColor(SCREEN); fitsSystemWindows = true }
        status = label(getString(R.string.account_login_help), 14f)
        root.append(status)
        web = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.setSupportMultipleWindows(false)
            CookieManager.getInstance().setAcceptCookie(true)
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean = route(request.url)
                override fun onPageStarted(view: WebView, url: String, favicon: android.graphics.Bitmap?) {
                    if (Uri.parse(url).let { it.host == "animelib.org" && it.path == "/ru/front/auth/oauth/callback" }) route(Uri.parse(url))
                }
                override fun onPageFinished(view: WebView, url: String) { CookieManager.getInstance().flush() }
            }
        }
        if (BuildConfig.DEBUG) WebView.setWebContentsDebuggingEnabled(true)
        root.addView(web, LinearLayout.LayoutParams(fill, 0, 1f))
        setContentView(root)
        val challenge = Base64.encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray()),
            Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        val url = Uri.parse("https://auth.hentaicdn.org/auth/oauth/authorize").buildUpon()
            .appendQueryParameter("scope", "").appendQueryParameter("client_id", "1")
            .appendQueryParameter("response_type", "code").appendQueryParameter("redirect_uri", AnimeLibAccount.CALLBACK)
            .appendQueryParameter("state", nonce).appendQueryParameter("code_challenge", challenge)
            .appendQueryParameter("code_challenge_method", "S256").appendQueryParameter("prompt", "consent")
            .appendQueryParameter("iframe", "false").build().toString()
        if (state == null || web.restoreState(state) == null) web.loadUrl(url)
    }

    private fun route(uri: Uri): Boolean {
        if (uri.scheme != "https" || uri.host !in setOf("auth.hentaicdn.org", "animelib.org")) return true
        if (uri.host != "animelib.org" || uri.path != "/ru/front/auth/oauth/callback") return false
        if (exchanging) return true
        val code = uri.getQueryParameter("code")
        if (uri.getQueryParameter("state") != nonce || code.isNullOrBlank()) {
            status.setText(R.string.account_login_failed)
            return true
        }
        exchanging = true
        web.stopLoading()
        web.visibility = View.GONE
        status.setText(R.string.account_connecting)
        worker.execute {
            val result = runCatching { AnimeLibAccount.exchange(code, verifier) }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (result.isSuccess) {
                    EpisodeIndex.clear()
                    status.text = getString(R.string.account_connected, AnimeLibAccount.name())
                    finish()
                } else status.setText(R.string.account_login_failed)
            }
        }
        return true
    }

    private fun random(): String = ByteArray(48).also(SecureRandom()::nextBytes).let {
        Base64.encodeToString(it, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("verifier", verifier)
        outState.putString("nonce", nonce)
        web.saveState(outState)
    }

    override fun onDestroy() { web.destroy(); worker.shutdownNow(); super.onDestroy() }
}
