package io.ecsweb.core.http

import io.ecsweb.core.ecs.Component
import io.netty.buffer.ByteBufUtil
import io.netty.handler.codec.http.FullHttpRequest
import io.netty.handler.codec.http.HttpUtil
import io.netty.handler.codec.http.QueryStringDecoder
import io.netty.handler.codec.http.cookie.ServerCookieDecoder
import java.nio.charset.Charset
import java.nio.charset.StandardCharsets

/**
 * The incoming HTTP request as a component on the request entity (ADR 0014).
 * Speaks only framework-own types (ADR 0021) — no transport library leaks.
 * Immutable; systems that derive new facts (route match, auth principal, …)
 * attach *new* components instead of editing this one.
 *
 * The body is bytes (ADR 0037, mirroring ADR 0028): request bodies *are*
 * bytes on the wire — decoding is opt-in via [bodyText], which honors the
 * request's declared charset. Not a data class: `ByteArray` breaks
 * structural equality (same reasoning as the response side).
 */
class HttpRequestComponent(
    val method: HttpMethod,
    val uri: String,
    /** URL-decoded path, without the query string. */
    val path: String,
    /** URL-decoded query parameters; a repeated key keeps all its values. */
    val queryParams: Map<String, List<String>>,
    val headers: HttpHeaders,
    val body: ByteArray,
) : Component {

    constructor(
        method: HttpMethod,
        uri: String,
        path: String,
        queryParams: Map<String, List<String>>,
        headers: HttpHeaders,
        body: String,
    ) : this(method, uri, path, queryParams, headers, body.encodeToByteArray())

    /**
     * The body decoded as text, honoring the charset the client declared in
     * `Content-Type` (UTF-8 when absent or unparseable) — ADR 0037.
     */
    val bodyText: String by lazy { String(body, declaredCharset()) }

    /** First value of [name], or null — the common single-value case. */
    fun queryParam(name: String): String? = queryParams[name]?.firstOrNull()

    /**
     * Cookies from the `Cookie` header, parsed lazily on first access
     * (ADR 0036) via Netty's decoder — cookie syntax is another thing not
     * worth hand-rolling (ADR 0014's rule). Duplicate names keep the first.
     */
    val cookies: Map<String, String> by lazy {
        headers["cookie"]
            ?.let { header ->
                ServerCookieDecoder.LAX.decode(header).associate { it.name() to it.value() }
            }
            ?: emptyMap()
    }

    fun cookie(name: String): String? = cookies[name]

    /**
     * Form fields when the body is `application/x-www-form-urlencoded`
     * (ADR 0041); empty for any other content type. Parsed lazily with the
     * same decoder the query string uses — form bodies *are* query strings.
     */
    val formParams: Map<String, List<String>> by lazy {
        val contentType = headers["content-type"] ?: return@lazy emptyMap()
        if (!contentType.startsWith("application/x-www-form-urlencoded")) return@lazy emptyMap()
        QueryStringDecoder(bodyText, false).parameters()
    }

    fun formParam(name: String): String? = formParams[name]?.firstOrNull()

    override fun toString(): String =
        "HttpRequestComponent($method $uri, ${body.size} body bytes)"

    @Suppress("SwallowedException") // an unknown charset falls back, by contract
    private fun declaredCharset(): Charset = try {
        headers["content-type"]
            ?.let { HttpUtil.getCharset(it, StandardCharsets.UTF_8) }
            ?: StandardCharsets.UTF_8
    } catch (e: IllegalArgumentException) {
        StandardCharsets.UTF_8
    }

    internal companion object {
        /**
         * Copies everything out of the Netty request into framework types.
         * Must be called on the event-loop thread *before* any async hop: the
         * underlying pooled ByteBuf is released when the handler returns
         * (ADR 0013).
         */
        fun from(request: FullHttpRequest): HttpRequestComponent {
            val decoder = QueryStringDecoder(request.uri())
            return HttpRequestComponent(
                method = HttpMethod(request.method().name()),
                uri = request.uri(),
                path = decoder.path(),
                queryParams = decoder.parameters(),
                headers = HttpHeaders.fromNetty(request.headers()),
                body = ByteBufUtil.getBytes(request.content()),
            )
        }
    }
}
