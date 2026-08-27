package io.ecsweb.core.http

import io.ecsweb.core.ecs.SystemPipeline
import io.netty.handler.ssl.util.SelfSignedCertificate
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.X509TrustManager
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/**
 * Requires -Djdk.internal.httpclient.disableHostnameVerification=true (set in
 * core/build.gradle.kts for the test JVM): the throwaway cert's name doesn't
 * match 127.0.0.1, and java.net.http has no per-connection verifier hook.
 */
internal class Http2E2ETest {

    @Test
    fun `alpn negotiates http2 and serves through the same pipeline`() {
        @Suppress("DEPRECATION")
        val cert = SelfSignedCertificate()
        val pipeline = SystemPipeline().apply { register(EchoSystem()) }
        val server = HttpServer(
            pipeline,
            tls = TlsConfig(cert.certificate().toPath(), cert.privateKey().toPath(), http2 = true),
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

            val client = HttpClient.newBuilder()
                .sslContext(trustAllContext())
                .version(HttpClient.Version.HTTP_2)
                .build()
            val response = client.send(
                HttpRequest.newBuilder(URI("https://127.0.0.1:$port/greet?name=h2")).GET().build(),
                HttpResponse.BodyHandlers.ofString(),
            )

            assertEquals(HttpClient.Version.HTTP_2, response.version(), "ALPN must have picked h2")
            assertEquals(200, response.statusCode())
            assertEquals("Hello, h2!\n", response.body())
            assertNotNull(response.headers().firstValue("x-request-id").orElse(null))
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
