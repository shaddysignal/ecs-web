package io.ecsweb.core.ecs

import java.util.concurrent.ThreadLocalRandom
import kotlin.reflect.KClass

/**
 * Entity and component storage: one map per component type, keyed by entity
 * (ADR 0008).
 *
 * Concurrency contract (ADR 0002/0011): while a pipeline phase is running,
 * the world is read-only — systems observe it via [get]/[has]/[query] and
 * request changes through [EntityCommands]; buffers are applied at the phase
 * boundary. The mutating members are `internal`: framework code (and tests)
 * can call them between phases, code in other modules cannot at all.
 */
// The read + mutation surface is one cohesive contract (ADR 0002); splitting
// the class to satisfy the function count would separate what belongs together.
@Suppress("TooManyFunctions")
class World {

    // Random per-world salt: stale handles from other worlds miss instead of
    // aliasing (ADR 0033 — a hole a quiz round found before production could).
    private val allocator = EntityAllocator(salt = ThreadLocalRandom.current().nextInt())
    private val alive = LinkedHashSet<Entity>()
    private val storages = HashMap<KClass<out Component>, MutableMap<Entity, Component>>()

    // ---- read API: safe for systems while a phase is running ----

    fun isAlive(entity: Entity): Boolean = entity in alive

    /** Snapshot of all live entities, in spawn order. */
    fun entities(): List<Entity> = alive.toList()

    fun <C : Component> get(entity: Entity, type: KClass<C>): C? {
        val component = storages[type]?.get(entity) ?: return null
        @Suppress("UNCHECKED_CAST")
        return component as C
    }

    inline fun <reified C : Component> get(entity: Entity): C? = get(entity, C::class)

    fun has(entity: Entity, type: KClass<out Component>): Boolean =
        storages[type]?.containsKey(entity) == true

    inline fun <reified C : Component> has(entity: Entity): Boolean = has(entity, C::class)

    /**
     * Entities matching [filter]: alive, holding every `with` type, holding no
     * `without` type. Iterates the smallest `with` storage and probes the rest,
     * so cost scales with the rarest component, not the world size (ADR 0010).
     */
    fun query(filter: EntityFilter): List<Entity> {
        if (filter.with.isEmpty()) {
            return alive.filter { entity -> filter.without.none { has(entity, it) } }
        }

        val withStorages = filter.with.map { storages[it] ?: return emptyList() }
        val smallest = withStorages.minBy { it.size }
        return smallest.keys.filter { entity ->
            entity in alive &&
                withStorages.all { it === smallest || it.containsKey(entity) } &&
                filter.without.none { storages[it]?.containsKey(entity) == true }
        }
    }

    // ---- mutation API: framework/test use between phases only ----
    // Systems must go through EntityCommands instead (ADR 0011).

    internal fun spawn(vararg components: Component): Entity {
        val entity = allocator.allocate()
        completeSpawn(entity, components.toList())
        return entity
    }

    /** Allocates an id immediately without making it live — see [EntityCommands.spawn]. */
    internal fun reserve(): Entity = allocator.allocate()

    internal fun completeSpawn(entity: Entity, components: List<Component>) {
        alive += entity
        components.forEach { attach(entity, it) }
    }

    internal fun despawn(entity: Entity) {
        if (entity !in alive) return
        alive -= entity
        storages.values.forEach { it.remove(entity) }
        allocator.free(entity)
    }

    /** Attaching a type the entity already has replaces the old component. */
    internal fun attach(entity: Entity, component: Component) {
        storages.getOrPut(component::class) { HashMap() }[entity] = component
    }

    internal fun detach(entity: Entity, type: KClass<out Component>) {
        storages[type]?.remove(entity)
    }
}

/**
 * Buffers structural mutations so systems never modify the [World] mid-phase
 * (ADR 0002, 0011). Each system execution gets its own buffer — no
 * synchronization needed even for isolated systems — and buffers are applied
 * in system order at the phase boundary by [SystemPipeline].
 *
 * [spawn] reserves the [Entity] id *immediately* (so the caller can reference
 * it in further commands or components) while the entity only becomes live
 * when the buffer is applied.
 */
class EntityCommands internal constructor(private val world: World) {

    private sealed interface Command
    private class Spawn(val entity: Entity, val components: List<Component>) : Command
    private class Despawn(val entity: Entity) : Command
    private class Attach(val entity: Entity, val component: Component) : Command
    private class Detach(val entity: Entity, val type: KClass<out Component>) : Command

    private val buffer = mutableListOf<Command>()

    fun spawn(vararg components: Component): Entity {
        val entity = world.reserve()
        buffer += Spawn(entity, components.toList())
        return entity
    }

    fun despawn(entity: Entity) {
        buffer += Despawn(entity)
    }

    fun attach(entity: Entity, component: Component) {
        buffer += Attach(entity, component)
    }

    fun detach(entity: Entity, type: KClass<out Component>) {
        buffer += Detach(entity, type)
    }

    inline fun <reified C : Component> detach(entity: Entity) = detach(entity, C::class)

    internal fun apply() {
        for (command in buffer) when (command) {
            is Spawn -> world.completeSpawn(command.entity, command.components)
            is Despawn -> world.despawn(command.entity)
            is Attach -> world.attach(command.entity, command.component)
            is Detach -> world.detach(command.entity, command.type)
        }
        buffer.clear()
    }
}
