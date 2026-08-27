package io.ecsweb.core.http

import io.ecsweb.core.ecs.EntityFilter
import io.ecsweb.core.ecs.ExecutionPhase
import io.ecsweb.core.ecs.System
import io.ecsweb.core.ecs.SystemContext
import org.slf4j.LoggerFactory

/**
 * Renders any [ErrorComponent] into a response via [renderer] (ADR 0022,
 * reshaped by ADR 0035: the render *format* is a constructor strategy, so the
 * slot and the format are independent).
 *
 * Default priority is [RENDER_LAST]: within the RESPONSE phase its command
 * buffer applies after everyone else's, so an error always wins over a
 * success response another system attached. Register additional instances
 * with a marker-narrowed [filter] and a priority above [RENDER_LAST] for
 * per-route/per-format rendering (ADR 0034) — no subclassing needed:
 *
 * ```
 * register(ErrorRenderingSystem())                                  // JSON default
 * register(ErrorRenderingSystem(
 *     priority = ErrorRenderingSystem.RENDER_LAST + 1_000,
 *     filter = EntityFilter(with = setOf(ErrorComponent::class, HtmlRequested::class)),
 *     renderer = ErrorRenderers.HTML,
 * ))
 * ```
 */
class ErrorRenderingSystem(
    override val priority: Int = RENDER_LAST,
    override val filter: EntityFilter = EntityFilter(with = setOf(ErrorComponent::class)),
    private val renderer: ErrorRenderer = ErrorRenderers.JSON,
) : System {
    override val phase = ExecutionPhase.RESPONSE

    override suspend fun execute(context: SystemContext) {
        for (entity in context.entities) {
            val error = context.world.get<ErrorComponent>(entity) ?: continue
            if (error.cause != null) {
                logger.warn("Request failed: {} {}", error.status, error.message, error.cause)
            }
            context.commands.attach(entity, renderer.render(error))
        }
    }

    companion object {
        /**
         * High but deliberately not Int.MAX_VALUE (ADR 0034): custom
         * marker-filtered renderers register *above* this so their buffers
         * apply after the default's — attach-replaces makes them win.
         */
        const val RENDER_LAST = 1_000_000
        private val logger = LoggerFactory.getLogger(ErrorRenderingSystem::class.java)
    }
}
