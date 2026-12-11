package io.ecsweb.core.ecs

/**
 * A generational entity id: the low 32 bits are an index (recycled after
 * despawn), the high 32 bits a generation (bumped on each recycle), packed
 * into one Long with no allocation (see ADR 0007).
 *
 * A stale handle — one held after its entity was despawned — never matches a
 * live entity: the index may be reused, but only with a higher generation, so
 * the packed values differ.
 */
@JvmInline
value class Entity internal constructor(internal val packed: Long) {

    val index: Int get() = packed.toInt()
    val generation: Int get() = (packed ushr GENERATION_SHIFT).toInt()

    override fun toString(): String = "Entity($index v$generation)"

    companion object {
        private const val GENERATION_SHIFT = 32
        private const val INDEX_MASK = 0xFFFF_FFFFL

        internal fun of(index: Int, generation: Int): Entity =
            Entity((generation.toLong() shl GENERATION_SHIFT) or (index.toLong() and INDEX_MASK))
    }
}

/**
 * Hands out entity ids, recycling despawned indices with a bumped generation.
 *
 * [salt] (per-world, random) is XORed into the generation half of every
 * handed-out id (ADR 0033): a handle leaked across worlds carries the wrong
 * salt, so its unsalted generation mismatches and every lookup misses loudly
 * instead of aliasing another request's entity. Probabilistic (2⁻³² false
 * pass), zero size cost — the Entity stays one packed Long.
 *
 * Synchronized because isolated systems may reserve ids concurrently through
 * their command buffers (ADR 0011); allocation is rare enough per request that
 * lock contention is irrelevant here.
 */
internal class EntityAllocator(private val salt: Int = 0) {

    private val generations = ArrayList<Int>()
    private val freeIndices = ArrayDeque<Int>()

    @Synchronized
    fun allocate(): Entity {
        val recycled = freeIndices.removeFirstOrNull()
        if (recycled != null) return Entity.of(recycled, generations[recycled] xor salt)

        generations.add(0)
        return Entity.of(generations.size - 1, 0 xor salt)
    }

    @Synchronized
    fun free(entity: Entity) {
        if (!isCurrent(entity)) return
        generations[entity.index]++
        freeIndices.addLast(entity.index)
    }

    @Synchronized
    fun isCurrent(entity: Entity): Boolean {
        val unsalted = entity.generation xor salt
        return entity.index < generations.size && generations[entity.index] == unsalted
    }
}
