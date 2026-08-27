package io.ecsweb.core.http.auth

import io.ecsweb.core.ecs.Component
import io.ecsweb.core.ecs.EntityFilter
import io.ecsweb.core.ecs.ExecutionPhase
import io.ecsweb.core.ecs.System
import io.ecsweb.core.ecs.SystemContext
import io.ecsweb.core.http.ErrorComponent
import io.ecsweb.core.http.HttpStatus

/**
 * The authenticated identity, attached in the AUTHENTICATION phase by
 * whatever proved it (session, token, …). Downstream systems never care
 * *how* — they filter on this type (ADR 0042). The empty AUTHENTICATION
 * phase finally has its contract.
 */
data class PrincipalComponent(
    val id: String,
    val name: String,
) : Component

/**
 * Route marker: this route demands an authenticated principal. Attach via
 * the route's marker varargs: `get("/me", AuthRequired) { MeRequest }`.
 */
data object AuthRequired : Component

/**
 * VALIDATION-phase guard: any entity marked [AuthRequired] that reached
 * this phase without a [PrincipalComponent] gets a 401 as error data —
 * rendered by whatever error renderers the app registered, like every
 * other error (ADR 0036/0042).
 */
class AuthGuardSystem(override val priority: Int = 0) : System {
    override val phase = ExecutionPhase.VALIDATION
    override val filter = EntityFilter(
        with = setOf(AuthRequired::class),
        without = setOf(PrincipalComponent::class, ErrorComponent::class),
    )

    override suspend fun execute(context: SystemContext) {
        for (entity in context.entities) {
            context.commands.attach(
                entity,
                ErrorComponent(HttpStatus.UNAUTHORIZED, "Authentication required"),
            )
        }
    }
}
