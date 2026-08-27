package io.ecsweb.core.http

import io.ecsweb.core.ecs.Component
import io.netty.handler.codec.http.FullHttpRequest
import io.netty.handler.codec.http.QueryStringDecoder
import io.netty.handler.codec.http.cookie.ServerCookieDecoder
import java.nio.charset.StandardCharsets

/**
 * The incoming HTTP request as a component on the request entity (ADR 0014).
 * Speaks only framework-own types (ADR 0021) — no transport library leaks.
 * Immutable; systems that derive new facts (route match, auth principal, …)
 * attach *new* components instead of editing this one.
 */
data class HttpRequestComponent(
    val method: HttpMethod,
    val uri: String,
    /** URL-decoded path, without the query string. */
    val path: String,
    /** URL-decoded query parameters; a repeated key keeps all its values. */
    val queryParams: Map<String, List<String>>,
    val headers: HttpHeaders,
    val body: String,
) : Component {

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
                body = request.content().toString(StandardCharsets.UTF_8),
            )
        }
    }
}
