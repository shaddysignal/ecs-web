package io.ecsweb.core.http

import io.ecsweb.core.ecs.Component

/**
 * The response to send, attached to the request entity by whichever system
 * decides the outcome (ADR 0014). Attaching a new one replaces the previous
 * (one-component-per-type rule, ADR 0008) — later phases can overrule earlier
 * ones, e.g. an error page overwriting a half-built success response.
 *
 * The body is bytes (ADR 0028) — HTTP bodies *are* bytes; text is the special
 * case, served by the [String] constructor and [bodyText]. Deliberately not a
 * data class: `ByteArray` breaks structural equality, and component identity
 * comparison was never part of the contract.
 */
class HttpResponseComponent(
    val status: HttpStatus = HttpStatus.OK,
    val contentType: String = "text/plain; charset=utf-8",
    val body: ByteArray = EMPTY_BODY,
    val headers: HttpHeaders = HttpHeaders.EMPTY,
) : Component {

    constructor(
        status: HttpStatus = HttpStatus.OK,
        contentType: String = "text/plain; charset=utf-8",
        body: String,
        headers: HttpHeaders = HttpHeaders.EMPTY,
    ) : this(status, contentType, body.encodeToByteArray(), headers)

    /** The body decoded as UTF-8 — for text responses and assertions. */
    val bodyText: String get() = body.decodeToString()

    override fun toString(): String =
        "HttpResponseComponent(status=$status, contentType=$contentType, ${body.size} body bytes)"

    private companion object {
        val EMPTY_BODY = ByteArray(0)
    }
}
