package io.ecsweb.core.http

import io.ecsweb.core.ecs.EntityFilter
import io.ecsweb.core.ecs.ExecutionPhase
import io.ecsweb.core.ecs.System
import io.ecsweb.core.ecs.SystemContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.slf4j.LoggerFactory

/**
 * Renders any [ErrorComponent] into a JSON error response (ADR 0022).
 *
 * Default priority is [RENDER_LAST]: within the RESPONSE phase its command
 * buffer applies after everyone else's, so an error always wins over a
 * success response another system attached — with no special mechanism
 * beyond attach-replaces (ADR 0008/0014).
 *
 * Registered by the application like any system; the framework never sneaks
 * systems into a pipeline (ADR 0018).
 */
class ErrorRenderingSystem(
    override val priority: Int = RENDER_LAST,
) : System {
    override val phase = ExecutionPhase.RESPONSE
    override val filter = EntityFilter(with = setOf(ErrorComponent::class))

    override suspend fun execute(context: SystemContext) {
        for (entity in context.entities) {
            val error = context.world.get<ErrorComponent>(entity) ?: continue
            if (error.cause != null) {
                logger.warn("Request failed: {} {}", error.status, error.message, error.cause)
            }
            val body = buildJsonObject {
                put("status", error.status.code)
                put("message", error.message)
            }
            context.commands.attach(entity, jsonResponse(body, error.status))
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
