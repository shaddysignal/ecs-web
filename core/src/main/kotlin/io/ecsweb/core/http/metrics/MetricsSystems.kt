package io.ecsweb.core.http.metrics

import io.ecsweb.core.ecs.Component
import io.ecsweb.core.ecs.EntityFilter
import io.ecsweb.core.ecs.ExecutionPhase
import io.ecsweb.core.ecs.System
import io.ecsweb.core.ecs.SystemContext
import io.ecsweb.core.ecs.each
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
    override val filter = EntityFilter(
        with = setOf(HttpRequestComponent::class, RequestTimingComponent::class),
    )

    override suspend fun execute(context: SystemContext) = context.each<RequestTimingComponent> { timing ->
        val request = get<HttpRequestComponent>() ?: return@each
        val route = get<RouteMatchComponent>()?.pattern ?: UNMATCHED_ROUTE
        val status = get<HttpResponseComponent>()?.status
            ?: HttpStatus.INTERNAL_SERVER_ERROR // the processor's no-response fallback
        // Qualified: io.ecsweb.core.ecs.System shadows java.lang.System here.
        registry.record(request.method, route, status, java.lang.System.nanoTime() - timing.startNanos)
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
    override val filter = EntityFilter(with = setOf(MetricsRequest::class))

    override suspend fun execute(context: SystemContext) = context.each<MetricsRequest> {
        attach(jsonResponse(registry.snapshot()))
    }
}
