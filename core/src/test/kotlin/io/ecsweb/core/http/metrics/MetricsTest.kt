package io.ecsweb.core.http.metrics

import io.ecsweb.core.ecs.Component
import io.ecsweb.core.ecs.EntityFilter
import io.ecsweb.core.ecs.ExecutionPhase
import io.ecsweb.core.ecs.System
import io.ecsweb.core.ecs.SystemContext
import io.ecsweb.core.ecs.SystemPipeline
import io.ecsweb.core.http.ErrorComponent
import io.ecsweb.core.http.ErrorRenderingSystem
import io.ecsweb.core.http.HttpResponseComponent
import io.ecsweb.core.http.HttpStatus
import io.ecsweb.core.http.RequestProcessor
import io.ecsweb.core.http.routing.NotFoundSystem
import io.ecsweb.core.http.routing.Route
import io.ecsweb.core.http.routing.RouterSystem
import io.ecsweb.core.http.routing.routes
import io.ecsweb.core.http.testRequest
import io.ecsweb.core.http.HttpMethod
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private data class UserLookup(val id: String) : Component

private class UserSystem : System {
    override val phase = ExecutionPhase.BUSINESS_LOGIC
    override val priority = 0
    override val filter = EntityFilter(with = setOf(UserLookup::class))

    override suspend fun execute(context: SystemContext) {
        for (entity in context.entities) {
            context.commands.attach(entity, HttpResponseComponent(body = "ok"))
        }
    }
}

internal class MetricsTest {

    private fun pipelineWith(registry: MetricsRegistry, vararg moreRoutes: Route): SystemPipeline =
        SystemPipeline().apply {
            val baseRoutes = routes {
                get("/users/{id}") { UserLookup(it.param("id")!!) }
            }
            register(RouterSystem(baseRoutes + moreRoutes))
            register(UserSystem())
            register(ErrorRenderingSystem())
            register(NotFoundSystem())
            register(MetricsRecordingSystem(registry))
        }

    @Test
    fun `different path params collapse into one route template series`() = runBlocking {
        val registry = MetricsRegistry()
        val processor = RequestProcessor(pipelineWith(registry))

        processor.process(testRequest("/users/1"))
        processor.process(testRequest("/users/2"))
        processor.process(testRequest("/users/3"))

        val metric = registry.snapshot().single { it.route == "/users/{id}" }
        assertEquals(3, metric.count, "raw paths must collapse into the template label")
        assertEquals(HttpStatus.OK.code, metric.status)
        assertTrue(metric.totalMillis >= 0.0)
        assertTrue(metric.maxMillis <= metric.totalMillis || metric.count == 1L)
    }

    @Test
    fun `unmatched requests get one bounded label, not raw paths`() = runBlocking {
        val registry = MetricsRegistry()
        val processor = RequestProcessor(pipelineWith(registry))

        processor.process(testRequest("/nope/a"))
        processor.process(testRequest("/nope/b"))

        val metric = registry.snapshot().single { it.route == MetricsRecordingSystem.UNMATCHED_ROUTE }
        assertEquals(2, metric.count)
        assertEquals(HttpStatus.NOT_FOUND.code, metric.status)
    }

    @Test
    fun `the recorded status is the final one, error render included`() = runBlocking {
        val registry = MetricsRegistry()
        val erroring = object : System {
            override val phase = ExecutionPhase.VALIDATION
            override val priority = 0
            override val filter = EntityFilter(with = setOf(UserLookup::class))
            override suspend fun execute(context: SystemContext) {
                context.entities.forEach {
                    context.commands.attach(it, ErrorComponent(HttpStatus.FORBIDDEN, "no"))
                }
            }
        }
        val pipeline = pipelineWith(registry).apply { register(erroring) }
        val processor = RequestProcessor(pipeline)

        processor.process(testRequest("/users/9"))

        val metric = registry.snapshot().single { it.route == "/users/{id}" }
        assertEquals(
            HttpStatus.FORBIDDEN.code,
            metric.status,
            "OBSERVABILITY must see the response ErrorRenderingSystem attached in RESPONSE",
        )
    }

    @Test
    fun `metrics endpoint serves the snapshot`() = runBlocking {
        val registry = MetricsRegistry()
        registry.record(HttpMethod.GET, "/x", HttpStatus.OK, durationNanos = 1_000_000)
        val pipeline = SystemPipeline().apply {
            register(RouterSystem(routes { get("/metrics") { MetricsRequest } }))
            register(MetricsEndpointSystem(registry))
            register(NotFoundSystem())
        }

        val response = RequestProcessor(pipeline).process(testRequest("/metrics"))

        assertEquals(HttpStatus.OK, response.status)
        assertTrue(""""route":"/x"""" in response.bodyText)
        assertTrue(""""count":1""" in response.bodyText)
    }
}
