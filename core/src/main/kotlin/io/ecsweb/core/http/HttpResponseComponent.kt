package io.ecsweb.core.http

import io.ecsweb.core.ecs.Component

/**
 * The response to send, attached to the request entity by whichever system
 * decides the outcome (ADR 0014). Attaching a new one replaces the previous
 * (one-component-per-type rule, ADR 0008) — later phases can overrule earlier
 * ones, e.g. an error page overwriting a half-built success response.
 */
data class HttpResponseComponent(
    val status: HttpStatus = HttpStatus.OK,
    val contentType: String = "text/plain; charset=utf-8",
    val body: String = "",
    /**
     * Extra response headers (cookies, cache-control, Location…). The
     * [contentType] field and the correlation id header always win over
     * entries here — the transport writes them last (ADR 0024).
     */
    val headers: HttpHeaders = HttpHeaders.EMPTY,
) : Component
