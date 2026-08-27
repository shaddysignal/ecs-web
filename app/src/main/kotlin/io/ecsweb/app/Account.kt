package io.ecsweb.app

import io.ecsweb.core.ecs.Component
import io.ecsweb.core.ecs.EntityFilter
import io.ecsweb.core.ecs.ExecutionPhase
import io.ecsweb.core.ecs.System
import io.ecsweb.core.ecs.SystemContext
import io.ecsweb.core.http.ErrorComponent
import io.ecsweb.core.http.HttpRequestComponent
import io.ecsweb.core.http.HttpStatus
import io.ecsweb.core.http.ResponseCookiesComponent
import io.ecsweb.core.http.auth.PrincipalComponent
import io.ecsweb.core.http.jsonResponse
import io.ecsweb.core.http.session.SessionComponent
import io.ecsweb.core.http.session.SessionStore
import io.ecsweb.core.http.session.SessionSystem
import java.util.UUID
import kotlinx.serialization.Serializable

data object LoginRequest : Component
data object MeRequest : Component
data object LogoutRequest : Component

@Serializable
data class UserDto(val id: String, val name: String)

/**
 * POST /login with a form body (`name=...`) — demo-grade auth: any name is
 * accepted (a real app verifies credentials here). Creates a server-side
 * session and sets the cookie via [ResponseCookiesComponent].
 */
class LoginSystem(private val sessions: SessionStore) : System {
    override val phase = ExecutionPhase.BUSINESS_LOGIC
    override val priority = 0
    override val filter = EntityFilter(with = setOf(LoginRequest::class))

    override suspend fun execute(context: SystemContext) {
        for (entity in context.entities) {
            val request = context.world.get<HttpRequestComponent>(entity) ?: continue
            login(context, entity, request)
        }
    }

    private suspend fun login(
        context: SystemContext,
        entity: io.ecsweb.core.ecs.Entity,
        request: HttpRequestComponent,
    ) {
        val name = request.formParam("name")
        if (name.isNullOrBlank()) {
            context.commands.attach(
                entity,
                ErrorComponent(HttpStatus.BAD_REQUEST, "Form field 'name' is required"),
            )
            return
        }
        val userId = UUID.randomUUID().toString()
        val sessionId = sessions.create(
            mapOf(
                SessionSystem.PRINCIPAL_ID to userId,
                SessionSystem.PRINCIPAL_NAME to name,
            ),
        )
        context.commands.attach(
            entity,
            ResponseCookiesComponent(listOf(SessionSystem.sessionCookie(sessionId))),
        )
        context.commands.attach(entity, jsonResponse(UserDto(userId, name), HttpStatus.CREATED))
    }
}

/** GET /me — the route carries [io.ecsweb.core.http.auth.AuthRequired]; by
 * the time this runs, the guard has already 401'd anonymous requests. */
class MeSystem : System {
    override val phase = ExecutionPhase.BUSINESS_LOGIC
    override val priority = 0
    override val filter = EntityFilter(with = setOf(MeRequest::class, PrincipalComponent::class))

    override suspend fun execute(context: SystemContext) {
        for (entity in context.entities) {
            val principal = context.world.get<PrincipalComponent>(entity) ?: continue
            context.commands.attach(entity, jsonResponse(UserDto(principal.id, principal.name)))
        }
    }
}

/** POST /logout — revokes the server-side session (the store forgets it)
 * and expires the browser's cookie. */
class LogoutSystem(private val sessions: SessionStore) : System {
    override val phase = ExecutionPhase.BUSINESS_LOGIC
    override val priority = 0
    override val filter = EntityFilter(with = setOf(LogoutRequest::class, SessionComponent::class))

    override suspend fun execute(context: SystemContext) {
        for (entity in context.entities) {
            val session = context.world.get<SessionComponent>(entity) ?: continue
            sessions.delete(session.id)
            context.commands.attach(
                entity,
                ResponseCookiesComponent(listOf(SessionSystem.expiredSessionCookie())),
            )
            context.commands.attach(entity, jsonResponse(mapOf("loggedOut" to "true")))
        }
    }
}
