package io.ecsweb.core.http.routing

import io.ecsweb.core.ecs.Component
import io.ecsweb.core.ecs.Entity
import io.ecsweb.core.ecs.EntityFilter
import io.ecsweb.core.ecs.ExecutionPhase
import io.ecsweb.core.ecs.System
import io.ecsweb.core.ecs.SystemContext
import io.ecsweb.core.http.ErrorComponent
import io.ecsweb.core.http.HttpHeaders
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
    internal val method: HttpMethod,
    pattern: String,
    /**
     * Static markers attached alongside the payload (ADR 0042) — e.g.
     * `AuthRequired`, format markers. Third feature to want them; the auth
     * guard finally forced the API. Declared before [payload] so trailing
     * lambdas keep binding to the payload.
     */
    private val markers: List<Component> = emptyList(),
    private val payload: ((RouteMatchComponent) -> Component)? = null,
) {
    private val routePattern = RoutePattern(pattern)

    /** Exact-method match only — protocol fallbacks are router policy (ADR 0040). */
    internal fun match(method: HttpMethod, path: String): List<Component>? {
        if (method != this.method) return null
        val match = routePattern.match(path) ?: return null
        return listOfNotNull(match, payload?.invoke(match)) + markers
    }

    internal fun pathMatches(path: String): Boolean = routePattern.match(path) != null
}

/**
 * ROUTING-phase system: first matching route wins (registration order — put
 * specific routes before wildcard catch-alls). An unmatched request simply
 * stays without a [RouteMatchComponent]; answering it is [NotFoundSystem]'s
 * job, which the application registers explicitly — the framework never
 * sneaks systems into the pipeline.
 *
 * Method semantics (ADR 0038): a path that exists under *other* methods is
 * not a 404 — it's 405 with an `Allow` header (as error data, so renderers
 * negotiate its look); a plain OPTIONS to such a path answers 204 + Allow.
 *
 * Every spec behavior is default-on but declinable (ADR 0040) — correctness
 * is the default, not a cage. Matching is two-pass: exact-method routes win
 * over the HEAD→GET fallback regardless of registration order, so an
 * explicit `Route(HEAD, …)` is a first-class override, not an ordering
 * accident. `respondMethodNotAllowed = false` restores uniform 404s — the
 * stealth stance ADR 0029 takes for files, for apps that extend it to
 * routes.
 */
class RouterSystem(
    private val routes: List<Route>,
    override val priority: Int = 0,
    private val headFallsBackToGet: Boolean = true,
    private val respondMethodNotAllowed: Boolean = true,
    private val answerPlainOptions: Boolean = true,
) : System {
    override val phase = ExecutionPhase.ROUTING
    override val filter = EntityFilter(
        with = setOf(HttpRequestComponent::class),
        without = setOf(RouteMatchComponent::class, HttpResponseComponent::class),
    )

    override suspend fun execute(context: SystemContext) {
        for (entity in context.entities) {
            val request = context.world.get<HttpRequestComponent>(entity) ?: continue
            route(context, entity, request)
        }
    }

    private fun route(context: SystemContext, entity: Entity, request: HttpRequestComponent) {
        // Pass 1: exact method — an explicit route always wins (ADR 0040).
        // Pass 2: HEAD borrows GET routes (RFC 9110), unless declined.
        val matched = attachFirstMatch(context, entity, request.method, request.path) ||
            (
                headFallsBackToGet && request.method == HttpMethod.HEAD &&
                    attachFirstMatch(context, entity, HttpMethod.GET, request.path)
                )
        if (matched) return

        val allowedHere = if (respondMethodNotAllowed || answerPlainOptions) {
            routes.filter { it.pathMatches(request.path) }.mapTo(linkedSetOf()) { it.method.name }
        } else {
            emptySet() // both hatches declined → stay unrouted (stealth 404)
        }
        if (allowedHere.isEmpty()) return // truly unrouted — NotFoundSystem's territory

        val allow = allowHeaderValue(allowedHere)
        val isOptions = request.method == HttpMethod.OPTIONS
        when {
            isOptions && answerPlainOptions -> context.commands.attach(
                entity,
                HttpResponseComponent(status = HttpStatus.NO_CONTENT, headers = HttpHeaders.of("Allow" to allow)),
            )
            !isOptions && respondMethodNotAllowed -> context.commands.attach(
                entity,
                ErrorComponent(
                    status = HttpStatus.METHOD_NOT_ALLOWED,
                    message = "${request.method} not allowed for ${request.path} (allowed: $allow)",
                    headers = HttpHeaders.of("Allow" to allow),
                ),
            )
        }
    }

    private fun attachFirstMatch(
        context: SystemContext,
        entity: Entity,
        method: HttpMethod,
        path: String,
    ): Boolean {
        val components = routes.firstNotNullOfOrNull { it.match(method, path) } ?: return false
        components.forEach { context.commands.attach(entity, it) }
        return true
    }

    private fun allowHeaderValue(methods: Set<String>): String {
        val all = LinkedHashSet(methods)
        if (headFallsBackToGet && HttpMethod.GET.name in all) {
            all += HttpMethod.HEAD.name // GET implies HEAD only while the fallback is on
        }
        all += "OPTIONS"
        return all.joinToString(", ")
    }
}

/**
 * Declares 404 for requests no route claimed — as *data* (ADR 0036): it
 * attaches an [ErrorComponent], and whatever error renderers the app
 * registered (JSON, HTML, negotiated) present it like any other error.
 *
 * POST_PROCESSING, not RESPONSE, deliberately: the renderers live in
 * RESPONSE, and a same-phase attach would be invisible to them until the
 * barrier (the buffer-visibility rule, ADR 0011) — the error must be *on*
 * the entity before the RESPONSE phase starts. By then any BUSINESS_LOGIC
 * response is visible, so the `without` filter still yields to real answers.
 */
class NotFoundSystem(override val priority: Int = 0) : System {
    override val phase = ExecutionPhase.POST_PROCESSING
    override val filter = EntityFilter(
        with = setOf(HttpRequestComponent::class),
        without = setOf(RouteMatchComponent::class, HttpResponseComponent::class, ErrorComponent::class),
    )

    override suspend fun execute(context: SystemContext) {
        for (entity in context.entities) {
            val request = context.world.get<HttpRequestComponent>(entity) ?: continue
            context.commands.attach(
                entity,
                ErrorComponent(HttpStatus.NOT_FOUND, "Not Found: ${request.method} ${request.path}"),
            )
        }
    }
}
