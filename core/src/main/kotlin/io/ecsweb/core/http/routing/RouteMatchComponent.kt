package io.ecsweb.core.http.routing

import io.ecsweb.core.ecs.Component

/**
 * The routing outcome, attached to the request entity (ADR 0018). Its presence
 * is what "this request was routed" *means* — [NotFoundSystem] filters on its
 * absence.
 */
data class RouteMatchComponent(
    /**
     * The route's *template* (`/users/{id}`), not the concrete path. This is
     * what metrics label by — raw paths are unbounded-cardinality (ADR 0025).
     */
    val pattern: String,
    /** Captured `{name}` segments, URL-path-decoded by the earlier request parse. */
    val pathParams: Map<String, String>,
    /** What a trailing `*` wildcard matched; empty for exact patterns. */
    val remainingPath: String,
) : Component {

    fun param(name: String): String? = pathParams[name]

    /** Typed access (audit P4): null for absent *or* non-numeric params — callers 404. */
    fun long(name: String): Long? = pathParams[name]?.toLongOrNull()

    fun int(name: String): Int? = pathParams[name]?.toIntOrNull()
}
