package local.animesources

import java.io.IOException
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.security.cert.CertificateException
import java.security.cert.CertPathValidatorException
import javax.net.ssl.SSLException
import org.jsoup.HttpStatusException

internal class HttpResponseFailure(val status: Int, val ipRestricted: Boolean = false) : IOException("HTTP $status")

/** Exception messages can contain signed URLs, credentials and response bodies. Never serialize them. */
internal fun diagnosticFailure(error: Throwable): String {
    val seen = java.util.Collections.newSetFromMap(java.util.IdentityHashMap<Throwable, Boolean>())
    val chain = generateSequence(error) { it.cause }.takeWhile { seen.add(it) }.take(8).toList()
    val http = chain.firstNotNullOfOrNull {
        when (it) {
            is HttpResponseFailure -> it.status
            is HttpStatusException -> it.statusCode
            else -> Regex("(?:\\bHTTP\\s+|Response code:\\s*)([1-5][0-9]{2})\\b")
                .find(it.message.orEmpty().take(2048))?.groupValues?.get(1)?.toIntOrNull()
        }
    }?.takeIf { it in 100..599 }
    val reason = when {
        chain.any { it is HttpResponseFailure && it.ipRestricted } -> "ip_restricted"
        http != null -> "http"
        chain.any { it is UnknownHostException } -> "dns"
        chain.any { it is SocketTimeoutException } -> "timeout"
        chain.any { it is CertificateException || it is CertPathValidatorException } -> "tls_certificate"
        chain.any { it is SSLException } -> "tls"
        chain.any { it is ConnectException } -> "connect"
        chain.any { it is InterruptedException || it is InterruptedIOException } -> "cancelled"
        chain.any { it is org.json.JSONException } -> "parse"
        chain.any { it is IOException } -> "io"
        else -> "internal"
    }
    val types = chain.joinToString(",") { diagnosticLabel(it.javaClass.simpleName) }
    val frames = error.stackTrace.filter { it.className.startsWith("local.animesources.") }.take(4)
        .joinToString(",") { "${diagnosticLabel(it.className.substringAfterLast('.'))}.${diagnosticLabel(it.methodName)}:${it.lineNumber}" }
    return "reason=$reason" + (http?.let { " http=$it" } ?: "") + " causes=$types" + if (frames.isEmpty()) "" else " frames=$frames"
}

internal fun diagnosticLabel(value: String): String = value.takeIf { it.matches(Regex("[A-Za-z][A-Za-z0-9_$-]{0,63}")) } ?: "unknown"

internal fun diagnosticFingerprint(value: String): String = java.security.MessageDigest.getInstance("SHA-256")
    .digest(value.toByteArray(Charsets.UTF_8)).take(6).joinToString("") { "%02x".format(it) }
