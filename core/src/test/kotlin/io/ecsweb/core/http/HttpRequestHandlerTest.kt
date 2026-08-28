package io.ecsweb.core.http

import io.ecsweb.core.ecs.ExecutionPhase
import io.ecsweb.core.ecs.System
import io.ecsweb.core.ecs.SystemContext
import io.ecsweb.core.ecs.SystemPipeline
import io.netty.channel.embedded.EmbeddedChannel
import io.netty.handler.codec.http.DefaultFullHttpRequest
import io.netty.handler.codec.http.FullHttpResponse
import io.netty.handler.codec.http.HttpHeaderNames
import io.netty.handler.codec.http.HttpHeaderValues
import io.netty.handler.codec.http.HttpMethod
import io.netty.handler.codec.http.HttpResponseStatus
import io.netty.handler.codec.http.HttpUtil
import io.netty.handler.codec.http.HttpVersion
import java.nio.charset.StandardCharsets
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.slf4j.MDC
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

internal class HttpRequestHandlerTest {

    // Dispatchers.Unconfined runs the coroutine inline on the test thread until
    // its first suspension; our test systems never suspend, so the response is
    // written synchronously and EmbeddedChannel can read it immediately.
    private fun channelWith(vararg systems: System): EmbeddedChannel {
        val pipeline = SystemPipeline()
        systems.forEach(pipeline::register)
        return EmbeddedChannel(
            HttpRequestHandler(CoroutineScope(Dispatchers.Unconfined), RequestProcessor(pipeline))
        )
    }

    private fun get(uri: String) = DefaultFullHttpRequest(HttpVersion.HTTP_1_1, HttpMethod.GET, uri)

    @Test
    fun `writes the pipeline's response with content-length and body`() {
        val channel = channelWith(EchoSystem())

        channel.writeInbound(get("/greet?name=Ann"))
        val response = channel.readOutbound<FullHttpResponse>()

        assertNotNull(response)
        assertEquals(HttpResponseStatus.OK, response.status())
        assertEquals("Hello, Ann!\n", response.content().toString(StandardCharsets.UTF_8))
        assertEquals(
            response.content().readableBytes().toLong(),
            HttpUtil.getContentLength(response),
        )
        response.release()
    }

    @Test
    fun `pipeline failure is mapped to a 500 and the connection survives`() {
        val channel = channelWith(object : System {
            override val phase = ExecutionPhase.BUSINESS_LOGIC
            override val priority = 0
            override suspend fun execute(context: SystemContext) = error("boom")
        })

        channel.writeInbound(get("/"))
        val response = channel.readOutbound<FullHttpResponse>()

        assertNotNull(response)
        assertEquals(HttpResponseStatus.INTERNAL_SERVER_ERROR, response.status())
        assertTrue(channel.isOpen, "a handled pipeline error must not kill the connection")
        response.release()
    }

    @Test
    fun `keep-alive connection stays open`() {
        val channel = channelWith(EchoSystem())

        channel.writeInbound(get("/")) // HTTP/1.1 default is keep-alive
        val response = channel.readOutbound<FullHttpResponse>()

        assertNotNull(response)
        assertTrue(HttpUtil.isKeepAlive(response))
        assertTrue(channel.isOpen)
        response.release()
    }

    @Test
    fun `a correlation id is generated and echoed on the response`() {
        val channel = channelWith(EchoSystem())

        channel.writeInbound(get("/"))
        val response = channel.readOutbound<FullHttpResponse>()

        assertNotNull(response)
        val echoed = response.headers()[HttpRequestHandler.REQUEST_ID_HEADER]
        assertNotNull(echoed, "response must carry ${HttpRequestHandler.REQUEST_ID_HEADER}")
        assertTrue(echoed.isNotBlank())
        response.release()
    }

    @Test
    fun `an upstream correlation id is honored, not replaced`() {
        val channel = channelWith(EchoSystem())
        val request = get("/")
        request.headers()[HttpRequestHandler.REQUEST_ID_HEADER] = "gateway-7"

        channel.writeInbound(request)
        val response = channel.readOutbound<FullHttpResponse>()

        assertNotNull(response)
        assertEquals("gateway-7", response.headers()[HttpRequestHandler.REQUEST_ID_HEADER])
        response.release()
    }

    @Test
    fun `the correlation id is visible in the MDC while systems run`() {
        var mdcSeen: String? = null
        val witness = object : System {
            override val phase = ExecutionPhase.BUSINESS_LOGIC
            override val priority = 0
            override suspend fun execute(context: SystemContext) {
                mdcSeen = MDC.get(HttpRequestHandler.MDC_REQUEST_ID_KEY)
            }
        }
        val channel = channelWith(witness, EchoSystem())
        val request = get("/")
        request.headers()[HttpRequestHandler.REQUEST_ID_HEADER] = "mdc-42"

        channel.writeInbound(request)
        channel.readOutbound<FullHttpResponse>()?.release()

        assertEquals("mdc-42", mdcSeen, "MDCContext must carry the id into pipeline execution")
    }

    @Test
    fun `component response headers reach the wire, framework headers win`() {
        val respond = object : System {
            override val phase = ExecutionPhase.RESPONSE
            override val priority = 0
            override suspend fun execute(context: SystemContext) {
                context.entities.forEach {
                    context.commands.attach(
                        it,
                        HttpResponseComponent(
                            contentType = "text/plain",
                            headers = io.ecsweb.core.http.HttpHeaders.of(
                                "Cache-Control" to "no-store",
                                "Content-Type" to "evil/override", // must lose to the contentType field
                            ),
                        ),
                    )
                }
            }
        }
        val channel = channelWith(respond)

        channel.writeInbound(get("/"))
        val response = channel.readOutbound<FullHttpResponse>()

        assertNotNull(response)
        assertEquals("no-store", response.headers()["cache-control"])
        assertEquals("text/plain", response.headers()["content-type"])
        response.release()
    }

    @Test
    fun `a binary body reaches the wire byte-for-byte`() {
        val payload = byteArrayOf(0, 1, 2, -1, 127, -128)
        val respond = object : System {
            override val phase = ExecutionPhase.RESPONSE
            override val priority = 0
            override suspend fun execute(context: SystemContext) {
                context.entities.forEach {
                    context.commands.attach(
                        it,
                        HttpResponseComponent(contentType = "application/octet-stream", body = payload),
                    )
                }
            }
        }
        val channel = channelWith(respond)

        channel.writeInbound(get("/blob"))
        val response = channel.readOutbound<FullHttpResponse>()

        assertNotNull(response)
        val wire = ByteArray(response.content().readableBytes())
        response.content().readBytes(wire)
        assertTrue(payload.contentEquals(wire), "bytes must survive untouched — no charset round-trip")
        assertEquals(payload.size.toLong(), HttpUtil.getContentLength(response))
        response.release()
    }

    @Test
    fun `a file body goes out as headers, FileRegion, and last-content when zero-copy`() {
        val file = java.nio.file.Files.createTempFile("handler-file", ".txt")
        java.nio.file.Files.writeString(file, "stream me")
        val respond = object : System {
            override val phase = ExecutionPhase.RESPONSE
            override val priority = 0
            override suspend fun execute(context: SystemContext) {
                context.entities.forEach {
                    context.commands.attach(
                        it,
                        HttpResponseComponent(
                            contentType = "text/plain",
                            body = ResponseBody.FileBody(file, java.nio.file.Files.size(file)),
                        ),
                    )
                }
            }
        }
        val pipeline = SystemPipeline().apply { register(respond) }
        val channel = EmbeddedChannel(
            HttpRequestHandler(CoroutineScope(Dispatchers.Unconfined), RequestProcessor(pipeline), zeroCopy = true)
        )

        try {
            channel.writeInbound(get("/file"))

            val head = channel.readOutbound<Any>()
            assertTrue(head is io.netty.handler.codec.http.HttpResponse, "first write must be the header frame")
            assertEquals(9, HttpUtil.getContentLength(head))
            val region = channel.readOutbound<Any>()
            assertTrue(region is io.netty.channel.FileRegion, "zero-copy must emit a FileRegion, got $region")
            assertEquals(9, region.count())
            region.release()
            val last = channel.readOutbound<Any>()
            assertTrue(last is io.netty.handler.codec.http.LastHttpContent)
        } finally {
            java.nio.file.Files.deleteIfExists(file)
        }
    }

    @Test
    fun `cookies are parsed from the wire request`() {
        var seen: Map<String, String>? = null
        val witness = object : System {
            override val phase = ExecutionPhase.BUSINESS_LOGIC
            override val priority = 0
            override suspend fun execute(context: SystemContext) {
                seen = context.entities.singleOrNull()
                    ?.let { context.world.get<io.ecsweb.core.http.HttpRequestComponent>(it)?.cookies }
            }
        }
        val channel = channelWith(witness, EchoSystem())
        val request = get("/")
        request.headers()[HttpHeaderNames.COOKIE] = "format=html; session=abc123"

        channel.writeInbound(request)
        channel.readOutbound<FullHttpResponse>()?.release()

        assertEquals(mapOf("format" to "html", "session" to "abc123"), seen)
    }

    @Test
    fun `a chunks body streams as chunked frames ending with last-content`() {
        val respond = object : System {
            override val phase = ExecutionPhase.RESPONSE
            override val priority = 0
            override suspend fun execute(context: SystemContext) {
                context.entities.forEach {
                    context.commands.attach(
                        it,
                        HttpResponseComponent(
                            contentType = "text/event-stream",
                            body = ResponseBody.Chunks(
                                kotlinx.coroutines.flow.flowOf("one".toByteArray(), "two".toByteArray()),
                            ),
                        ),
                    )
                }
            }
        }
        val channel = channelWith(respond)

        channel.writeInbound(get("/stream"))

        val head = channel.readOutbound<Any>()
        assertTrue(head is io.netty.handler.codec.http.HttpResponse)
        assertEquals("chunked", head.headers()["transfer-encoding"], "unknown length must stream chunked")
        assertNull(head.headers()["content-length"])
        val first = channel.readOutbound<io.netty.handler.codec.http.HttpContent>()
        assertEquals("one", first.content().toString(java.nio.charset.StandardCharsets.UTF_8))
        first.release()
        val second = channel.readOutbound<io.netty.handler.codec.http.HttpContent>()
        assertEquals("two", second.content().toString(java.nio.charset.StandardCharsets.UTF_8))
        second.release()
        val last = channel.readOutbound<Any>()
        assertTrue(last is io.netty.handler.codec.http.LastHttpContent, "stream must terminate explicitly")
    }

    @Test
    fun `connection-close request closes the channel after the response`() {
        val channel = channelWith(EchoSystem())
        val request = get("/")
        request.headers()[HttpHeaderNames.CONNECTION] = HttpHeaderValues.CLOSE

        channel.writeInbound(request)
        val response = channel.readOutbound<FullHttpResponse>()

        assertNotNull(response)
        assertFalse(HttpUtil.isKeepAlive(response))
        assertFalse(channel.isOpen, "Connection: close must close the channel after writing")
        response.release()
    }
}
