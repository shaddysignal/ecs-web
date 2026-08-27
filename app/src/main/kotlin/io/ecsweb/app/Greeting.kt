package io.ecsweb.app

import io.ecsweb.core.ecs.Component
import io.ecsweb.core.ecs.EntityFilter
import io.ecsweb.core.ecs.ExecutionPhase
import io.ecsweb.core.ecs.System
import io.ecsweb.core.ecs.SystemContext
import io.ecsweb.core.http.ErrorComponent
import io.ecsweb.core.http.HttpRequestComponent
import io.ecsweb.core.http.HttpResponseComponent
import io.ecsweb.core.http.HttpStatus
import io.ecsweb.core.http.jsonBodyOrNull
import io.ecsweb.core.http.jsonResponse
import kotlinx.serialization.Serializable

/** Attached by the router when a greet route matches — a typed "do X" request. */
data class GreetRequest(val name: String) : Component

/** Same intent, JSON flavor, for the /api route. */
data class ApiGreetRequest(val name: String) : Component

@Serializable
data class GreetingDto(val greeting: String, val name: String)

/** Feature systems never see URLs — they filter on the typed component. */
class GreetingSystem : System {
    override val phase = ExecutionPhase.BUSINESS_LOGIC
    override val priority = 0
    override val filter = EntityFilter(with = setOf(GreetRequest::class))

    override suspend fun execute(context: SystemContext) {
        for (entity in context.entities) {
            val greet = context.world.get<GreetRequest>(entity) ?: continue
            context.commands.attach(entity, HttpResponseComponent(body = "Hello, ${greet.name}!\n"))
        }
    }
}

class ApiGreetingSystem : System {
    override val phase = ExecutionPhase.BUSINESS_LOGIC
    override val priority = 0
    override val filter = EntityFilter(with = setOf(ApiGreetRequest::class))

    override suspend fun execute(context: SystemContext) {
        for (entity in context.entities) {
            val greet = context.world.get<ApiGreetRequest>(entity) ?: continue
            context.commands.attach(entity, jsonResponse(GreetingDto("Hello", greet.name)))
        }
    }
}

/** Marker for POST /api/greet — the name arrives in the JSON body, not the path. */
data object CreateGreeting : Component

@Serializable
data class CreateGreetingDto(val name: String)

/**
 * Demonstrates the v0.2 failure path: malformed body → ErrorComponent → 400
 * rendered by ErrorRenderingSystem; the system itself never throws for
 * client mistakes (ADR 0022).
 */
class CreateGreetingSystem : System {
    override val phase = ExecutionPhase.BUSINESS_LOGIC
    override val priority = 0
    override val filter = EntityFilter(with = setOf(CreateGreeting::class))

    override suspend fun execute(context: SystemContext) {
        for (entity in context.entities) {
            val request = context.world.get<HttpRequestComponent>(entity) ?: continue
            val outcome = when (val dto = request.jsonBodyOrNull<CreateGreetingDto>()) {
                null -> ErrorComponent(HttpStatus.BAD_REQUEST, """Body must be JSON like {"name":"..."}""")
                else -> jsonResponse(GreetingDto("Hello", dto.name), HttpStatus.CREATED)
            }
            context.commands.attach(entity, outcome)
        }
    }
}
