package local.animesources

import android.app.Application
import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONObject
import org.jsoup.Connection
import org.jsoup.Jsoup
import java.io.IOException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class AnimeSourcesApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        AppDiagnostics.initialize(this)
        AnimeLibAccount.initialize(this)
        SourceAccounts.initialize(this)
        CatalogMetadata.initialize(this)
        val library = LibraryStore.get(this)
        library.rebindUnsupported(CatalogMetadata.allReferences())
        CatalogMetadata.referencesFound = library::rebindUnsupported
        val unsupported = library.unsupportedNames()
        if (unsupported.isNotEmpty()) java.util.concurrent.Executors.newSingleThreadExecutor().also { migration ->
            migration.execute {
                try {
                    for (name in unsupported) for (source in AnimeSource.entries) {
                        val found = runCatching { SourceCatalog.load(source, name) }.getOrDefault(emptyList())
                            .filter { titleId(it.name) == titleId(name) }
                        if (found.isNotEmpty()) break
                    }
                } finally { migration.shutdown() }
            }
        }
        ReleaseMonitor.schedule(this)
        installLibrarySync(this)
    }
}

/** Only the AnimeLIB API receives this account's Bearer token. */
internal object AnimeLibAccount {
    const val API = "https://api.cdnlibs.org/api"
    const val CALLBACK = "https://animelib.org/ru/front/auth/oauth/callback"
    private const val KEY = "anime-lib-account"
    private val networkLock = Any()
    private lateinit var state: android.content.SharedPreferences
    private var cached: JSONObject? = null

    @Synchronized fun initialize(value: Context) { state = value.applicationContext.getSharedPreferences(KEY, Context.MODE_PRIVATE) }
    private fun prefs() = state

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(KEY, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(KEY, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }

    @Synchronized private fun read(): JSONObject? {
        cached?.let { return it }
        val saved = prefs().getString("session", null) ?: return null
        return runCatching {
            val parts = saved.split(':', limit = 2)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, Base64.decode(parts[0], Base64.NO_WRAP)))
            JSONObject(String(cipher.doFinal(Base64.decode(parts[1], Base64.NO_WRAP)), Charsets.UTF_8))
        }.getOrNull().also { cached = it }
    }

    @Synchronized private fun save(tokens: JSONObject) {
        require(tokens.optString("access_token").isNotBlank() && tokens.optString("refresh_token").isNotBlank())
        tokens.put("expires_at", System.currentTimeMillis() + tokens.optLong("expires_in", 3600) * 1000)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val data = cipher.doFinal(tokens.toString().toByteArray(Charsets.UTF_8))
        check(prefs().edit().putString("session", Base64.encodeToString(cipher.iv, Base64.NO_WRAP) + ":" +
            Base64.encodeToString(data, Base64.NO_WRAP)).remove("expired").commit())
        cached = tokens
    }

    @Synchronized fun signedIn() = read() != null
    @Synchronized fun name(): String = prefs().getString("display", "").orEmpty()
    @Synchronized fun needsLogin() = prefs().getBoolean("expired", false)

    fun exchange(code: String, verifier: String) = synchronized(networkLock) {
        val response = request("/auth/oauth/token").method(Connection.Method.POST).requestBody(JSONObject()
            .put("grant_type", "authorization_code").put("client_id", "1").put("redirect_uri", CALLBACK)
            .put("code_verifier", verifier).put("code", code).toString()).execute()
        if (response.statusCode() != 200) throw IOException("AnimeLIB token HTTP ${response.statusCode()}")
        save(JSONObject(response.body()))
        val user = get("/auth/me").let { it.optJSONObject("data") ?: it }
        prefs().edit().putString("display", user.optString("username").ifBlank { user.optString("name") }
            .take(120).ifBlank { "AnimeLIB" }).apply()
    }

    private fun request(path: String): Connection {
        require(path.startsWith('/') && !path.startsWith("//"))
        return Jsoup.connect(API + path).userAgent(playbackAgent()).referrer("https://animelib.org/")
            .header("Origin", "https://animelib.org").header("Site-Id", "5").header("Accept", "application/json")
            .header("Content-Type", "application/json").ignoreContentType(true).ignoreHttpErrors(true)
            .followRedirects(false).timeout(12_000).maxBodySize(2_000_000)
    }

    private fun refresh(): Boolean {
        val session = read() ?: return false
        val response = request("/auth/oauth/token").method(Connection.Method.POST).requestBody(JSONObject()
            .put("grant_type", "refresh_token").put("client_id", "1")
            .put("refresh_token", session.optString("refresh_token")).put("scope", "").toString()).execute()
        if (response.statusCode() == 200) {
            save(JSONObject(response.body()))
            return true
        }
        if (response.statusCode() in listOf(400, 401, 403)) {
            cached = null
            prefs().edit().remove("session").putBoolean("expired", true).apply()
            return false
        }
        throw IOException("AnimeLIB refresh HTTP ${response.statusCode()}")
    }

    fun verifySession(): Boolean = synchronized(networkLock) { refresh() && get("/auth/me").length() > 0 }

    fun get(path: String): JSONObject = AppDiagnostics.measure("animelib_api", source = AnimeSource.AnimeLib,
        provider = when {
            path.startsWith("/episodes/") -> "episode"
            path.startsWith("/episodes?") -> "episodes"
            path.startsWith("/anime") -> "catalog"
            path.startsWith("/constants") -> "servers"
            path.startsWith("/auth/") -> "account"
            else -> "front"
        }) { synchronized(networkLock) {
        if (read()?.optLong("expires_at")?.let { it < System.currentTimeMillis() + 60_000 } == true) refresh()
        fun fetch(): Connection.Response = request(path).apply {
            read()?.optString("access_token")?.takeIf(String::isNotBlank)?.let { header("Authorization", "Bearer $it") }
        }.execute()
        var response = fetch()
        if (response.statusCode() == 401 && read() != null && refresh()) response = fetch()
        if (response.statusCode() != 200) throw HttpResponseFailure(response.statusCode(),
            response.statusCode() == 403 && response.body().contains("ddos-guard", true) && response.body().contains("geoblocked", true))
        JSONObject(response.body())
    } }
}
