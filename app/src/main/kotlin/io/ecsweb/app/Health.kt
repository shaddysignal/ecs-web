package io.ecsweb.app

import io.ecsweb.core.ecs.Component
import io.ecsweb.core.ecs.EntityFilter
import io.ecsweb.core.ecs.ExecutionPhase
import io.ecsweb.core.ecs.System
import io.ecsweb.core.ecs.SystemContext
import io.ecsweb.core.http.jsonResponse
import kotlinx.serialization.Serializable

/** Marker payload — a route can attach a bare "this is that kind of request" flag. */
data object HealthRequest : Component

@Serializable
data class HealthDto(val status: String)

class HealthSystem : System {
    override val phase = ExecutionPhase.BUSINESS_LOGIC
    override val priority = 0
    override val filter = EntityFilter(with = setOf(HealthRequest::class))

    override suspend fun execute(context: SystemContext) {
        for (entity in context.entities) {
            context.commands.attach(entity, jsonResponse(HealthDto(status = "ok")))
        }
    }
}
