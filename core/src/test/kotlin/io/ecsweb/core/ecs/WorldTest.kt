package io.ecsweb.core.ecs

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

private data class Name(val value: String) : Component
private data class Health(val hp: Int) : Component
private data class Poisoned(val perTick: Int) : Component

internal class WorldTest {

    @Test
    fun `spawn makes an entity live with its components attached`() {
        val world = World()
        val entity = world.spawn(Name("a"), Health(10))

        assertTrue(world.isAlive(entity))
        assertEquals(Name("a"), world.get<Name>(entity))
        assertEquals(Health(10), world.get<Health>(entity))
        assertNull(world.get<Poisoned>(entity))
    }

    @Test
    fun `attach replaces a component of the same type`() {
        val world = World()
        val entity = world.spawn(Health(10))

        world.attach(entity, Health(3))

        assertEquals(Health(3), world.get<Health>(entity))
    }

    @Test
    fun `despawn removes the entity and all its components`() {
        val world = World()
        val entity = world.spawn(Name("a"))

        world.despawn(entity)

        assertFalse(world.isAlive(entity))
        assertNull(world.get<Name>(entity))
        assertTrue(world.entities().isEmpty())
    }

    @Test
    fun `a despawned index is recycled with a new generation`() {
        val world = World()
        val first = world.spawn()
        world.despawn(first)

        val second = world.spawn()

        assertEquals(first.index, second.index)
        assertNotEquals(first.generation, second.generation)
        // The stale handle must not alias the new entity.
        assertFalse(world.isAlive(first))
        assertTrue(world.isAlive(second))
        assertNull(world.get<Name>(first))
    }

    @Test
    fun `a handle from another world does not alias (salted generations)`() {
        val worldA = World()
        val worldB = World()
        val fromA = worldA.spawn(Name("a-secret"))
        val fromB = worldB.spawn(Name("b-data"))

        // Same index in both worlds — without salting this would silently
        // read world B's component through world A's stale handle.
        assertEquals(fromA.index, fromB.index)
        assertFalse(worldB.isAlive(fromA), "cross-world handle must not appear alive")
        assertNull(worldB.get<Name>(fromA), "cross-world handle must miss, not alias")
    }

    @Test
    fun `query matches with and without semantics`() {
        val world = World()
        val healthy = world.spawn(Name("healthy"), Health(10))
        val poisoned = world.spawn(Name("poisoned"), Health(10), Poisoned(1))
        world.spawn(Name("bystander"))

        val result = world.query(
            EntityFilter(
                with = setOf(Health::class),
                without = setOf(Poisoned::class),
            )
        )

        assertEquals(listOf(healthy), result)

        val both = world.query(EntityFilter(with = setOf(Health::class)))
        assertEquals(setOf(healthy, poisoned), both.toSet())
    }

    @Test
    fun `query with ANY filter returns all live entities`() {
        val world = World()
        val a = world.spawn()
        val b = world.spawn(Name("b"))

        assertEquals(listOf(a, b), world.query(EntityFilter.ANY))
    }

    @Test
    fun `query for a type never attached returns empty`() {
        val world = World()
        world.spawn(Name("a"))

        assertTrue(world.query(EntityFilter(with = setOf(Poisoned::class))).isEmpty())
    }

    @Test
    fun `query does not return despawned entities`() {
        val world = World()
        val entity = world.spawn(Name("a"))
        world.despawn(entity)

        assertTrue(world.query(EntityFilter(with = setOf(Name::class))).isEmpty())
    }
}

internal class EntityCommandsTest {

    @Test
    fun `commands are deferred until apply`() {
        val world = World()
        val commands = EntityCommands(world)

        val entity = commands.spawn(Name("a"))
        assertFalse(world.isAlive(entity))

        commands.apply()
        assertTrue(world.isAlive(entity))
        assertEquals(Name("a"), world.get<Name>(entity))
    }

    @Test
    fun `spawned id can be referenced before apply`() {
        val world = World()
        val commands = EntityCommands(world)

        val entity = commands.spawn()
        commands.attach(entity, Health(5))
        commands.apply()

        assertEquals(Health(5), world.get<Health>(entity))
    }

    @Test
    fun `apply clears the buffer`() {
        val world = World()
        val commands = EntityCommands(world)
        val entity = commands.spawn(Name("a"))

        commands.apply()
        commands.apply() // must be a no-op, not a double-spawn

        assertEquals(listOf(entity), world.entities())
    }
}
