package io.ecsweb.core.http

import io.ecsweb.core.ecs.EntityFilter
import io.ecsweb.core.ecs.ExecutionPhase
import io.ecsweb.core.ecs.System
import io.ecsweb.core.ecs.SystemContext
import io.ecsweb.core.ecs.SystemPipeline
import io.ecsweb.core.http.cors.CorsPolicy
import io.ecsweb.core.http.cors.CorsSystem
import io.ecsweb.core.http.routing.NotFoundSystem
import io.ecsweb.core.http.routing.Route
import io.ecsweb.core.http.routing.RouterSystem
import io.ecsweb.core.http.routing.routes
import io.netty.buffer.Unpooled
import io.netty.channel.embedded.EmbeddedChannel
import io.netty.handler.codec.http.DefaultFullHttpRequest
import io.netty.handler.codec.http.FullHttpResponse
import io.netty.handler.codec.http.HttpUtil
import io.netty.handler.codec.http.HttpVersion
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Probes the spec's *negative space* — methods we didn't route, encodings we
 * didn't imagine, requests no happy-path test writes. Exists because four
 * defect-grade gaps survived 86 conventional tests (docs/GAPS.md).
 */
internal class HttpConformanceTest {

    private fun pipeline(withCors: CorsPolicy? = null): SystemPipeline = SystemPipeline().apply {
        withCors?.let { register(CorsSystem(it)) }
        register(
            RouterSystem(
                routes {
                    get("/things/{id}") { Marker }
                    post("/things") { Marker }
                },
            ),
        )
        register(AnswerSystem())
        register(ErrorRenderingSystem())
        register(NotFoundSystem())
    }

    private object Marker : io.ecsweb.core.ecs.Component

    private class AnswerSystem : System {
        override val phase = ExecutionPhase.BUSINESS_LOGIC
        override val priority = 0
        override val filter = EntityFilter(with = setOf(Marker::class))
        override suspend fun execute(context: SystemContext) {
            context.entities.forEach {
                context.commands.attach(it, HttpResponseComponent(body = "answered"))
            }
        }
    }

    // ---- method semantics (ADR 0038) ----

    @Test
    fun `HEAD reaches GET routes`() = runBlocking {
        val response = RequestProcessor(pipeline())
            .process(testRequest("/things/1", method = HttpMethod.HEAD))

        assertEquals(HttpStatus.OK, response.status, "HEAD must behave as GET (RFC 9110)")
    }

    @Test
    fun `HEAD strips the body on the wire but keeps Content-Length`() {
        val channel = EmbeddedChannel(
            HttpRequestHandler(CoroutineScope(Dispatchers.Unconfined), RequestProcessor(pipeline())),
        )
        val request = DefaultFullHttpRequest(
            HttpVersion.HTTP_1_1, io.netty.handler.codec.http.HttpMethod.HEAD, "/things/1",
        )

        channel.writeInbound(request)
        val response = channel.readOutbound<FullHttpResponse>()

        assertNotNull(response)
        assertEquals(200, response.status().code())
        assertEquals("answered".length.toLong(), HttpUtil.getContentLength(response))
        assertEquals(0, response.content().readableBytes(), "HEAD responses carry no body")
        response.release()
    }

    @Test
    fun `wrong method on an existing path is 405 with Allow, not 404`() = runBlocking {
        val response = RequestProcessor(pipeline())
            .process(testRequest("/things/1", method = HttpMethod.DELETE))

        assertEquals(HttpStatus.METHOD_NOT_ALLOWED, response.status)
        val allow = assertNotNull(response.headers["allow"], "405 must carry Allow")
        assertTrue("GET" in allow && "HEAD" in allow && "OPTIONS" in allow, "Allow was: $allow")
    }

    @Test
    fun `unknown path stays 404`() = runBlocking {
        val response = RequestProcessor(pipeline())
            .process(testRequest("/nowhere", method = HttpMethod.DELETE))

        assertEquals(HttpStatus.NOT_FOUND, response.status)
    }

    @Test
    fun `plain OPTIONS answers 204 with Allow`() = runBlocking {
        val response = RequestProcessor(pipeline())
            .process(testRequest("/things/1", method = HttpMethod.OPTIONS))

        assertEquals(HttpStatus.NO_CONTENT, response.status)
        assertNotNull(response.headers["allow"])
    }

    // ---- escape hatches (ADR 0040): defaults correct, all declinable ----

    private fun pipelineWithRouter(router: io.ecsweb.core.http.routing.RouterSystem) =
        SystemPipeline().apply {
            register(router)
            register(AnswerSystem())
            register(ErrorRenderingSystem())
            register(NotFoundSystem())
        }

    @Test
    fun `an explicit HEAD route beats the GET fallback regardless of order`() = runBlocking {
        var explicitHeadHit = false
        val headMarker = object : io.ecsweb.core.ecs.Component {}
        val router = io.ecsweb.core.http.routing.RouterSystem(
            routes {
                get("/things/{id}") { Marker }              // registered FIRST
                route(HttpMethod.HEAD, "/things/{id}") {    // explicit HEAD, second
                    explicitHeadHit = true
                    headMarker
                }
            },
        )

        RequestProcessor(pipelineWithRouter(router))
            .process(testRequest("/things/1", method = HttpMethod.HEAD))

        assertTrue(explicitHeadHit, "explicit routes must win over fallbacks, not lose by ordering")
    }

    @Test
    fun `stealth mode answers uniform 404 for wrong methods`() = runBlocking {
        val router = io.ecsweb.core.http.routing.RouterSystem(
            routes { get("/things/{id}") { Marker } },
            respondMethodNotAllowed = false,
            answerPlainOptions = false,
        )

        val response = RequestProcessor(pipelineWithRouter(router))
            .process(testRequest("/things/1", method = HttpMethod.DELETE))

        assertEquals(HttpStatus.NOT_FOUND, response.status, "declined 405 must not reveal path existence")
        assertNull(response.headers["allow"])
    }

    @Test
    fun `declining the HEAD fallback makes HEAD a 405 without HEAD in Allow`() = runBlocking {
        val router = io.ecsweb.core.http.routing.RouterSystem(
            routes { get("/things/{id}") { Marker } },
            headFallsBackToGet = false,
        )

        val response = RequestProcessor(pipelineWithRouter(router))
            .process(testRequest("/things/1", method = HttpMethod.HEAD))

        assertEquals(HttpStatus.METHOD_NOT_ALLOWED, response.status)
        val allow = assertNotNull(response.headers["allow"])
        assertTrue("HEAD" !in allow, "a declined fallback must not advertise HEAD; Allow was: $allow")
    }

    // ---- CORS (ADR 0039) ----

    @Test
    fun `preflight from an allowed origin gets the grant`() = runBlocking {
        val response = RequestProcessor(pipeline(withCors = CorsPolicy(setOf("https://app.example"))))
            .process(
                testRequest(
                    "/things", method = HttpMethod.OPTIONS,
                    headers = HttpHeaders.of(
                        "Origin" to "https://app.example",
                        "Access-Control-Request-Method" to "POST",
                    ),
                ),
            )

        assertEquals(HttpStatus.NO_CONTENT, response.status)
        assertEquals("https://app.example", response.headers["access-control-allow-origin"])
        assertTrue("POST" in assertNotNull(response.headers["access-control-allow-methods"]))
    }

    @Test
    fun `simple request from an allowed origin carries the grant on its real response`() = runBlocking {
        val response = RequestProcessor(pipeline(withCors = CorsPolicy.allowAll()))
            .process(testRequest("/things/1", headers = HttpHeaders.of("Origin" to "https://x.example")))

        assertEquals(HttpStatus.OK, response.status)
        assertEquals("*", response.headers["access-control-allow-origin"])
        assertEquals("answered", response.bodyText)
    }

    @Test
    fun `disallowed origin gets no CORS headers and no error`() = runBlocking {
        val response = RequestProcessor(pipeline(withCors = CorsPolicy(setOf("https://app.example"))))
            .process(testRequest("/things/1", headers = HttpHeaders.of("Origin" to "https://evil.example")))

        assertEquals(HttpStatus.OK, response.status, "the request itself still works")
        assertNull(response.headers["access-control-allow-origin"], "the browser does the blocking")
    }

    @Test
    fun `errors carry the CORS grant too`() = runBlocking {
        val response = RequestProcessor(pipeline(withCors = CorsPolicy.allowAll()))
            .process(testRequest("/nowhere", headers = HttpHeaders.of("Origin" to "https://x.example")))

        assertEquals(HttpStatus.NOT_FOUND, response.status)
        val grant = response.headers["access-control-allow-origin"]
        assertEquals("*", grant, "a CORS-blind 404 is unreadable to the frontend")
    }

    @Test
    fun `credentials with wildcard origin is rejected at construction`() {
        kotlin.test.assertFailsWith<IllegalArgumentException> {
            CorsPolicy(setOf("*"), allowCredentials = true)
        }
    }

    // ---- bodies and encodings (ADR 0037) ----

    @Test
    fun `binary request bodies survive byte-for-byte`() {
        val payload = byteArrayOf(0, 1, -2, -1, 127, -128)
        val request = DefaultFullHttpRequest(
            HttpVersion.HTTP_1_1, io.netty.handler.codec.http.HttpMethod.POST, "/things",
            Unpooled.wrappedBuffer(payload),
        )

        val component = HttpRequestComponent.from(request)

        assertTrue(payload.contentEquals(component.body), "no charset round-trip on request bytes")
    }

    @Test
    fun `bodyText honors the declared charset`() {
        val latin1Bytes = "café".toByteArray(Charsets.ISO_8859_1)
        val request = testRequest(
            "/things", method = HttpMethod.POST,
            headers = HttpHeaders.of("Content-Type" to "text/plain; charset=iso-8859-1"),
            body = "",
        ).let {
            HttpRequestComponent(it.method, it.uri, it.path, it.queryParams, it.headers, latin1Bytes)
        }

        assertEquals("café", request.bodyText, "declared charset must drive decoding")
    }

    // ---- decoder failures and dates (ADR 0047) ----

    @Test
    fun `a request with a failed decoder result answers 400 and closes`() {
        val channel = EmbeddedChannel(
            HttpRequestHandler(CoroutineScope(Dispatchers.Unconfined), RequestProcessor(pipeline())),
        )
        val garbage = DefaultFullHttpRequest(
            HttpVersion.HTTP_1_1, io.netty.handler.codec.http.HttpMethod.GET, "/things/1",
        )
        garbage.setDecoderResult(io.netty.handler.codec.DecoderResult.failure(RuntimeException("bad framing")))

        channel.writeInbound(garbage)
        val response = channel.readOutbound<FullHttpResponse>()

        assertNotNull(response)
        assertEquals(400, response.status().code(), "garbage must not reach the pipeline")
        assertTrue(!channel.isOpen, "framing is unrecoverable — the connection must close")
        response.release()
    }

    @Test
    fun `every response carries a Date header`() {
        val channel = EmbeddedChannel(
            HttpRequestHandler(CoroutineScope(Dispatchers.Unconfined), RequestProcessor(pipeline())),
        )

        val plainGet = DefaultFullHttpRequest(
            HttpVersion.HTTP_1_1, io.netty.handler.codec.http.HttpMethod.GET, "/things/1",
        )
        channel.writeInbound(plainGet)
        val response = channel.readOutbound<FullHttpResponse>()

        assertNotNull(response)
        assertNotNull(response.headers()["date"], "RFC 9110 SHOULD — now present")
        response.release()
    }

    // ---- cookies out & forms in (ADR 0041) ----

    @Test
    fun `response cookies go out as separate Set-Cookie lines`() {
        val respond = object : System {
            override val phase = ExecutionPhase.RESPONSE
            override val priority = 0
            override suspend fun execute(context: SystemContext) {
                context.entities.forEach {
                    context.commands.attach(
                        it,
                        HttpResponseComponent(
                            body = "ok",
                            cookies = listOf(
                                ResponseCookie("a", "1"),
                                ResponseCookie("b", "2", maxAgeSeconds = 60, secure = true),
                            ),
                        ),
                    )
                }
            }
        }
        val channel = EmbeddedChannel(
            HttpRequestHandler(
                CoroutineScope(Dispatchers.Unconfined),
                RequestProcessor(SystemPipeline().apply { register(respond) }),
            ),
        )

        val wireGet = io.netty.handler.codec.http.HttpMethod.GET
        channel.writeInbound(DefaultFullHttpRequest(HttpVersion.HTTP_1_1, wireGet, "/"))
        val response = channel.readOutbound<FullHttpResponse>()

        assertNotNull(response)
        val setCookies = response.headers().getAll("set-cookie")
        assertEquals(2, setCookies.size, "cookies must never be comma-joined into one header")
        assertTrue(setCookies[0].startsWith("a=1"))
        assertTrue("HTTPOnly" in setCookies[0] || "HttpOnly" in setCookies[0])
        assertTrue("Max-Age=60" in setCookies[1] && "Secure" in setCookies[1])
        response.release()
    }

    @Test
    fun `form bodies parse as formParams, other content types do not`() {
        val form = testRequest(
            "/x", method = HttpMethod.POST, body = "name=Anna+Lee&tag=a&tag=b",
            headers = HttpHeaders.of("Content-Type" to "application/x-www-form-urlencoded"),
        )
        assertEquals("Anna Lee", form.formParam("name"), "plus-encoding must decode")
        assertEquals(listOf("a", "b"), form.formParams["tag"])

        val json = testRequest(
            "/x", method = HttpMethod.POST, body = "name=x",
            headers = HttpHeaders.of("Content-Type" to "application/json"),
        )
        assertTrue(json.formParams.isEmpty(), "formParams must respect the declared content type")
    }

    // ---- path semantics pinned as contracts (GAPS.md tier 5) ----

    @Test
    fun `an encoded slash does not match across segments`() = runBlocking {
        // /things/a%2Fb decodes before segmentation → three segments → no match
        // on /things/{id}. Pinned: encoded slashes never smuggle extra segments
        // into a single param.
        val response = RequestProcessor(pipeline()).process(testRequest("/things/a%2Fb"))

        assertEquals(HttpStatus.NOT_FOUND, response.status)
    }

    @Test
    fun `trailing slash is equivalent to no trailing slash`() = runBlocking {
        val response = RequestProcessor(pipeline()).process(testRequest("/things/7/"))

        assertEquals(HttpStatus.OK, response.status, "empty segments are filtered — documented contract")
    }
}
