package io.ecsweb.core.http

import io.ecsweb.core.ecs.Component

/**
 * When the request entered the pipeline (monotonic clock — durations only,
 * never wall time). Attached by [RequestProcessor] at spawn; consumed by
 * observability systems (ADR 0025).
 */
data class RequestTimingComponent(val startNanos: Long) : Component
