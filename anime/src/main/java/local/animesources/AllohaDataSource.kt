package local.animesources

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.net.URI
import javax.net.ssl.HttpsURLConnection

/** Auth headers are scoped to this stream's CDN, including every redirect. */
@OptIn(UnstableApi::class)
internal class AllohaDataSource(private val session: String) : BaseDataSource(true) {
    private var connection: HttpsURLConnection? = null
    private var input: InputStream? = null
    private var current: Uri? = null
    private var remaining = C.LENGTH_UNSET.toLong()
    private var started = false

    override fun open(dataSpec: DataSpec): Long {
        require(dataSpec.httpMethod == DataSpec.HTTP_METHOD_GET)
        transferInitializing(dataSpec)
        try {
            var target = URI(dataSpec.uri.toString())
            for (redirect in 0..4) {
                if (!AllohaProtocol.acceptsCdn(target)) throw IOException("Unexpected Alloha CDN host")
                val request = target.toURL().openConnection() as HttpsURLConnection
                connection = request
                request.instanceFollowRedirects = false
                request.connectTimeout = 10_000
                request.readTimeout = 15_000
                request.setRequestProperty("Accept-Encoding", "identity")
                request.setRequestProperty("Accept", "*/*")
                AllohaPlayback.access(session).headers.forEach(request::setRequestProperty)
                if (dataSpec.position != 0L || dataSpec.length != C.LENGTH_UNSET.toLong()) {
                    val end = if (dataSpec.length == C.LENGTH_UNSET.toLong()) "" else (dataSpec.position + dataSpec.length - 1).toString()
                    request.setRequestProperty("Range", "bytes=${dataSpec.position}-$end")
                }
                val code = request.responseCode
                if (code in listOf(301, 302, 303, 307, 308)) {
                    val location = request.getHeaderField("Location") ?: throw IOException("Alloha redirect missing")
                    target = target.resolve(location)
                    request.disconnect()
                    connection = null
                    continue
                }
                if (code !in 200..299) throw IOException("Alloha CDN HTTP $code")
                current = Uri.parse(target.toASCIIString())
                input = request.inputStream
                val skip = if (code == 200) dataSpec.position else 0L
                remaining = if (dataSpec.length != C.LENGTH_UNSET.toLong()) dataSpec.length
                    else request.contentLengthLong.takeIf { it >= 0 }?.let { (it - skip).coerceAtLeast(0) } ?: C.LENGTH_UNSET.toLong()
                started = true
                transferStarted(dataSpec)
                var toSkip = skip
                val buffer = ByteArray(8192)
                while (toSkip > 0) {
                    val n = input!!.read(buffer, 0, minOf(toSkip, buffer.size.toLong()).toInt())
                    if (n < 0) throw EOFException("Alloha byte range unavailable")
                    toSkip -= n
                    bytesTransferred(n)
                }
                return remaining
            }
            throw IOException("Too many Alloha redirects")
        } catch (error: Exception) {
            close()
            throw if (error is IOException) error else IOException("Alloha stream request failed", error)
        }
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (remaining == 0L) return C.RESULT_END_OF_INPUT
        val size = if (remaining < 0) length else minOf(length.toLong(), remaining).toInt()
        val count = input?.read(buffer, offset, size) ?: throw IOException("Alloha stream closed")
        if (count < 0) {
            if (remaining > 0) throw EOFException("Alloha stream ended early")
            return C.RESULT_END_OF_INPUT
        }
        if (remaining >= 0) remaining -= count
        bytesTransferred(count)
        return count
    }

    override fun getUri(): Uri? = current

    override fun getResponseHeaders(): Map<String, List<String>> = connection?.headerFields?.entries
        ?.mapNotNull { (key, values) -> key?.let { it to values } }?.toMap().orEmpty()

    override fun close() {
        try { input?.close() } finally {
            input = null
            connection?.disconnect()
            connection = null
            current = null
            if (started) { started = false; transferEnded() }
        }
    }

    companion object {
        fun factory(session: String): DataSource.Factory = DataSource.Factory { AllohaDataSource(session) }
    }
}
