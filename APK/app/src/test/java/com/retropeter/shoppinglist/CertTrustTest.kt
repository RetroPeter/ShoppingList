package com.retropeter.shoppinglist

import kotlinx.coroutines.runBlocking
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.BeforeClass
import org.junit.Test
import java.io.File
import java.net.InetAddress
import java.security.KeyStore
import java.security.cert.X509Certificate
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLServerSocket
import kotlin.concurrent.thread
import kotlin.io.path.createTempDirectory

/**
 * Real TLS against a local server with a self-signed certificate for
 * `localhost`, reached as 127.0.0.1 - so a pinned certificate must pass
 * both the trust and the hostname check.
 */
class CertTrustTest {

    companion object {
        private const val PASSWORD = "changeit"
        private lateinit var server: SSLServerSocket
        private lateinit var fingerprint: String
        private lateinit var endpoint: String
        private lateinit var url: String

        @BeforeClass
        @JvmStatic
        fun startServer() {
            val dir = createTempDirectory("certtrust").toFile()
            val store = File(dir, "server.p12")
            val keytool = File(System.getProperty("java.home"), "bin/keytool").path
            val process = ProcessBuilder(
                keytool, "-genkeypair", "-alias", "server", "-keyalg", "EC", "-groupname", "secp256r1",
                "-dname", "CN=localhost", "-ext", "SAN=dns:localhost", "-validity", "30",
                "-storetype", "PKCS12", "-keystore", store.path,
                "-storepass", PASSWORD, "-keypass", PASSWORD,
            ).redirectErrorStream(true).start()
            check(process.waitFor() == 0) { process.inputStream.bufferedReader().readText() }

            val keys = KeyStore.getInstance("PKCS12").apply { store.inputStream().use { load(it, PASSWORD.toCharArray()) } }
            fingerprint = CertTrust.fingerprint(keys.getCertificate("server") as X509Certificate)
            val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
                .apply { init(keys, PASSWORD.toCharArray()) }
            val context = SSLContext.getInstance("TLS").apply { init(kmf.keyManagers, null, null) }
            server = context.serverSocketFactory
                .createServerSocket(0, 10, InetAddress.getLoopbackAddress()) as SSLServerSocket
            endpoint = "127.0.0.1:${server.localPort}"
            url = "https://$endpoint"
            thread(isDaemon = true) { serve() }
        }

        private fun serve() {
            while (!server.isClosed) {
                val socket = try {
                    server.accept()
                } catch (e: Exception) {
                    return
                }
                thread(isDaemon = true) {
                    try {
                        socket.use {
                            val reader = it.getInputStream().bufferedReader()
                            while (reader.readLine().orEmpty().isNotEmpty()) Unit
                            val body = """{"version":"test"}"""
                            it.getOutputStream().write(
                                ("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\n" +
                                    "Content-Length: ${body.length}\r\nConnection: close\r\n\r\n$body").toByteArray(),
                            )
                        }
                    } catch (e: Exception) {
                        // Rejected handshakes end here.
                    }
                }
            }
        }

        @AfterClass
        @JvmStatic
        fun stopServer() {
            server.close()
            CertTrust.pins = { null }
        }
    }

    private fun infoError(): AppError {
        try {
            runBlocking { withClient(url, null) { it.info() } }
        } catch (e: Exception) {
            return e.toAppError()
        }
        fail("request succeeded")
        throw AssertionError()
    }

    @Test
    fun unknownCertificateIsReportedWithItsFingerprint() {
        CertTrust.pins = { null }
        val error = infoError()
        assertTrue(error.toString(), error is AppError.UntrustedCertificate)
        val cert = (error as AppError.UntrustedCertificate).cert
        assertEquals(endpoint, cert.endpoint)
        assertEquals(fingerprint, cert.fingerprint)
        assertEquals("CN=localhost", cert.subject)
        assertNull(cert.previous)
    }

    @Test
    fun pinnedCertificateIsAcceptedDespiteTheHostname() {
        CertTrust.pins = { if (it == endpoint) fingerprint else null }
        val info = runBlocking { withClient(url, null) { it.info() } }
        assertEquals("test", info.version)
    }

    @Test
    fun changedCertificateNamesThePreviousPin() {
        CertTrust.pins = { if (it == endpoint) "AA:BB" else null }
        val cert = (infoError() as AppError.UntrustedCertificate).cert
        assertEquals("AA:BB", cert.previous)
        assertEquals(fingerprint, cert.fingerprint)
    }

    @Test
    fun pinOfAnotherEndpointDoesNotApply() {
        CertTrust.pins = { if (it == "127.0.0.1:1") fingerprint else null }
        assertTrue(infoError() is AppError.UntrustedCertificate)
    }

    @Test
    fun fingerprintFormat() {
        assertTrue(fingerprint, Regex("([0-9A-F]{2}:){31}[0-9A-F]{2}").matches(fingerprint))
    }
}
