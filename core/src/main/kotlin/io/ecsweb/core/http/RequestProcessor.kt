package io.ecsweb.core.http

import io.ecsweb.core.ecs.SystemPipeline
import io.ecsweb.core.ecs.World

/**
 * Runs one request through the ECS: fresh [World], one request entity carrying
 * the [HttpRequestComponent], one pass of the [SystemPipeline], response read
 * back off the entity (ADR 0012: world-per-request).
 */
class RequestProcessor(private val pipeline: SystemPipeline) {

    suspend fun process(request: HttpRequestComponent, correlationId: String? = null): HttpResponseComponent {
        val world = World()
        val entity = correlationId
            ?.let { world.spawn(request, CorrelationIdComponent(it)) }
            ?: world.spawn(request)

        pipeline.execute(world)

        // No response component after a full pipeline pass is a server-side
        // wiring gap (a router should have attached at least a 404), so 500.
        return world.get<HttpResponseComponent>(entity)
            ?: HttpResponseComponent(
                status = HttpStatus.INTERNAL_SERVER_ERROR,
                body = "No system produced a response for ${request.method} ${request.path}\n",
            )
    }
}
