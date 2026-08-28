package io.ecsweb.core.http

import io.ecsweb.core.ecs.ExecutionPhase
import io.ecsweb.core.ecs.System
import io.ecsweb.core.ecs.SystemContext
import io.ecsweb.core.ecs.SystemPipeline
import java.net.HttpURLConnection
import java.net.URI
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.test.fail
import kotlinx.coroutines.delay

private class SlowEchoSystem(private val delayMillis: Long) : System {
    override val phase = ExecutionPhase.RESPONSE
    override val priority = 0

    override suspend fun execute(context: SystemContext) {
        delay(delayMillis)
        for (entity in context.entities) {
            val request = context.world.get<HttpRequestComponent>(entity) ?: continue
            val name = request.queryParam("name") ?: "World"
            context.commands.attach(entity, HttpResponseComponent(body = "Hello, $name!\n"))
        }
    }
}

internal class HttpServerE2ETest {

    private fun readSseTicks(port: Int, wanted: Int): Int =
        java.net.Socket("127.0.0.1", port).use { socket ->
            socket.getOutputStream().write(
                "GET /events HTTP/1.1\r\nHost: x\r\nAccept: text/event-stream\r\n\r\n".toByteArray(),
            )
            val reader = socket.getInputStream().bufferedReader()
            var dataLines = 0
            while (dataLines < wanted) {
                val line = reader.readLine() ?: break
                if (line.contains("data: tick")) dataLines++
            }
            dataLines
        }

    @Test
    fun `close drains an in-flight request instead of killing it`() {
        val pipeline = SystemPipeline()
        pipeline.register(SlowEchoSystem(delayMillis = 400))
        val server = HttpServer(pipeline)
        val serverThread = thread(isDaemon = true) { server.start(0) }

        var port: Int? = null
        repeat(100) {
            port = server.port
            if (port != null) return@repeat
            Thread.sleep(50)
        }
        assertNotNull(port, "server did not bind within 5s")

        var body: String? = null
        val client = thread {
            val connection = URI("http://127.0.0.1:$port/greet?name=drain").toURL()
                .openConnection() as HttpURLConnection
            connection.readTimeout = 5_000
            body = connection.inputStream.readBytes().decodeToString()
        }
        Thread.sleep(150) // let the request reach the slow system
        server.close()    // must drain, not cancel
        client.join(5_000)
        serverThread.join(5_000)

        assertEquals("Hello, drain!\n", body, "in-flight request must complete during drain")
    }

    @Test
    fun `streams a static file over a real socket (zero-copy path)`() {
        val root = java.nio.file.Files.createTempDirectory("e2e-static")
        val payload = "x".repeat(100_000) // big enough to exercise real streaming
        root.resolve("big.txt").toFile().writeText(payload)

        val pipeline = SystemPipeline().apply {
            register(
                io.ecsweb.core.http.routing.RouterSystem(
                    io.ecsweb.core.http.routing.routes {
                        get("/static/*") { io.ecsweb.core.http.files.StaticFileRequest(it.remainingPath) }
                    },
                ),
            )
            register(io.ecsweb.core.http.files.StaticFileSystem(root))
            register(io.ecsweb.core.http.ErrorRenderingSystem())
        }
        val server = HttpServer(pipeline)
        val serverThread = thread(isDaemon = true) { server.start(0) }

        try {
            var port: Int? = null
            repeat(100) {
                port = server.port
                if (port != null) return@repeat
                Thread.sleep(50)
            }
            assertNotNull(port)

            val connection = URI("http://127.0.0.1:$port/static/big.txt").toURL()
                .openConnection() as HttpURLConnection
            connection.readTimeout = 5_000

            assertEquals(200, connection.responseCode)
            assertEquals("text/plain; charset=utf-8", connection.contentType)
            assertEquals(payload, connection.inputStream.readBytes().decodeToString())
        } finally {
            server.close()
            serverThread.join(5_000)
            root.toFile().deleteRecursively()
        }
    }

    @Test
    fun `client disconnect cancels the sse producer flow`() {
        val producerCancelled = java.util.concurrent.CountDownLatch(1)
        val sseSystem = object : System {
            override val phase = ExecutionPhase.RESPONSE
            override val priority = 0
            override suspend fun execute(context: SystemContext) {
                context.entities.forEach { entity ->
                    context.commands.attach(
                        entity,
                        io.ecsweb.core.http.sse.sseResponse(
                            kotlinx.coroutines.flow.flow {
                                try {
                                    var n = 0
                                    while (true) {
                                        emit(io.ecsweb.core.http.sse.SseEvent(data = "tick ${n++}"))
                                        delay(50)
                                    }
                                } finally {
                                    producerCancelled.countDown() // must fire on disconnect
                                }
                            },
                        ),
                    )
                }
            }
        }
        val pipeline = SystemPipeline().apply { register(sseSystem) }
        val server = HttpServer(pipeline)
        val serverThread = thread(isDaemon = true) { server.start(0) }

        try {
            var port: Int? = null
            repeat(100) {
                port = server.port
                if (port != null) return@repeat
                Thread.sleep(50)
            }
            assertNotNull(port)

            val dataLines = readSseTicks(port!!, wanted = 2) // socket closes on return — the disconnect
            assertEquals(2, dataLines, "the stream must actually stream")

            assertTrue(
                producerCancelled.await(5, java.util.concurrent.TimeUnit.SECONDS),
                "socket close must cancel the producer flow (ADR 0048)",
            )
        } finally {
            server.close()
            serverThread.join(5_000)
        }
    }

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
