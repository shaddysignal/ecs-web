package io.ecsweb.core.http.preset

import io.ecsweb.core.ecs.EntityFilter
import io.ecsweb.core.ecs.System
import io.ecsweb.core.ecs.SystemPipeline
import io.ecsweb.core.ecs.displayName
import io.ecsweb.core.http.AccessLogSystem
import io.ecsweb.core.http.ErrorComponent
import io.ecsweb.core.http.ErrorRenderer
import io.ecsweb.core.http.ErrorRenderers
import io.ecsweb.core.http.ErrorRenderingSystem
import io.ecsweb.core.http.auth.AuthGuardSystem
import io.ecsweb.core.http.cors.CorsPolicy
import io.ecsweb.core.http.cors.CorsSystem
import io.ecsweb.core.http.metrics.MetricsRecordingSystem
import io.ecsweb.core.http.metrics.MetricsRegistry
import io.ecsweb.core.http.render.FormatNegotiationSystem
import io.ecsweb.core.http.render.HtmlRequested
import io.ecsweb.core.http.routing.NotFoundSystem
import io.ecsweb.core.http.routing.RouterSystem
import io.ecsweb.core.http.routing.RoutesBuilder
import io.ecsweb.core.http.session.SessionStore
import io.ecsweb.core.http.session.SessionSystem
import org.slf4j.LoggerFactory
import io.ecsweb.core.http.routing.routes as buildRoutes

/** The named, individually-overridable pieces of a standard pipeline (ADR 0045). */
enum class PipelineSlot {
    CORS, NEGOTIATION, ROUTER, SESSION, AUTH_GUARD,
    ERROR_RENDERING, HTML_ERROR_RENDERING, NOT_FOUND, METRICS_RECORDING, ACCESS_LOG,
}

data class PipelineReport(
    /** Slots whose default was swapped for a user system. */
    val replaced: List<PipelineSlot>,
    /** Slots deliberately removed (`replace(slot, null)`). */
    val removed: List<PipelineSlot>,
    /** Structural errors — `standardPipeline` refuses to build over these. */
    val problems: List<String>,
    /** The whole pipeline, phase by phase — logged at debug, kept for tooling. */
    val image: String,
)

class StandardPipelineResult(val pipeline: SystemPipeline, val report: PipelineReport)

/**
 * The standard pipeline (ADR 0045, audit P1): defaults in canonical order,
 * each *slot* individually overridable or removable — targeted overrides
 * instead of reciting the whole wiring liturgy. Validation names what was
 * replaced, what was removed, and what's structurally missing; the full
 * pipeline image lands in the debug log.
 */
fun standardPipeline(configure: StandardPipelineBuilder.() -> Unit): SystemPipeline {
    val result = buildStandardPipeline(configure)
    val report = result.report
    check(report.problems.isEmpty()) {
        "standardPipeline refused to build:\n" + report.problems.joinToString("\n") { " - $it" }
    }
    if (report.replaced.isNotEmpty()) logger.info("Pipeline slots replaced: {}", report.replaced)
    if (report.removed.isNotEmpty()) logger.info("Pipeline slots removed: {}", report.removed)
    logger.debug("Pipeline image:\n{}", report.image)
    return result.pipeline
}

/** [standardPipeline] without the throw/logging — report in hand, for tests and tooling. */
fun buildStandardPipeline(configure: StandardPipelineBuilder.() -> Unit): StandardPipelineResult =
    StandardPipelineBuilder().apply(configure).build()

/**
 * Standalone structural validation for hand-wired pipelines (audit P1):
 * catches at boot what otherwise surfaces as per-request 500s.
 */
fun validateHttpPipeline(pipeline: SystemPipeline): List<String> {
    val systems = pipeline.registered()
    val problems = mutableListOf<String>()
    if (systems.none { ErrorComponent::class in it.filter.with }) {
        problems += NO_ERROR_RENDERER
    }
    if (systems.any { it is RouterSystem } && systems.none { it is NotFoundSystem }) {
        problems += ROUTER_WITHOUT_NOT_FOUND
    }
    return problems
}

private const val NO_ERROR_RENDERER =
    "No system filters on ErrorComponent — domain errors will surface as 500s"
private const val ROUTER_WITHOUT_NOT_FOUND =
    "RouterSystem registered without a NotFoundSystem — unrouted requests will surface as 500s"

private val logger = LoggerFactory.getLogger("io.ecsweb.core.http.preset.StandardPipeline")

class StandardPipelineBuilder internal constructor() {

    /** Opt-in slots — assigning enables the default system for that concern. */
    var cors: CorsPolicy? = null
    var negotiation: Boolean = false
    var sessions: SessionStore? = null
    var metrics: MetricsRegistry? = null
    var accessLog: Boolean = false

    /** Format of the default error renderer (the slot itself is always present). */
    var errorRenderer: ErrorRenderer = ErrorRenderers.JSON

    private var routesConfigure: (RoutesBuilder.() -> Unit)? = null
    private val userSystems = mutableListOf<System>()
    private val overrides = LinkedHashMap<PipelineSlot, System?>()

    fun routes(configure: RoutesBuilder.() -> Unit) {
        routesConfigure = configure
    }

    fun systems(vararg systems: System) {
        userSystems += systems
    }

    /** Targeted override: swap one slot's default ([system]) or remove it (null). */
    fun replace(slot: PipelineSlot, system: System?) {
        overrides[slot] = system
    }

    internal fun build(): StandardPipelineResult {
        val slots = defaults()
        val problems = mutableListOf<String>()
        val replaced = mutableListOf<PipelineSlot>()
        val removed = mutableListOf<PipelineSlot>()
        for ((slot, system) in overrides) {
            when {
                slot !in slots ->
                    problems += "Override for $slot, but this configuration does not enable that slot"
                system == null -> {
                    slots[slot] = null
                    removed += slot
                }
                else -> {
                    slots[slot] = system
                    replaced += slot
                }
            }
        }

        val pipeline = SystemPipeline()
        val slotBySystem = HashMap<System, PipelineSlot>()
        for ((slot, system) in slots) {
            if (system != null) {
                pipeline.register(system)
                slotBySystem[system] = slot
            }
        }
        userSystems.forEach(pipeline::register)

        problems += validateHttpPipeline(pipeline).filterNot { problem ->
            // An overridden slot is the app's responsibility either way: a
            // removal is a decision (ADR 0040's spirit), a replacement fills
            // the slot with something validation can't recognise by class
            // (ADR 0050) — neither is "missing".
            (problem == NO_ERROR_RENDERER && PipelineSlot.ERROR_RENDERING in overrides) ||
                (problem == ROUTER_WITHOUT_NOT_FOUND && PipelineSlot.NOT_FOUND in overrides)
        }

        val report = PipelineReport(replaced, removed, problems, image(pipeline, slotBySystem))
        return StandardPipelineResult(pipeline, report)
    }

    private fun defaults(): LinkedHashMap<PipelineSlot, System?> {
        val slots = LinkedHashMap<PipelineSlot, System?>()
        cors?.let { slots[PipelineSlot.CORS] = CorsSystem(it) }
        if (negotiation) slots[PipelineSlot.NEGOTIATION] = FormatNegotiationSystem()
        routesConfigure?.let { slots[PipelineSlot.ROUTER] = RouterSystem(buildRoutes(it)) }
        sessions?.let { store ->
            slots[PipelineSlot.SESSION] = SessionSystem(store)
            slots[PipelineSlot.AUTH_GUARD] = AuthGuardSystem()
        }
        slots[PipelineSlot.ERROR_RENDERING] = ErrorRenderingSystem(renderer = errorRenderer)
        if (negotiation) {
            slots[PipelineSlot.HTML_ERROR_RENDERING] = ErrorRenderingSystem(
                priority = ErrorRenderingSystem.RENDER_LAST + HTML_RENDERER_HEADROOM,
                filter = EntityFilter(with = setOf(ErrorComponent::class, HtmlRequested::class)),
                renderer = ErrorRenderers.HTML,
            )
        }
        slots[PipelineSlot.NOT_FOUND] = NotFoundSystem()
        metrics?.let { slots[PipelineSlot.METRICS_RECORDING] = MetricsRecordingSystem(it) }
        if (accessLog) slots[PipelineSlot.ACCESS_LOG] = AccessLogSystem()
        return slots
    }

    private fun image(pipeline: SystemPipeline, slotBySystem: Map<System, PipelineSlot>): String =
        buildString {
            for (system in pipeline.registered()) {
                val slot = slotBySystem[system]?.let { " [slot: $it]" }.orEmpty()
                appendLine("${system.phase} p=${system.priority} ${system.displayName}$slot")
            }
        }.trimEnd()

    private companion object {
        const val HTML_RENDERER_HEADROOM = 1_000
    }
}
