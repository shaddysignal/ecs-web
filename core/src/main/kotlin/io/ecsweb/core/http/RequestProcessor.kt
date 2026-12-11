package io.ecsweb.core.http

import io.ecsweb.core.ecs.Entity
import io.ecsweb.core.ecs.SystemPipeline
import io.ecsweb.core.ecs.World
import io.ecsweb.core.http.cors.CorsHeadersComponent
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import org.slf4j.LoggerFactory
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * Runs one request through the ECS: fresh [World], one request entity carrying
 * the [HttpRequestComponent], one pass of the [SystemPipeline], response read
 * back off the entity (ADR 0012: world-per-request).
 *
 * The pass runs under a deadline (ADR 0023): [withTimeout] cancels the
 * pipeline cooperatively at every suspension point, and the phase scope
 * (ADR 0004) cancels in-flight isolated systems with it.
 */
class RequestProcessor(
    private val pipeline: SystemPipeline,
    private val requestTimeout: Duration = DEFAULT_TIMEOUT,
) {

    suspend fun process(request: HttpRequestComponent, correlationId: String? = null): HttpResponseComponent {
        val world = World()
        // Arrival time is a transport *fact* about the request, like its URI —
        // provisioning it here isn't behavior sneaking out of systems (ADR 0025).
        val timing = RequestTimingComponent(startNanos = System.nanoTime())
        val entity = correlationId
            ?.let { world.spawn(request, timing, CorrelationIdComponent(it)) }
            ?: world.spawn(request, timing)

        return try {
            withTimeout(requestTimeout) { pipeline.execute(world) }

            // No response component after a full pipeline pass is a server-side
            // wiring gap (a router should have attached at least a 404), so 500.
            val response = world.get<HttpResponseComponent>(entity)
                ?: HttpResponseComponent(
                    status = HttpStatus.INTERNAL_SERVER_ERROR,
                    body = "No system produced a response for ${request.method} ${request.path}\n",
                )
            finalize(world, entity, response)
        } catch (e: TimeoutCancellationException) {
            // Catching the *timeout* subtype only: an external cancellation
            // (server shutdown) raises plain CancellationException, which must
            // — and does — propagate (ADR 0023).
            logger.warn(
                "Request exceeded {}: {} {} ({})",
                requestTimeout,
                request.method,
                request.path,
                e.message,
            )
            HttpResponseComponent(
                status = HttpStatus.SERVICE_UNAVAILABLE,
                body = "Request timed out\n",
            )
        }
    }

    /**
     * Cross-cutting response data — CORS grants (ADR 0039) and cookies
     * (ADR 0041) — applies to *whatever* the pipeline produced, errors and
     * 304s included, so it merges here where the final response is known.
     */
    private fun finalize(
        world: World,
        entity: Entity,
        response: HttpResponseComponent,
    ): HttpResponseComponent {
        val cors = world.get<CorsHeadersComponent>(entity)
        val extraCookies = world.get<ResponseCookiesComponent>(entity)
        if (cors == null && extraCookies == null) return response
        return HttpResponseComponent(
            status = response.status,
            contentType = response.contentType,
            body = response.body,
            headers = cors?.let { response.headers + it.headers } ?: response.headers,
            cookies = response.cookies + extraCookies?.cookies.orEmpty(),
        )
    }

    companion object {
        val DEFAULT_TIMEOUT: Duration = 10.seconds
        private val logger = LoggerFactory.getLogger(RequestProcessor::class.java)
    }
}
