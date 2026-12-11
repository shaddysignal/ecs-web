package io.ecsweb.core.http

import io.ecsweb.core.ecs.SystemPipeline
import io.ecsweb.core.http.files.StaticFileRequest
import io.ecsweb.core.http.files.StaticFileSystem
import io.ecsweb.core.http.routing.RouterSystem
import io.ecsweb.core.http.routing.routes
import io.netty.handler.ssl.util.SelfSignedCertificate
import java.net.URI
import java.security.cert.X509Certificate
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.X509TrustManager
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals

internal class HttpsServerE2ETest {

    @Test
    fun `streams a static file over tls (chunked path)`() = streamsStaticFileOverTls(http2 = true)

    // Regression: with ALPN off the handler stack is installed directly, and
    // must still take the chunked path — SslHandler cannot encrypt a FileRegion.
    @Test
    fun `streams a static file over tls with http2 disabled`() = streamsStaticFileOverTls(http2 = false)

    private fun streamsStaticFileOverTls(http2: Boolean) {
        @Suppress("DEPRECATION")
        val cert = SelfSignedCertificate()
        val root = java.nio.file.Files.createTempDirectory("tls-static")
        val payload = "y".repeat(100_000)
        root.resolve("big.txt").toFile().writeText(payload)

        val pipeline = SystemPipeline().apply {
            register(
                RouterSystem(
                    routes {
                        get("/static/*") { StaticFileRequest(it.remainingPath) }
                    },
                ),
            )
            register(StaticFileSystem(root))
            register(ErrorRenderingSystem())
        }
        val server = HttpServer(
            pipeline,
            tls = TlsConfig(cert.certificate().toPath(), cert.privateKey().toPath(), http2 = http2),
        )
        val serverThread = thread(isDaemon = true) { server.start(0) }

        try {
            val port = server.awaitPort()

            val connection = URI("https://127.0.0.1:$port/static/big.txt").toURL()
                .openConnection() as HttpsURLConnection
            connection.sslSocketFactory = trustAllContext().socketFactory
            connection.setHostnameVerifier { _, _ -> true }
            connection.readTimeout = 5_000

            assertEquals(200, connection.responseCode)
            assertEquals(payload, connection.inputStream.readBytes().decodeToString())
        } finally {
            server.close()
            serverThread.join(5_000)
            cert.delete()
            root.toFile().deleteRecursively()
        }
    }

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
            val port = server.awaitPort()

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
