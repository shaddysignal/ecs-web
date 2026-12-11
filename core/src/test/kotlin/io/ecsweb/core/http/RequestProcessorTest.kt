package io.ecsweb.core.http

import io.ecsweb.core.ecs.EntityFilter
import io.ecsweb.core.ecs.ExecutionPhase
import io.ecsweb.core.ecs.System
import io.ecsweb.core.ecs.SystemContext
import io.ecsweb.core.ecs.SystemPipeline
import io.ecsweb.core.ecs.each
import io.ecsweb.core.ecs.system
import io.netty.handler.codec.http.QueryStringDecoder
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.test.fail

internal fun testRequest(
    uri: String = "/hello",
    method: HttpMethod = HttpMethod.GET,
    body: String = "",
    headers: HttpHeaders = HttpHeaders.EMPTY,
): HttpRequestComponent {
    val decoder = QueryStringDecoder(uri)
    return HttpRequestComponent(method, uri, decoder.path(), decoder.parameters(), headers, body)
}

internal class EchoSystem : System {
    override val phase = ExecutionPhase.RESPONSE
    override val filter = EntityFilter(with = setOf(HttpRequestComponent::class))

    override suspend fun execute(context: SystemContext) = context.each<HttpRequestComponent> { request ->
        attach(HttpResponseComponent(body = "Hello, ${request.queryParam("name") ?: "World"}!\n"))
    }
}

/** Waits for [HttpServer.start] (running on another thread) to bind, and returns the bound port. */
internal fun HttpServer.awaitPort(): Int {
    repeat(BIND_POLLS) {
        port?.let { bound -> return bound }
        Thread.sleep(BIND_POLL_MILLIS)
    }
    fail("server did not bind within ${BIND_POLLS * BIND_POLL_MILLIS} ms")
}

private const val BIND_POLLS = 100
private const val BIND_POLL_MILLIS = 50L

/** A RESPONSE-phase system answering every request with a fresh [response]. */
internal fun respondWith(response: () -> HttpResponseComponent): System =
    system<HttpRequestComponent>(ExecutionPhase.RESPONSE) { attach(response()) }

internal class RequestProcessorTest {

    @Test
    fun `response component attached by a system becomes the response`() = runBlocking {
        val pipeline = SystemPipeline()
        pipeline.register(EchoSystem())
        val processor = RequestProcessor(pipeline)

        val response = processor.process(testRequest("/greet?name=Ann"))

        assertEquals(HttpStatus.OK, response.status)
        assertEquals("Hello, Ann!\n", response.bodyText)
    }

    @Test
    fun `query parameters are url-decoded`() = runBlocking {
        val pipeline = SystemPipeline()
        pipeline.register(EchoSystem())
        val processor = RequestProcessor(pipeline)

        val response = processor.process(testRequest("/greet?name=Anna%20Lee"))

        assertEquals("Hello, Anna Lee!\n", response.bodyText)
    }

    @Test
    fun `missing response component maps to 500`() = runBlocking {
        val processor = RequestProcessor(SystemPipeline()) // no systems at all

        val response = processor.process(testRequest("/nowhere"))

        assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, response.status)
        assertTrue("No system produced a response" in response.bodyText)
    }

    @Test
    fun `pipeline failure propagates to the caller`(): Unit = runBlocking {
        val pipeline = SystemPipeline()
        pipeline.register(object : System {
            override val phase = ExecutionPhase.BUSINESS_LOGIC
            override suspend fun execute(context: SystemContext) = error("boom")
        })
        val processor = RequestProcessor(pipeline)

        assertFailsWith<IllegalStateException> { processor.process(testRequest()) }
    }
}
