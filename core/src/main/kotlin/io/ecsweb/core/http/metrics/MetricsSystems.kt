package io.ecsweb.core.http.metrics

import io.ecsweb.core.ecs.Component
import io.ecsweb.core.ecs.EntityFilter
import io.ecsweb.core.ecs.ExecutionPhase
import io.ecsweb.core.ecs.System
import io.ecsweb.core.ecs.SystemContext
import io.ecsweb.core.http.HttpRequestComponent
import io.ecsweb.core.http.HttpResponseComponent
import io.ecsweb.core.http.HttpStatus
import io.ecsweb.core.http.RequestTimingComponent
import io.ecsweb.core.http.jsonResponse
import io.ecsweb.core.http.routing.RouteMatchComponent

/**
 * Records one measurement per request into [registry] (ADR 0025).
 * OBSERVABILITY phase: the RESPONSE buffers have applied at the phase
 * barrier, so the response read here is the final one — error renders
 * included. Observability is an ordinary filtered system; that's the
 * framework's thesis doing observability's job.
 */
class MetricsRecordingSystem(private val registry: MetricsRegistry) : System {
    override val phase = ExecutionPhase.OBSERVABILITY
    override val priority = 0
    override val filter = EntityFilter(
        with = setOf(HttpRequestComponent::class, RequestTimingComponent::class),
    )

    override suspend fun execute(context: SystemContext) {
        for (entity in context.entities) {
            // Both guaranteed by the filter; the null-check is belt and braces.
            val request = context.world.get<HttpRequestComponent>(entity)
            val timing = context.world.get<RequestTimingComponent>(entity)
            if (request == null || timing == null) continue
            val route = context.world.get<RouteMatchComponent>(entity)?.pattern ?: UNMATCHED_ROUTE
            val status = context.world.get<HttpResponseComponent>(entity)?.status
                ?: HttpStatus.INTERNAL_SERVER_ERROR // the processor's no-response fallback
            // Qualified: io.ecsweb.core.ecs.System shadows java.lang.System here.
            val duration = java.lang.System.nanoTime() - timing.startNanos
            registry.record(request.method, route, status, duration)
        }
    }

    companion object {
        /** One bounded label for everything no route claimed — never the raw path. */
        const val UNMATCHED_ROUTE = "(unmatched)"
    }
}

/** Route payload for a metrics endpoint: `get("/metrics") { MetricsRequest }`. */
data object MetricsRequest : Component

/** Serves the registry snapshot as JSON. Registered by the app, like any system. */
class MetricsEndpointSystem(private val registry: MetricsRegistry) : System {
    override val phase = ExecutionPhase.BUSINESS_LOGIC
    override val priority = 0
    override val filter = EntityFilter(with = setOf(MetricsRequest::class))

    override suspend fun execute(context: SystemContext) {
        for (entity in context.entities) {
            context.commands.attach(entity, jsonResponse(registry.snapshot()))
        }
    }
}
