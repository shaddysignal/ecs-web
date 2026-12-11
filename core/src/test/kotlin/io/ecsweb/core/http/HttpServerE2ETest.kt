package io.ecsweb.core.http

import io.ecsweb.core.ecs.ExecutionPhase
import io.ecsweb.core.ecs.System
import io.ecsweb.core.ecs.SystemContext
import io.ecsweb.core.ecs.SystemPipeline
import io.ecsweb.core.ecs.each
import io.ecsweb.core.http.files.StaticFileRequest
import io.ecsweb.core.http.files.StaticFileSystem
import io.ecsweb.core.http.routing.RouterSystem
import io.ecsweb.core.http.routing.routes
import io.ecsweb.core.http.sse.SseEvent
import io.ecsweb.core.http.sse.sseResponse
import kotlinx.coroutines.delay
import java.net.HttpURLConnection
import java.net.URI
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/** Answers after [delayMillis]; [reached] opens the moment a request is inside the pipeline. */
private class SlowEchoSystem(private val delayMillis: Long, private val reached: CountDownLatch) : System {
    override val phase = ExecutionPhase.RESPONSE

    override suspend fun execute(context: SystemContext) {
        reached.countDown()
        delay(delayMillis)
        context.each<HttpRequestComponent> { request ->
            attach(HttpResponseComponent(body = "Hello, ${request.queryParam("name") ?: "World"}!\n"))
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
        val reached = CountDownLatch(1)
        val pipeline = SystemPipeline()
        pipeline.register(SlowEchoSystem(delayMillis = 400, reached))
        val server = HttpServer(pipeline)
        val serverThread = thread(isDaemon = true) { server.start(0) }

        val port = server.awaitPort()

        var body: String? = null
        val client = thread {
            val connection = URI("http://127.0.0.1:$port/greet?name=drain").toURL()
                .openConnection() as HttpURLConnection
            connection.readTimeout = 5_000
            body = connection.inputStream.readBytes().decodeToString()
        }
        // Close only once the request is provably in flight. A fixed sleep
        // here raced the request on slow machines: the drain saw nothing to
        // wait for and the test failed for the wrong reason.
        assertTrue(reached.await(5, TimeUnit.SECONDS), "the request never reached the pipeline")
        server.close() // must drain, not cancel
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
                RouterSystem(
                    routes {
                        get("/static/*") { StaticFileRequest(it.remainingPath) }
                    },
                ),
            )
            register(StaticFileSystem(root))
            register(ErrorRenderingSystem())
        }
        val server = HttpServer(pipeline)
        val serverThread = thread(isDaemon = true) { server.start(0) }

        try {
            val port = server.awaitPort()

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
        val producerCancelled = CountDownLatch(1)
        val sseSystem = object : System {
            override val phase = ExecutionPhase.RESPONSE
            override suspend fun execute(context: SystemContext) {
                context.entities.forEach { entity ->
                    context.commands.attach(
                        entity,
                        sseResponse(
                            kotlinx.coroutines.flow.flow {
                                try {
                                    var n = 0
                                    while (true) {
                                        emit(SseEvent(data = "tick ${n++}"))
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
            val port = server.awaitPort()

            val dataLines = readSseTicks(port, wanted = 2) // socket closes on return — the disconnect
            assertEquals(2, dataLines, "the stream must actually stream")

            assertTrue(
                producerCancelled.await(5, TimeUnit.SECONDS),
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
            val port = server.awaitPort()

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
