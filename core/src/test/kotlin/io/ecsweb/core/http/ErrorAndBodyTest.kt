package io.ecsweb.core.http

import io.ecsweb.core.ecs.EntityFilter
import io.ecsweb.core.ecs.ExecutionPhase
import io.ecsweb.core.ecs.System
import io.ecsweb.core.ecs.SystemContext
import io.ecsweb.core.ecs.SystemPipeline
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.Serializable
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

@Serializable
internal data class NameDto(val name: String)

private fun erroringSystem(phase: ExecutionPhase, error: ErrorComponent) = object : System {
    override val phase = phase
    override val priority = 0
    override val filter = EntityFilter(with = setOf(HttpRequestComponent::class))
    override suspend fun execute(context: SystemContext) {
        context.entities.forEach { context.commands.attach(it, error) }
    }
}

internal class ErrorRenderingTest {

    @Test
    fun `an error component becomes a json error response`() = runBlocking {
        val error = ErrorComponent(HttpStatus.UNPROCESSABLE_ENTITY, "name too long")
        val pipeline = SystemPipeline().apply {
            register(erroringSystem(ExecutionPhase.VALIDATION, error))
            register(ErrorRenderingSystem())
        }

        val response = RequestProcessor(pipeline).process(testRequest("/x"))

        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, response.status)
        assertEquals(JSON_CONTENT_TYPE, response.contentType)
        assertTrue(""""status":422""" in response.bodyText)
        assertTrue("name too long" in response.bodyText)
    }

    @Test
    fun `a marker-filtered renderer above RENDER_LAST overrides the default`() = runBlocking {
        // ADR 0035: what used to need a hand-written system is one constructor call.
        val pipeline = SystemPipeline().apply {
            register(erroringSystem(ExecutionPhase.VALIDATION, ErrorComponent(HttpStatus.NOT_FOUND, "gone")))
            register(ErrorRenderingSystem()) // default JSON renderer
            register(
                ErrorRenderingSystem(
                    priority = ErrorRenderingSystem.RENDER_LAST + 1_000, // ADR 0034
                    filter = EntityFilter(with = setOf(ErrorComponent::class, HttpRequestComponent::class)),
                    renderer = ErrorRenderers.HTML,
                ),
            )
        }

        val response = RequestProcessor(pipeline).process(testRequest("/x"))

        assertEquals("text/html; charset=utf-8", response.contentType, "the custom renderer must win by buffer order")
        assertTrue("<h1>404</h1>" in response.bodyText)
        assertTrue("gone" in response.bodyText)
    }

    @Test
    fun `the html error renderer escapes request-derived text`() = runBlocking {
        val hostile = ErrorComponent(HttpStatus.NOT_FOUND, "No such file: <script>alert(1)</script>")
        val pipeline = SystemPipeline().apply {
            register(erroringSystem(ExecutionPhase.VALIDATION, hostile))
            register(ErrorRenderingSystem(renderer = ErrorRenderers.HTML))
        }

        val response = RequestProcessor(pipeline).process(testRequest("/x"))

        assertTrue("&lt;script&gt;" in response.bodyText, "markup must arrive escaped")
        assertTrue("<script>" !in response.bodyText, "unescaped reflection would be XSS")
    }

    @Test
    fun `an error overrules a success response another system attached`() = runBlocking {
        val pipeline = SystemPipeline().apply {
            register(EchoSystem()) // attaches a 200 in RESPONSE
            register(erroringSystem(ExecutionPhase.BUSINESS_LOGIC, ErrorComponent(HttpStatus.FORBIDDEN, "nope")))
            register(ErrorRenderingSystem())
        }

        val response = RequestProcessor(pipeline).process(testRequest("/x"))

        assertEquals(HttpStatus.FORBIDDEN, response.status, "error rendering must win over the echo response")
    }
}

internal class AccessLogTest {

    @Test
    fun `one line per request with method, path, status`() = runBlocking {
        val lines = mutableListOf<String>()
        val pipeline = SystemPipeline().apply {
            register(EchoSystem())
            register(AccessLogSystem(sink = lines::add))
        }

        RequestProcessor(pipeline).process(testRequest("/greet?name=x"))

        assertEquals(1, lines.size)
        assertTrue(lines[0].startsWith("GET /greet 200 "), "line was: ${lines[0]}")
    }
}

internal class JsonBodyTest {

    @Test
    fun `valid body decodes`() {
        val request = testRequest("/x", body = """{"name":"Ann"}""")

        assertEquals(NameDto("Ann"), request.jsonBody())
        assertEquals(NameDto("Ann"), request.jsonBodyOrNull())
    }

    @Test
    fun `malformed json is null, not an exception`() {
        assertNull(testRequest("/x", body = "{oops").jsonBodyOrNull<NameDto>())
    }

    @Test
    fun `valid json of the wrong shape is null`() {
        assertNull(testRequest("/x", body = """{"other":1}""").jsonBodyOrNull<NameDto>())
    }
}
