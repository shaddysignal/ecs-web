package io.ecsweb.app

import io.ecsweb.core.ecs.Component
import io.ecsweb.core.ecs.ExecutionPhase
import io.ecsweb.core.ecs.System
import io.ecsweb.core.ecs.system
import io.ecsweb.core.http.ErrorComponent
import io.ecsweb.core.http.HttpRequestComponent
import io.ecsweb.core.http.HttpStatus
import io.ecsweb.core.http.ResponseCookiesComponent
import io.ecsweb.core.http.auth.PrincipalComponent
import io.ecsweb.core.http.jsonResponse
import io.ecsweb.core.http.session.SessionComponent
import io.ecsweb.core.http.session.SessionStore
import io.ecsweb.core.http.session.SessionSystem
import kotlinx.serialization.Serializable
import java.util.UUID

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
fun loginSystem(sessions: SessionStore): System =
    system<HttpRequestComponent>(ExecutionPhase.BUSINESS_LOGIC, with = setOf(LoginRequest::class)) { request ->
        val name = request.formParam("name")
        if (name.isNullOrBlank()) {
            attach(ErrorComponent(HttpStatus.BAD_REQUEST, "Form field 'name' is required"))
        } else {
            val userId = UUID.randomUUID().toString()
            val sessionId = sessions.create(
                mapOf(SessionSystem.PRINCIPAL_ID to userId, SessionSystem.PRINCIPAL_NAME to name),
            )
            attach(ResponseCookiesComponent(listOf(SessionSystem.sessionCookie(sessionId))))
            attach(jsonResponse(UserDto(userId, name), HttpStatus.CREATED))
        }
    }

/**
 * GET /me — the route carries [io.ecsweb.core.http.auth.AuthRequired]; by
 * the time this runs, the guard has already 401'd anonymous requests.
 */
fun meSystem(): System =
    system<PrincipalComponent>(ExecutionPhase.BUSINESS_LOGIC, with = setOf(MeRequest::class)) { principal ->
        attach(jsonResponse(UserDto(principal.id, principal.name)))
    }

/**
 * POST /logout — revokes the server-side session (the store forgets it)
 * and expires the browser's cookie.
 */
fun logoutSystem(sessions: SessionStore): System =
    system<SessionComponent>(ExecutionPhase.BUSINESS_LOGIC, with = setOf(LogoutRequest::class)) { session ->
        sessions.delete(session.id)
        attach(ResponseCookiesComponent(listOf(SessionSystem.expiredSessionCookie())))
        attach(jsonResponse(mapOf("loggedOut" to "true")))
    }
