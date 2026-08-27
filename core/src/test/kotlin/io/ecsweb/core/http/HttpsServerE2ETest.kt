package io.ecsweb.core.http

import io.ecsweb.core.ecs.SystemPipeline
import io.netty.handler.ssl.util.SelfSignedCertificate
import java.net.HttpURLConnection
import java.net.URI
import java.security.cert.X509Certificate
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.X509TrustManager
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

internal class HttpsServerE2ETest {

    @Test
    fun `serves a request over tls`() {
        // Throwaway self-signed cert; the client below trusts everything —
        // both are test-only shortcuts a production setup must never take.
        @Suppress("DEPRECATION")
        val cert = SelfSignedCertificate()
        val pipeline = SystemPipeline().apply { register(EchoSystem()) }
        val server = HttpServer(
            pipeline,
            tls = TlsConfig(cert.certificate().toPath(), cert.privateKey().toPath()),
        )
        val serverThread = thread(isDaemon = true) { server.start(0) }

        try {
            var port: Int? = null
            repeat(100) {
                port = server.port
                if (port != null) return@repeat
                Thread.sleep(50)
            }
            assertNotNull(port, "server did not bind within 5s")

            val connection = URI("https://127.0.0.1:$port/greet?name=tls").toURL()
                .openConnection() as HttpsURLConnection
            connection.sslSocketFactory = trustAllContext().socketFactory
            connection.setHostnameVerifier { _, _ -> true }
            connection.connectTimeout = 2_000
            connection.readTimeout = 5_000

            assertEquals(200, connection.responseCode)
            assertEquals("Hello, tls!\n", connection.inputStream.readBytes().decodeToString())
        } finally {
            server.close()
            serverThread.join(5_000)
            cert.delete()
        }
    }

    private fun trustAllContext(): SSLContext {
        val trustAll = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) = Unit
            override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) = Unit
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }
        return SSLContext.getInstance("TLS").apply { init(null, arrayOf(trustAll), null) }
    }
}
