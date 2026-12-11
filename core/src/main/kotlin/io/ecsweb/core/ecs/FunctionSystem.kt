package io.ecsweb.core.ecs

import kotlin.reflect.KClass

/**
 * One matching entity as a system body sees it (ADR 0049). The contract is
 * [SystemContext]'s, with the entity filled in: reads go to the world,
 * writes go through the command buffer and land at the phase boundary.
 */
class EntityScope(val context: SystemContext, val entity: Entity) {

    /** Another component of this entity — null when absent, which is what "optional" means (ADR 0010). */
    inline fun <reified C : Component> get(): C? = context.world.get<C>(entity)

    fun attach(component: Component) {
        context.commands.attach(entity, component)
    }
}

/**
 * Runs [block] for every matching entity with its [A] already fetched — the
 * typed fetch ADR 0010 deferred. Class-based systems call it from `execute`;
 * it is what makes the filter's promise ("these entities have an A") usable
 * without a null check per system.
 */
inline fun <reified A : Component> SystemContext.each(block: EntityScope.(A) -> Unit) {
    for (entity in entities) {
        world.get<A>(entity)?.let { EntityScope(this, entity).block(it) }
    }
}

/**
 * A system written as a function (ADR 0049): the component type is stated
 * once and yields both the filter and the fetch.
 *
 * ```
 * fun greetingSystem(): System =
 *     system<GreetRequest>(ExecutionPhase.BUSINESS_LOGIC) { greet ->
 *         attach(GreetingResult("Hello", greet.name))
 *     }
 * ```
 *
 * [with] and [without] narrow the match further (markers, "not answered
 * yet"). The body runs once per matching entity — one today, many under a
 * shared world; it never assumes which. Systems that need private helpers
 * or a public type of their own stay classes and use [each].
 */
inline fun <reified A : Component> system(
    phase: ExecutionPhase,
    priority: Int = 0,
    with: Set<KClass<out Component>> = emptySet(),
    without: Set<KClass<out Component>> = emptySet(),
    noinline body: suspend EntityScope.(A) -> Unit,
): System = FunctionSystem(A::class, phase, priority, EntityFilter(with + A::class, without), body)

@PublishedApi
internal class FunctionSystem<A : Component>(
    private val type: KClass<A>,
    override val phase: ExecutionPhase,
    override val priority: Int,
    override val filter: EntityFilter,
    private val body: suspend EntityScope.(A) -> Unit,
) : System {

    /** `system<GreetingResult +JsonRequested -ErrorComponent>` — the filter is the only identity a lambda has. */
    val name: String = buildString {
        append("system<").append(type.simpleName ?: "?")
        (filter.with - type).forEach { append(" +").append(it.simpleName ?: "?") }
        filter.without.forEach { append(" -").append(it.simpleName ?: "?") }
        append('>')
    }

    override suspend fun execute(context: SystemContext) {
        for (entity in context.entities) {
            context.world.get(entity, type)?.let { EntityScope(context, entity).body(it) }
        }
    }
}

/** How a system is named in logs and the pipeline image (ADR 0045): its class, or its filter for a function system. */
val System.displayName: String
    get() = (this as? FunctionSystem<*>)?.name ?: this::class.simpleName ?: "anonymous system"
