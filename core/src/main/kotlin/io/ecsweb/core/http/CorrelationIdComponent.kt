package io.ecsweb.core.http

import io.ecsweb.core.ecs.Component

/**
 * The request's correlation id (ADR 0020) — an *external* identity: it appears
 * in logs and response headers and may arrive from an upstream gateway.
 * Deliberately not the entity id (ADR 0007 draws exactly this line: internal
 * ids are generational indices; anything leaving the process is a component).
 */
data class CorrelationIdComponent(val id: String) : Component
