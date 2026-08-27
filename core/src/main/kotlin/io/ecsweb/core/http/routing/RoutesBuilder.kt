package io.ecsweb.core.http.routing

import io.ecsweb.core.ecs.Component
import io.ecsweb.core.http.HttpMethod

/**
 * DSL sugar over route lists (ADR 0024) — no new semantics, only shape:
 * everything here compiles down to the same `List<Route>` the constructor
 * takes, so ordering (first match wins) and payload factories behave exactly
 * as in ADR 0018.
 *
 * ```
 * routes {
 *     get("/health") { HealthRequest }
 *     group("/api") {
 *         get("/users/{id}") { UserLookup(it.param("id")!!) }
 *     }
 * }
 * ```
 */
fun routes(configure: RoutesBuilder.() -> Unit): List<Route> =
    RoutesBuilder().apply(configure).build()

class RoutesBuilder internal constructor(private val prefix: String = "") {

    private val routes = mutableListOf<Route>()

    fun get(pattern: String, payload: ((RouteMatchComponent) -> Component)? = null) =
        route(HttpMethod.GET, pattern, payload)

    fun post(pattern: String, payload: ((RouteMatchComponent) -> Component)? = null) =
        route(HttpMethod.POST, pattern, payload)

    fun put(pattern: String, payload: ((RouteMatchComponent) -> Component)? = null) =
        route(HttpMethod.PUT, pattern, payload)

    fun delete(pattern: String, payload: ((RouteMatchComponent) -> Component)? = null) =
        route(HttpMethod.DELETE, pattern, payload)

    fun patch(pattern: String, payload: ((RouteMatchComponent) -> Component)? = null) =
        route(HttpMethod.PATCH, pattern, payload)

    fun route(method: HttpMethod, pattern: String, payload: ((RouteMatchComponent) -> Component)? = null) {
        routes += Route(method, prefix + pattern, payload)
    }

    /** Nested routes share [groupPrefix]; groups nest arbitrarily. */
    fun group(groupPrefix: String, configure: RoutesBuilder.() -> Unit) {
        routes += RoutesBuilder(prefix + groupPrefix).apply(configure).build()
    }

    internal fun build(): List<Route> = routes.toList()
}
