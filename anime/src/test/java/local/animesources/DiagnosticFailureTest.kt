package local.animesources

import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLHandshakeException

class DiagnosticFailureTest {
    @Test fun identifiesNetworkCausesThroughWrappers() {
        assertTrue(diagnosticFailure(IOException("outer", UnknownHostException("private-host"))).contains("reason=dns"))
        assertTrue(diagnosticFailure(SocketTimeoutException("secret URL")).contains("reason=timeout"))
        assertTrue(diagnosticFailure(SSLHandshakeException("private certificate details")).contains("reason=tls"))
        assertTrue(diagnosticFailure(HttpResponseFailure(403, true)).contains("reason=ip_restricted http=403"))
    }

    @Test fun neverIncludesCredentialMessagesOrSignedUrlsEvenInNestedErrors() {
        val privateData = "https://private.test/video?token=secret-value Cookie=session-secret Bearer=private-key response-body-secret"
        val error = IOException(privateData, IOException("Response code: 403 $privateData"))
        val output = diagnosticFailure(error)
        assertTrue(output.contains("http=403"))
        listOf("https", "private.test", "secret-value", "session-secret", "private-key", "response-body-secret").forEach {
            assertFalse(it, output.contains(it))
        }
        assertEquals("unknown", diagnosticLabel(privateData))
        assertTrue(diagnosticFingerprint(privateData).matches(Regex("[a-f0-9]{12}")))
        assertEquals(diagnosticFingerprint(privateData), diagnosticFingerprint(privateData))
    }

    @Test fun safelyBoundsCauseCycles() {
        val a = IOException("first")
        val b = IOException("second", a)
        a.initCause(b)
        val output = diagnosticFailure(a)
        assertTrue(output.length < 1500)
        assertTrue(output.contains("causes=IOException,IOException"))
    }
}
