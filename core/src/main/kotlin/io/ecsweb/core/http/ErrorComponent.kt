package io.ecsweb.core.http

import io.ecsweb.core.ecs.Component

/**
 * A domain failure as data (ADR 0022): systems attach this instead of
 * throwing when the *request* is at fault or a lookup legitimately fails —
 * malformed body, validation error, missing resource. Exceptions remain the
 * channel for *defects* (ADR 0011's fail-fast path stays intact).
 *
 * [ErrorRenderingSystem] turns it into the response; running last, it
 * overrules any half-built success response (one-per-type replacement,
 * ADR 0008).
 */
data class ErrorComponent(
    val status: HttpStatus,
    val message: String,
    /** Logged, never rendered — stack traces don't belong in responses. */
    val cause: Throwable? = null,
) : Component
