package io.ecsweb.core.http.routing

import io.ecsweb.core.ecs.Component
import io.ecsweb.core.ecs.EntityFilter
import io.ecsweb.core.ecs.ExecutionPhase
import io.ecsweb.core.ecs.System
import io.ecsweb.core.ecs.SystemContext
import io.ecsweb.core.http.HttpMethod
import io.ecsweb.core.http.HttpRequestComponent
import io.ecsweb.core.http.HttpResponseComponent
import io.ecsweb.core.http.HttpStatus

/**
 * One route: method + pattern + an optional payload-component factory.
 *
 * Routes deliberately have no handler (ADR 0018): a match *attaches
 * components* — always the [RouteMatchComponent], plus whatever [payload]
 * builds from it (typically a typed "do X" component like `GreetRequest`).
 * Business systems then declare interest the ECS way: a filter on that type.
 */
class Route(
    private val method: HttpMethod,
    pattern: String,
    private val payload: ((RouteMatchComponent) -> Component)? = null,
) {
    private val routePattern = RoutePattern(pattern)

    internal fun match(method: HttpMethod, path: String): List<Component>? {
        if (this.method != method) return null
        val match = routePattern.match(path) ?: return null
        return listOfNotNull(match, payload?.invoke(match))
    }
}

/**
 * ROUTING-phase system: first matching route wins (registration order — put
 * specific routes before wildcard catch-alls). An unmatched request simply
 * stays without a [RouteMatchComponent]; answering it is [NotFoundSystem]'s
 * job, which the application registers explicitly — the framework never
 * sneaks systems into the pipeline.
 */
class RouterSystem(
    private val routes: List<Route>,
    override val priority: Int = 0,
) : System {
    override val phase = ExecutionPhase.ROUTING
    override val filter = EntityFilter(
        with = setOf(HttpRequestComponent::class),
        without = setOf(RouteMatchComponent::class),
    )

    override suspend fun execute(context: SystemContext) {
        for (entity in context.entities) {
            val request = context.world.get<HttpRequestComponent>(entity) ?: continue
            val components = routes.firstNotNullOfOrNull { it.match(request.method, request.path) }
            components?.forEach { context.commands.attach(entity, it) }
        }
    }
}

/**
 * Answers 404 for requests no route claimed. Runs in RESPONSE with default
 * priority; its filter (`without` RouteMatch and Response) makes it a no-op
 * whenever anyone else took responsibility.
 */
class NotFoundSystem(override val priority: Int = 0) : System {
    override val phase = ExecutionPhase.RESPONSE
    override val filter = EntityFilter(
        with = setOf(HttpRequestComponent::class),
        without = setOf(RouteMatchComponent::class, HttpResponseComponent::class),
    )

    override suspend fun execute(context: SystemContext) {
        for (entity in context.entities) {
            val request = context.world.get<HttpRequestComponent>(entity) ?: continue
            context.commands.attach(
                entity,
                HttpResponseComponent(
                    status = HttpStatus.NOT_FOUND,
                    body = "Not Found: ${request.method} ${request.path}\n",
                ),
            )
        }
    }
}
