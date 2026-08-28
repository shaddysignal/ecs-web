package io.ecsweb.core.http

import io.ecsweb.core.ecs.EntityFilter
import io.ecsweb.core.ecs.ExecutionPhase
import io.ecsweb.core.ecs.System
import io.ecsweb.core.ecs.SystemContext
import org.slf4j.LoggerFactory

/**
 * One line per request (ADR 0048): method, path, final status, duration.
 * OBSERVABILITY phase — the same settled-truth position as metrics
 * (ADR 0025); correlation ids arrive via the MDC (ADR 0020), so the log
 * pattern's `%X{requestId}` ties lines to traces for free.
 *
 * [sink] is injectable for tests; production uses the `access` logger, so
 * logback config can route or silence it independently.
 */
class AccessLogSystem(
    override val priority: Int = 0,
    private val sink: (String) -> Unit = { logger.info(it) },
) : System {
    override val phase = ExecutionPhase.OBSERVABILITY
    override val filter = EntityFilter(
        with = setOf(HttpRequestComponent::class, RequestTimingComponent::class),
    )

    override suspend fun execute(context: SystemContext) {
        for (entity in context.entities) {
            val request = context.world.get<HttpRequestComponent>(entity) ?: continue
            val timing = context.world.get<RequestTimingComponent>(entity)
            val status = context.world.get<HttpResponseComponent>(entity)?.status?.code ?: UNKNOWN_STATUS
            val micros = timing?.let { (java.lang.System.nanoTime() - it.startNanos) / NANOS_PER_MICRO }
            sink("${request.method} ${request.path} $status ${micros ?: "?"}µs")
        }
    }

    companion object {
        private const val UNKNOWN_STATUS = 500
        private const val NANOS_PER_MICRO = 1_000L
        private val logger = LoggerFactory.getLogger("access")
    }
}
