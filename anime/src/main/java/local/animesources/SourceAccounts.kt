package local.animesources

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.webkit.CookieManager
import org.json.JSONObject
import org.jsoup.Connection
import org.jsoup.Jsoup
import java.net.URI
import java.net.URLDecoder
import java.io.IOException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal object SourceAccounts {
    private const val KEY = "source-accounts"
    private lateinit var state: android.content.SharedPreferences
    fun initialize(context: Context) {
        state = context.getSharedPreferences(KEY, Context.MODE_PRIVATE)
        val supported = AnimeSource.entries.map { it.name }.toSet()
        val obsolete = state.all.keys.filter { it !in supported }
        if (obsolete.isNotEmpty()) state.edit().apply { obsolete.forEach(::remove) }.apply()
    }
    fun root(source: AnimeSource) = when (source) {
        AnimeSource.YummyAnime -> "https://old.yummyani.me/"
        else -> error("Use AnimeLIB OAuth")
    }

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(KEY, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(KEY, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }

    @Synchronized private fun read(source: AnimeSource): JSONObject = runCatching {
        val parts = state.getString(source.name, "").orEmpty().split(':', limit = 2)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, Base64.decode(parts[0], Base64.NO_WRAP)))
        JSONObject(String(cipher.doFinal(Base64.decode(parts[1], Base64.NO_WRAP)), Charsets.UTF_8))
    }.getOrElse { JSONObject() }

    @Synchronized private fun save(source: AnimeSource, data: JSONObject) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        val encrypted = cipher.doFinal(data.toString().toByteArray(Charsets.UTF_8))
        check(state.edit().putString(source.name, Base64.encodeToString(cipher.iv, Base64.NO_WRAP) + ":" +
            Base64.encodeToString(encrypted, Base64.NO_WRAP)).commit())
    }

    fun signedIn(source: AnimeSource) = read(source).optBoolean("verified")
    fun name(source: AnimeSource) = read(source).optString("name").takeIf { value -> value.any(Char::isLetter) } ?: source.label
    fun needsLogin(source: AnimeSource) = read(source).optBoolean("expired")

    private fun requireLogin(source: AnimeSource): Boolean {
        val data = read(source)
        if (!data.optBoolean("expired")) save(source, data.put("verified", false).put("expired", true))
        return false
    }

    fun attach(request: Connection, source: AnimeSource, url: String): Connection {
        val uri = URI(url)
        if (source == AnimeSource.YummyAnime && uri.host == "api.yani.tv" && uri.scheme == "https") {
            read(source).optString("token").takeIf(String::isNotBlank)?.let { request.header("Authorization", "Bearer $it") }
        } else if (source != AnimeSource.AnimeLib && source.allows(uri)) {
            val cookies = CookieManager.getInstance().getCookie(url).orEmpty().ifBlank {
                if (uri.host == URI(root(source)).host) read(source).optString("cookie") else ""
            }
            if (cookies.isNotBlank()) request.header("Cookie", cookies)
        }
        return request
    }

    fun capture(source: AnimeSource): Boolean {
        val cookie = CookieManager.getInstance().getCookie(root(source)).orEmpty()
        if (cookie.isBlank()) return false
        val candidate = read(source).put("cookie", cookie)
        val token = cookie.split(';').firstOrNull { it.trim().startsWith("yummy_token=") }
            ?.substringAfter('=')?.trim()?.let { URLDecoder.decode(it, "UTF-8") }.orEmpty()
        if (token.isBlank()) return false
        return verifyYummy(candidate.put("token", token).put("renewedAt", System.currentTimeMillis()))
    }

    private fun verifyYummy(candidate: JSONObject): Boolean {
        val response = Jsoup.connect("https://api.yani.tv/profile").header("Authorization", "Bearer ${candidate.optString("token")}")
            .ignoreContentType(true).ignoreHttpErrors(true).followRedirects(false).timeout(12_000).execute()
        if (response.statusCode() == 401) return requireLogin(AnimeSource.YummyAnime)
        if (response.statusCode() != 200) throw IOException("YummyAnime profile HTTP ${response.statusCode()}")
        val data = JSONObject(response.body()).optJSONObject("response") ?: throw IOException("YummyAnime profile missing")
        if (data.optLong("id", data.optLong("user_id")) <= 0 && data.optString("login").isBlank() && data.optString("nickname").isBlank())
            throw IOException("YummyAnime profile not recognized")
        save(AnimeSource.YummyAnime, candidate.put("verified", true).put("expired", false)
            .put("name", data.optString("nickname").ifBlank { data.optString("login") }.ifBlank { AnimeSource.YummyAnime.label }))
        return true
    }

    @Synchronized fun verifySession(source: AnimeSource): Boolean {
        if (source == AnimeSource.YummyAnime && read(source).optString("token").isNotBlank()) {
            if (!renewYummy()) return false
            return verifyYummy(read(source))
        }
        return capture(source)
    }

    @Synchronized private fun renewYummy(): Boolean {
        val data = read(AnimeSource.YummyAnime)
        val token = data.optString("token").takeIf(String::isNotBlank) ?: return false
        val response = Jsoup.connect("https://api.yani.tv/profile/token").header("Authorization", "Bearer $token")
            .ignoreContentType(true).ignoreHttpErrors(true).followRedirects(false).timeout(10_000).execute()
        if (response.statusCode() == 401) return requireLogin(AnimeSource.YummyAnime)
        if (response.statusCode() != 200) throw IOException("YummyAnime renewal HTTP ${response.statusCode()}")
        val renewed = JSONObject(response.body()).optJSONObject("response")?.optString("token").orEmpty()
        if (renewed.isBlank()) throw IOException("YummyAnime renewed token missing")
        save(AnimeSource.YummyAnime, data.put("token", renewed).put("renewedAt", System.currentTimeMillis()))
        CookieManager.getInstance().setCookie(root(AnimeSource.YummyAnime), "yummy_token=$renewed; Path=/; Secure")
        CookieManager.getInstance().flush()
        return true
    }

    fun execute(request: Connection, source: AnimeSource, url: String): Connection.Response {
        val yummyApi = source == AnimeSource.YummyAnime && URI(url).host == "api.yani.tv"
        if (yummyApi && signedIn(source) && System.currentTimeMillis() - read(source).optLong("renewedAt") > 3 * 24 * 60 * 60_000L) {
            runCatching { renewYummy() }
        }
        // Inspect 401 so the site can renew a session before the request is repeated.
        var response = attach(request.ignoreHttpErrors(true), source, url).execute()
        if (response.statusCode() == 401 && yummyApi && runCatching { renewYummy() }.getOrDefault(false)) {
            response = attach(request, source, url).execute()
        }
        if (source != AnimeSource.AnimeLib && source.allows(URI(url))) {
            val headers = response.headers("Set-Cookie")
            headers.forEach { CookieManager.getInstance().setCookie(url, it) }
            if (headers.isNotEmpty()) CookieManager.getInstance().flush()
        }
        if (response.statusCode() >= 400) throw org.jsoup.HttpStatusException("Source request failed", response.statusCode(), url)
        return response
    }

}
