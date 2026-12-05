package com.retropeter.shoppinglist

import android.annotation.SuppressLint
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.internal.tls.OkHostnameVerifier
import java.io.IOException
import java.net.Socket
import java.security.KeyStore
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.concurrent.ConcurrentHashMap
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLEngine
import javax.net.ssl.SSLSession
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509ExtendedTrustManager
import javax.net.ssl.X509TrustManager

/** A certificate Android does not trust (e.g. self-signed) that a server presented. */
data class ServerCert(
    /** `host:port` of the TLS endpoint - pins are stored per endpoint. */
    val endpoint: String,
    /** SHA-256 of the DER encoding, uppercase hex with `:`. */
    val fingerprint: String,
    val subject: String,
    val issuer: String,
    /** Validity in epoch milliseconds. */
    val notBefore: Long,
    val notAfter: Long,
    /** The fingerprint trusted for [endpoint] so far: the certificate changed. */
    val previous: String?,
)

/** A request failed because the server's certificate is not trusted (yet). */
class UntrustedCertificateException(val cert: ServerCert, cause: Throwable) :
    IOException("untrusted certificate ${cert.fingerprint} for ${cert.endpoint}", cause)

/**
 * Trust on first use for self-signed servers: a certificate the system
 * trusts is always accepted; any other one only when its fingerprint is the
 * one the user pinned for that endpoint - then also without a matching
 * hostname (servers reached by IP). Never trusts everything.
 */
object CertTrust {
    /** Pinned fingerprint for `host:port`, null when none; set by the ViewModel. */
    @Volatile
    var pins: (endpoint: String) -> String? = { null }

    // Rejected certificates by endpoint: the TLS stack wraps or drops the
    // exception of the trust manager, so the interceptor picks them up here
    // with the request's own host and port.
    private val rejected = ConcurrentHashMap<String, ServerCert>()

    private val system: X509TrustManager =
        TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
            .apply { init(null as KeyStore?) }
            .trustManagers.filterIsInstance<X509TrustManager>().first()

    // Custom on purpose: delegates to the system and only adds the pins.
    @SuppressLint("CustomX509TrustManager")
    private val trustManager = object : X509ExtendedTrustManager() {
        override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String, socket: Socket) {
            val session = (socket as? SSLSocket)?.handshakeSession
            verify(chain, authType, session?.peerHost, session?.peerPort ?: -1)
        }

        override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String, engine: SSLEngine) =
            verify(chain, authType, engine.peerHost, engine.peerPort)

        override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) =
            verify(chain, authType, null, -1)

        override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String, socket: Socket) =
            system.checkClientTrusted(chain, authType)

        override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String, engine: SSLEngine) =
            system.checkClientTrusted(chain, authType)

        override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) =
            system.checkClientTrusted(chain, authType)

        override fun getAcceptedIssuers(): Array<X509Certificate> = system.acceptedIssuers
    }

    private fun verify(chain: Array<X509Certificate>, authType: String, host: String?, port: Int) {
        try {
            system.checkServerTrusted(chain, authType)
        } catch (e: CertificateException) {
            val leaf = chain.firstOrNull()
            if (host == null || port < 0 || leaf == null) throw e
            val endpoint = endpoint(host, port)
            val pinned = pins(endpoint)
            val fingerprint = fingerprint(leaf)
            if (pinned == fingerprint) return
            rejected[endpoint] = ServerCert(
                endpoint = endpoint,
                fingerprint = fingerprint,
                subject = leaf.subjectX500Principal.name,
                issuer = leaf.issuerX500Principal.name,
                notBefore = leaf.notBefore.time,
                notAfter = leaf.notAfter.time,
                previous = pinned,
            )
            throw e
        }
    }

    private val hostnameVerifier = HostnameVerifier { host: String, session: SSLSession ->
        if (OkHostnameVerifier.verify(host, session)) return@HostnameVerifier true
        // Only reached for a pinned certificate or a trusted one for another
        // host; the latter stays rejected.
        val leaf = session.peerCertificates.firstOrNull() as? X509Certificate
        leaf != null && pins(endpoint(host, session.peerPort)) == fingerprint(leaf)
    }

    private val interceptor = Interceptor { chain ->
        val url = chain.request().url
        val endpoint = endpoint(url.host, url.port)
        rejected.remove(endpoint)
        try {
            chain.proceed(chain.request())
        } catch (e: IOException) {
            val cert = rejected.remove(endpoint) ?: throw e
            throw UntrustedCertificateException(cert, e)
        }
    }

    /** TLS setup of every client of this app. */
    fun install(builder: OkHttpClient.Builder) {
        val context = SSLContext.getInstance("TLS").apply { init(null, arrayOf(trustManager), null) }
        builder
            .sslSocketFactory(context.socketFactory, trustManager)
            .hostnameVerifier(hostnameVerifier)
            .addInterceptor(interceptor)
    }

    fun endpoint(host: String, port: Int): String = "${host.lowercase()}:$port"

    fun fingerprint(cert: X509Certificate): String =
        MessageDigest.getInstance("SHA-256").digest(cert.encoded)
            .joinToString(":") { "%02X".format(it) }
}
