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
        val htmlRenderer = object : System {
            override val phase = ExecutionPhase.RESPONSE
            override val priority = ErrorRenderingSystem.RENDER_LAST + 1_000 // ADR 0034
            override val filter = EntityFilter(
                with = setOf(ErrorComponent::class, HttpRequestComponent::class),
            )
            override suspend fun execute(context: SystemContext) {
                for (entity in context.entities) {
                    val error = context.world.get<ErrorComponent>(entity) ?: continue
                    context.commands.attach(
                        entity,
                        HttpResponseComponent(error.status, "text/html", "<h1>${error.message}</h1>"),
                    )
                }
            }
        }
        val pipeline = SystemPipeline().apply {
            register(erroringSystem(ExecutionPhase.VALIDATION, ErrorComponent(HttpStatus.NOT_FOUND, "gone")))
            register(ErrorRenderingSystem()) // default JSON renderer
            register(htmlRenderer)
        }

        val response = RequestProcessor(pipeline).process(testRequest("/x"))

        assertEquals("text/html", response.contentType, "the custom renderer must win by buffer order")
        assertEquals("<h1>gone</h1>", response.bodyText)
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
