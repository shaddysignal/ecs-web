package io.ecsweb.core.http.routing

import io.ecsweb.core.ecs.Component

/**
 * The routing outcome, attached to the request entity (ADR 0018). Its presence
 * is what "this request was routed" *means* — [NotFoundSystem] filters on its
 * absence.
 */
data class RouteMatchComponent(
    /** Captured `{name}` segments, URL-path-decoded by the earlier request parse. */
    val pathParams: Map<String, String>,
    /** What a trailing `*` wildcard matched; empty for exact patterns. */
    val remainingPath: String,
) : Component {

    fun param(name: String): String? = pathParams[name]
}
