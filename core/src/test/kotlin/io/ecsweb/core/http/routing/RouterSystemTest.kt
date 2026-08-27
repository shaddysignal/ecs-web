package io.ecsweb.core.http.routing

import io.ecsweb.core.ecs.Component
import io.ecsweb.core.ecs.EntityFilter
import io.ecsweb.core.ecs.ExecutionPhase
import io.ecsweb.core.ecs.System
import io.ecsweb.core.ecs.SystemContext
import io.ecsweb.core.ecs.SystemPipeline
import io.ecsweb.core.http.CorrelationIdComponent
import io.ecsweb.core.http.HttpResponseComponent
import io.ecsweb.core.http.RequestProcessor
import io.ecsweb.core.http.testRequest
import io.ecsweb.core.http.HttpMethod
import io.ecsweb.core.http.HttpStatus
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals

private data class UserLookup(val id: String) : Component

/** Answers any entity carrying a [UserLookup] with its id — enough to observe routing. */
private class UserSystem : System {
    override val phase = ExecutionPhase.BUSINESS_LOGIC
    override val priority = 0
    override val filter = EntityFilter(with = setOf(UserLookup::class))

    override suspend fun execute(context: SystemContext) {
        for (entity in context.entities) {
            val lookup = context.world.get<UserLookup>(entity) ?: continue
            context.commands.attach(entity, HttpResponseComponent(body = "user=${lookup.id}"))
        }
    }
}

internal class RouterSystemTest {

    private fun processor(vararg routes: Route, extra: List<System> = emptyList()): RequestProcessor {
        val pipeline = SystemPipeline().apply {
            register(RouterSystem(routes.toList()))
            register(UserSystem())
            register(NotFoundSystem())
            // NotFound now declares ErrorComponent data (ADR 0036) — someone must render it.
            register(io.ecsweb.core.http.ErrorRenderingSystem())
            extra.forEach(::register)
        }
        return RequestProcessor(pipeline)
    }

    @Test
    fun `matched route attaches payload and the filtered system answers`() = runBlocking {
        val processor = processor(
            Route(HttpMethod.GET, "/users/{id}") { UserLookup(it.param("id")!!) },
        )

        val response = processor.process(testRequest("/users/42"))

        assertEquals(HttpStatus.OK, response.status)
        assertEquals("user=42", response.bodyText)
    }

    @Test
    fun `unmatched path gets 404 from NotFoundSystem`() = runBlocking {
        val processor = processor(
            Route(HttpMethod.GET, "/users/{id}") { UserLookup(it.param("id")!!) },
        )

        val response = processor.process(testRequest("/nope"))

        assertEquals(HttpStatus.NOT_FOUND, response.status)
    }

    @Test
    fun `method mismatch on an existing path is 405, not 404`() = runBlocking {
        // Pre-v0.7 this asserted 404 — the conformance work (ADR 0038) made
        // the router distinguish "no path" from "path exists, wrong method".
        val processor = processor(
            Route(HttpMethod.POST, "/users/{id}") { UserLookup(it.param("id")!!) },
        )

        val response = processor.process(testRequest("/users/42", method = HttpMethod.GET))

        assertEquals(HttpStatus.METHOD_NOT_ALLOWED, response.status)
    }

    @Test
    fun `first matching route wins`() = runBlocking {
        val processor = processor(
            Route(HttpMethod.GET, "/users/{id}") { UserLookup(it.param("id")!!) },
            Route(HttpMethod.GET, "/users/*") { UserLookup("wildcard") },
        )

        val response = processor.process(testRequest("/users/42"))

        assertEquals("user=42", response.bodyText)
    }

    @Test
    fun `correlation id rides the request entity as a component`() = runBlocking {
        var seen: String? = null
        val witness = object : System {
            override val phase = ExecutionPhase.PRE_ROUTING
            override val priority = 0
            override val filter = EntityFilter(with = setOf(CorrelationIdComponent::class))
            override suspend fun execute(context: SystemContext) {
                seen = context.entities.singleOrNull()
                    ?.let { context.world.get<CorrelationIdComponent>(it)?.id }
            }
        }
        val processor = processor(
            Route(HttpMethod.GET, "/users/{id}") { UserLookup(it.param("id")!!) },
            extra = listOf(witness),
        )

        processor.process(testRequest("/users/1"), correlationId = "corr-123")

        assertEquals("corr-123", seen)
    }
}
