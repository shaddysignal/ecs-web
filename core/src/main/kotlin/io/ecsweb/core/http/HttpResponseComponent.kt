package io.ecsweb.core.http

import io.ecsweb.core.ecs.Component

/**
 * The response to send, attached to the request entity by whichever system
 * decides the outcome (ADR 0014). Attaching a new one replaces the previous
 * (one-component-per-type rule, ADR 0008) — later phases can overrule earlier
 * ones, e.g. an error page overwriting a half-built success response.
 *
 * The body is a sealed [ResponseBody] (ADR 0031); the [String] and
 * [ByteArray] constructors keep the common in-memory cases terse.
 */
class HttpResponseComponent(
    val status: HttpStatus = HttpStatus.OK,
    val contentType: String = "text/plain; charset=utf-8",
    val body: ResponseBody = ResponseBody.EMPTY,
    val headers: HttpHeaders = HttpHeaders.EMPTY,
    /** Encoded by the transport as one `Set-Cookie` line each (ADR 0041). */
    val cookies: List<ResponseCookie> = emptyList(),
) : Component {

    constructor(
        status: HttpStatus = HttpStatus.OK,
        contentType: String = "text/plain; charset=utf-8",
        body: String,
        headers: HttpHeaders = HttpHeaders.EMPTY,
        cookies: List<ResponseCookie> = emptyList(),
    ) : this(status, contentType, ResponseBody.Bytes(body.encodeToByteArray()), headers, cookies)

    constructor(
        status: HttpStatus = HttpStatus.OK,
        contentType: String = "text/plain; charset=utf-8",
        body: ByteArray,
        headers: HttpHeaders = HttpHeaders.EMPTY,
        cookies: List<ResponseCookie> = emptyList(),
    ) : this(status, contentType, ResponseBody.Bytes(body), headers, cookies)

    /** In-memory body decoded as UTF-8. Only valid for [ResponseBody.Bytes]. */
    val bodyText: String
        get() = when (body) {
            is ResponseBody.Bytes -> body.bytes.decodeToString()
            is ResponseBody.FileBody -> error("bodyText is undefined for a file body (${body.path})")
            is ResponseBody.Chunks -> error("bodyText is undefined for a streaming body")
        }

    override fun toString(): String =
        "HttpResponseComponent(status=$status, contentType=$contentType, ${body.sizeBytes} body bytes)"
}
