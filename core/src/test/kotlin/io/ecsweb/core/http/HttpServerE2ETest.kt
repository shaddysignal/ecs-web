package io.ecsweb.core.http

import io.ecsweb.core.ecs.SystemPipeline
import java.net.HttpURLConnection
import java.net.URI
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.fail

internal class HttpServerE2ETest {

    @Test
    fun `serves a request end to end over a real socket`() {
        val pipeline = SystemPipeline()
        pipeline.register(EchoSystem())
        val server = HttpServer(pipeline)
        val serverThread = thread(isDaemon = true) { server.start(0) } // 0 = ephemeral port

        try {
            var port: Int? = null
            repeat(100) {
                port = server.port
                if (port != null) return@repeat
                Thread.sleep(50)
            }
            assertNotNull(port, "server did not bind within 5s")

            val connection = URI("http://127.0.0.1:$port/greet?name=e2e").toURL()
                .openConnection() as HttpURLConnection
            connection.connectTimeout = 2_000
            connection.readTimeout = 5_000

            assertEquals(200, connection.responseCode)
            assertEquals("Hello, e2e!\n", connection.inputStream.readBytes().decodeToString())
        } finally {
            server.close()
            serverThread.join(5_000)
            if (serverThread.isAlive) fail("server thread did not stop after close()")
        }
    }
}
