package io.ecsweb.core.http.preset

import io.ecsweb.core.ecs.Component
import io.ecsweb.core.ecs.EntityFilter
import io.ecsweb.core.ecs.ExecutionPhase
import io.ecsweb.core.ecs.System
import io.ecsweb.core.ecs.SystemContext
import io.ecsweb.core.ecs.SystemPipeline
import io.ecsweb.core.ecs.system
import io.ecsweb.core.http.ErrorRenderers
import io.ecsweb.core.http.ErrorRenderingSystem
import io.ecsweb.core.http.HttpResponseComponent
import io.ecsweb.core.http.HttpStatus
import io.ecsweb.core.http.RequestProcessor
import io.ecsweb.core.http.routing.RouterSystem
import io.ecsweb.core.http.routing.routes
import io.ecsweb.core.http.testRequest
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

private data object Ping : Component

private class PingSystem : System {
    override val phase = ExecutionPhase.BUSINESS_LOGIC
    override val filter = EntityFilter(with = setOf(Ping::class))
    override suspend fun execute(context: SystemContext) {
        context.entities.forEach { context.commands.attach(it, HttpResponseComponent(body = "pong")) }
    }
}

internal class StandardPipelineTest {

    @Test
    fun `a minimal preset serves routes and negotiated errors out of the box`() = runBlocking {
        val pipeline = standardPipeline {
            routes { get("/ping") { Ping } }
            systems(PingSystem())
        }
        val processor = RequestProcessor(pipeline)

        assertEquals("pong", processor.process(testRequest("/ping")).bodyText)
        val missing = processor.process(testRequest("/nope"))
        assertEquals(HttpStatus.NOT_FOUND, missing.status)
        assertTrue(""""status":404""" in missing.bodyText, "default JSON error renderer must be present")
    }

    @Test
    fun `a targeted slot replacement changes one behavior and is reported`() = runBlocking {
        val result = buildStandardPipeline {
            routes { get("/ping") { Ping } }
            systems(PingSystem())
            replace(PipelineSlot.ERROR_RENDERING, ErrorRenderingSystem(renderer = ErrorRenderers.HTML))
        }

        assertEquals(listOf(PipelineSlot.ERROR_RENDERING), result.report.replaced)
        assertTrue(result.report.problems.isEmpty())
        val missing = RequestProcessor(result.pipeline).process(testRequest("/nope"))
        assertEquals("text/html; charset=utf-8", missing.contentType, "override must take the slot")
    }

    // Regression: validation used to look for the NotFoundSystem *class*, so
    // swapping in any other system for the slot refused to build.
    @Test
    fun `replacing the not-found slot with a custom system is not a structural problem`() = runBlocking {
        val result = buildStandardPipeline {
            routes { get("/ping") { Ping } }
            systems(PingSystem())
            replace(PipelineSlot.NOT_FOUND, PingSystem())
        }

        assertEquals(listOf(PipelineSlot.NOT_FOUND), result.report.replaced)
        assertTrue(result.report.problems.isEmpty(), "a replaced slot is filled, not missing")
    }

    @Test
    fun `a deliberate removal is reported as removed, not as a problem`() {
        val result = buildStandardPipeline {
            routes { get("/ping") { Ping } }
            systems(PingSystem())
            replace(PipelineSlot.NOT_FOUND, null)
        }

        assertEquals(listOf(PipelineSlot.NOT_FOUND), result.report.removed)
        assertTrue(result.report.problems.isEmpty(), "removal is a decision, not a mistake")
    }

    @Test
    fun `overriding a slot the configuration never enabled is a problem`() {
        val result = buildStandardPipeline {
            routes { get("/ping") { Ping } }
            replace(PipelineSlot.SESSION, PingSystem())
        }

        assertTrue(result.report.problems.any { "SESSION" in it })
        assertFailsWith<IllegalStateException> {
            standardPipeline {
                routes { get("/ping") { Ping } }
                replace(PipelineSlot.SESSION, PingSystem())
            }
        }
    }

    @Test
    fun `the image names every system with phase, priority, and slot`() {
        val result = buildStandardPipeline {
            routes { get("/ping") { Ping } }
            systems(PingSystem(), system<Ping>(ExecutionPhase.OBSERVABILITY) { })
        }

        val image = result.report.image
        assertTrue("RouterSystem [slot: ROUTER]" in image)
        assertTrue("ErrorRenderingSystem [slot: ERROR_RENDERING]" in image)
        assertTrue("PingSystem" in image, "user systems appear too")
        assertTrue("system<Ping>" in image, "function systems are named by their filter")
        assertTrue("ROUTING" in image && "RESPONSE" in image)
    }

    @Test
    fun `standalone validate catches a hand-wired pipeline with no error renderer`() {
        val bare = SystemPipeline().apply {
            register(RouterSystem(routes { get("/x") { Ping } }))
        }

        val problems = validateHttpPipeline(bare)

        assertTrue(problems.any { "ErrorComponent" in it })
        assertTrue(problems.any { "NotFoundSystem" in it })
    }
}
