package io.ecsweb.core.ecs

import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlin.reflect.KClass

/**
 * A unit of pipeline logic. Systems are the framework's open extension point —
 * applications implement this interface freely (deliberately *not* sealed:
 * sealed hierarchies are for closed sets the compiler can enumerate).
 *
 * A system declares *what* it needs ([filter]) and *when* it runs
 * ([phase], [priority]); the scheduler decides the rest.
 */
interface System {
    val phase: ExecutionPhase

    /** Order within the phase, ascending. Most systems don't care — hence the default. */
    val priority: Int
        get() = 0

    val filter: EntityFilter
        get() = EntityFilter.ANY

    /**
     * An isolated system promises it has no data dependency on other systems
     * in its phase, so the pipeline may run it concurrently with them.
     * Currently trust-based; see ADR 0004 for the plan to infer this.
     */
    val isolated: Boolean
        get() = false

    /**
     * [SystemContext.entities] already match [filter]. Read the world through
     * [SystemContext.world]; request mutations through [SystemContext.commands].
     */
    suspend fun execute(context: SystemContext)
}

/** Everything a system may touch during one execution (ADR 0011). */
class SystemContext(
    val world: World,
    /** The entities matching the system's filter, queried at phase start. */
    val entities: List<Entity>,
    /** Deferred mutations; applied at the phase boundary. */
    val commands: EntityCommands,
)

/**
 * Declares which component *types* an entity must have ([with]) or must not
 * have ([without]) for a system to process it (ADR 0010).
 *
 * There is deliberately no `optional`: optional components never affect which
 * entities match — a system reads them with `context.world.get<C>(entity)`,
 * which is already nullable.
 */
class EntityFilter(
    val with: Set<KClass<out Component>> = emptySet(),
    val without: Set<KClass<out Component>> = emptySet(),
) {
    companion object {
        /** Matches every live entity. */
        val ANY = EntityFilter()
    }
}

enum class ExecutionPhase {
    PRE_ROUTING,
    ROUTING,
    AUTHENTICATION,
    VALIDATION,
    BUSINESS_LOGIC,
    DATABASE,
    POST_PROCESSING,
    RESPONSE,

    /**
     * Observation only (metrics, audit, tracing). RESPONSE's command buffers
     * apply at the RESPONSE→OBSERVABILITY barrier, so systems here see the
     * *final* response — including one rendered last-moment by
     * ErrorRenderingSystem (ADR 0025). By convention systems here read and
     * record; they don't attach response components.
     */
    OBSERVABILITY
}

class SystemPipeline {
    private val phases = ExecutionPhase.entries.associateWith { mutableListOf<System>() }

    fun register(system: System) {
        val systems = phases.getValue(system.phase)
        systems.add(system)
        // Registration happens once at startup, so re-sorting here is cheap and
        // keeps execution free of ordering work.
        systems.sortBy { it.priority }
    }

    /** All registered systems in execution order — for validation and debug imaging (ADR 0045). */
    fun registered(): List<System> = ExecutionPhase.entries.flatMap { phases.getValue(it) }

    /**
     * Runs all phases in order. Errors are fail-fast (ADR 0011): a throwing
     * system cancels concurrent siblings in its phase, the phase's command
     * buffers are discarded unapplied, and the exception propagates to the
     * caller — mapping failures to a response is the transport layer's job.
     */
    suspend fun execute(world: World) {
        for (phase in ExecutionPhase.entries) {
            val buffers = mutableListOf<EntityCommands>()
            // coroutineScope is the phase barrier: isolated systems launched here
            // are joined before buffers apply and the next phase starts.
            coroutineScope {
                for (system in phases.getValue(phase)) {
                    val commands = EntityCommands(world)
                    buffers += commands
                    if (system.isolated) {
                        launch { system.execute(SystemContext(world, world.query(system.filter), commands)) }
                    } else {
                        system.execute(SystemContext(world, world.query(system.filter), commands))
                    }
                }
            }
            buffers.forEach { it.apply() }
        }
    }
}
