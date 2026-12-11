package io.ecsweb.core.ecs

import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

internal class FunctionSystemTest {

    private data class Name(val value: String) : Component
    private data class Greeting(val text: String) : Component
    private data object Muted : Component
    private data object Loud : Component

    private fun run(world: World, vararg systems: System) = runBlocking {
        SystemPipeline().apply { systems.forEach(::register) }.execute(world)
    }

    @Test
    fun `the type parameter is both the filter and the fetch`() {
        val world = World()
        val named = world.spawn(Name("ada"))
        val anonymous = world.spawn(Muted)

        run(world, system<Name>(ExecutionPhase.BUSINESS_LOGIC) { name -> attach(Greeting("hi ${name.value}")) })

        assertEquals(Greeting("hi ada"), world.get<Greeting>(named))
        assertNull(world.get<Greeting>(anonymous), "an entity without the component must not be visited")
    }

    @Test
    fun `the body runs once per matching entity, not once per world`() {
        val world = World()
        val entities = listOf("ada", "bob", "cy").map { world.spawn(Name(it)) }

        run(world, system<Name>(ExecutionPhase.BUSINESS_LOGIC) { name -> attach(Greeting(name.value)) })

        assertEquals(listOf("ada", "bob", "cy"), entities.map { world.get<Greeting>(it)?.text })
    }

    @Test
    fun `with and without narrow the match beyond the fetched type`() {
        val world = World()
        val loud = world.spawn(Name("ada"), Loud)
        val quiet = world.spawn(Name("bob"))
        val muted = world.spawn(Name("cy"), Loud, Muted)
        val shout = system<Name>(
            ExecutionPhase.BUSINESS_LOGIC,
            with = setOf(Loud::class),
            without = setOf(Muted::class),
        ) { name -> attach(Greeting(name.value.uppercase())) }

        run(world, shout)

        assertEquals(Greeting("ADA"), world.get<Greeting>(loud))
        assertNull(world.get<Greeting>(quiet))
        assertNull(world.get<Greeting>(muted))
    }

    @Test
    fun `writes are buffered to the phase boundary like any system's`() {
        val world = World()
        val entity = world.spawn(Name("ada"))
        var seenInSamePhase: Greeting? = Greeting("unset")
        var seenInNextPhase: Greeting? = null

        run(
            world,
            system<Name>(ExecutionPhase.BUSINESS_LOGIC, priority = 0) { attach(Greeting("hi")) },
            system<Name>(ExecutionPhase.BUSINESS_LOGIC, priority = 1) { seenInSamePhase = get<Greeting>() },
            system<Name>(ExecutionPhase.RESPONSE) { seenInNextPhase = get<Greeting>() },
        )

        assertNull(seenInSamePhase, "a same-phase attach must be invisible until the barrier")
        assertEquals(Greeting("hi"), seenInNextPhase)
        assertEquals(Greeting("hi"), world.get<Greeting>(entity))
    }

    @Test
    fun `each gives class-based systems the same typed loop`() {
        val world = World()
        val entity = world.spawn(Name("ada"))
        val classBased = object : System {
            override val phase = ExecutionPhase.BUSINESS_LOGIC
            override val filter = EntityFilter(with = setOf(Name::class))
            override suspend fun execute(context: SystemContext) =
                context.each<Name> { name -> attach(Greeting(name.value)) }
        }

        run(world, classBased)

        assertEquals(Greeting("ada"), world.get<Greeting>(entity))
        assertEquals(0, classBased.priority, "priority defaults to 0")
    }

    @Test
    fun `a function system is named by its filter, a class by its class`() {
        val function = system<Name>(
            ExecutionPhase.RESPONSE,
            with = setOf(Loud::class),
            without = setOf(Muted::class),
        ) { }
        class NamedSystem : System {
            override val phase = ExecutionPhase.RESPONSE
            override suspend fun execute(context: SystemContext) = Unit
        }

        assertEquals("system<Name +Loud -Muted>", function.displayName)
        assertEquals("NamedSystem", NamedSystem().displayName)
    }
}
