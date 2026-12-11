package io.ecsweb.core.ecs

import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private data class Marker(val n: Int = 0) : Component

private class TestSystem(
    override val phase: ExecutionPhase,
    override val priority: Int = 0,
    override val filter: EntityFilter = EntityFilter.ANY,
    override val isolated: Boolean = false,
    private val action: suspend (SystemContext) -> Unit = {},
) : System {
    override suspend fun execute(context: SystemContext) = action(context)
}

internal class SystemPipelineTest {

    @Test
    fun `systems run in phase order, then priority order within a phase`() = runBlocking {
        val order = mutableListOf<String>()
        val pipeline = SystemPipeline()
        // Registered deliberately out of order.
        pipeline.register(TestSystem(ExecutionPhase.RESPONSE, 0) { order += "response" })
        pipeline.register(TestSystem(ExecutionPhase.ROUTING, 5) { order += "routing-late" })
        pipeline.register(TestSystem(ExecutionPhase.PRE_ROUTING, 0) { order += "pre" })
        pipeline.register(TestSystem(ExecutionPhase.ROUTING, 1) { order += "routing-early" })

        pipeline.execute(World())

        assertEquals(listOf("pre", "routing-early", "routing-late", "response"), order)
    }

    @Test
    fun `command effects are invisible within their phase and visible in the next`() = runBlocking {
        val world = World()
        val pipeline = SystemPipeline()
        val markerFilter = EntityFilter(with = setOf(Marker::class))
        var seenInSamePhase = -1
        var seenInNextPhase = -1

        pipeline.register(TestSystem(ExecutionPhase.ROUTING, 1) { it.commands.spawn(Marker()) })
        pipeline.register(
            TestSystem(ExecutionPhase.ROUTING, 2, markerFilter) {
                seenInSamePhase = it.entities.size
            }
        )
        pipeline.register(
            TestSystem(ExecutionPhase.AUTHENTICATION, 0, markerFilter) {
                seenInNextPhase = it.entities.size
            }
        )

        pipeline.execute(world)

        assertEquals(0, seenInSamePhase, "buffered spawn leaked into its own phase")
        assertEquals(1, seenInNextPhase, "buffered spawn not applied at phase boundary")
    }

    @Test
    fun `isolated systems finish before the next phase starts`() = runBlocking {
        val pipeline = SystemPipeline()
        var isolatedDone = false
        var nextPhaseSawIt = false

        pipeline.register(
            TestSystem(ExecutionPhase.ROUTING, isolated = true) {
                delay(50)
                isolatedDone = true
            }
        )
        pipeline.register(
            TestSystem(ExecutionPhase.AUTHENTICATION) {
                nextPhaseSawIt = isolatedDone
            }
        )

        pipeline.execute(World())

        assertTrue(nextPhaseSawIt, "phase barrier did not wait for the isolated system")
    }

    @Test
    fun `a throwing system cancels isolated siblings and propagates`() = runBlocking {
        val pipeline = SystemPipeline()
        var isolatedCompleted = false
        var laterPhaseRan = false

        pipeline.register(
            TestSystem(ExecutionPhase.ROUTING, 1, isolated = true) {
                delay(5_000)
                isolatedCompleted = true
            }
        )
        pipeline.register(
            TestSystem(ExecutionPhase.ROUTING, 2) {
                error("boom")
            }
        )
        pipeline.register(TestSystem(ExecutionPhase.RESPONSE) { laterPhaseRan = true })

        assertFailsWith<IllegalStateException> { pipeline.execute(World()) }
        assertFalse(isolatedCompleted, "sibling was not cancelled at failure")
        assertFalse(laterPhaseRan, "pipeline continued past a failed phase")
    }

    @Test
    fun `commands of a failed phase are discarded`() = runBlocking {
        val world = World()
        val pipeline = SystemPipeline()

        pipeline.register(TestSystem(ExecutionPhase.ROUTING, 1) { it.commands.spawn(Marker()) })
        pipeline.register(TestSystem(ExecutionPhase.ROUTING, 2) { error("boom") })

        assertFailsWith<IllegalStateException> { pipeline.execute(world) }
        assertTrue(world.entities().isEmpty(), "failed phase must not half-apply its buffers")
    }

    @Test
    fun `observability sees buffers applied by the response phase`() = runBlocking {
        val pipeline = SystemPipeline()
        val markerFilter = EntityFilter(with = setOf(Marker::class))
        var observed = -1

        pipeline.register(TestSystem(ExecutionPhase.RESPONSE) { it.commands.spawn(Marker()) })
        pipeline.register(
            TestSystem(ExecutionPhase.OBSERVABILITY, filter = markerFilter) {
                observed = it.entities.size
            }
        )

        pipeline.execute(World())

        assertEquals(1, observed, "RESPONSE buffers must be applied before OBSERVABILITY runs")
    }

    @Test
    fun `systems receive only entities matching their filter`() = runBlocking {
        val world = World()
        val marked = world.spawn(Marker())
        world.spawn()
        val pipeline = SystemPipeline()
        var received: List<Entity>? = null

        val markerFilter = EntityFilter(with = setOf(Marker::class))
        pipeline.register(
            TestSystem(ExecutionPhase.BUSINESS_LOGIC, filter = markerFilter) {
                received = it.entities
            }
        )

        pipeline.execute(world)

        assertEquals(listOf(marked), received)
    }
}
