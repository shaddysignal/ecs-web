package io.ecsweb.core.http.session

import io.ecsweb.core.ecs.Component
import io.ecsweb.core.ecs.EntityFilter
import io.ecsweb.core.ecs.ExecutionPhase
import io.ecsweb.core.ecs.System
import io.ecsweb.core.ecs.SystemContext
import io.ecsweb.core.http.HttpRequestComponent
import io.ecsweb.core.http.ResponseCookie
import io.ecsweb.core.http.auth.PrincipalComponent
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

/**
 * Server-side session storage (ADR 0042, user-selected): the cookie carries
 * only an opaque random id; data lives behind this interface, so sessions
 * are individually revocable and a Redis/DB store is one implementation
 * swap away.
 */
interface SessionStore {
    /** Creates a session, returns its id. */
    suspend fun create(data: Map<String, String>): String

    /** Null for unknown or expired ids. */
    suspend fun load(id: String): Map<String, String>?

    suspend fun save(id: String, data: Map<String, String>)

    suspend fun delete(id: String)
}

/**
 * In-memory store with sliding expiry. Ids are 128-bit `SecureRandom`
 * values — unguessable is the entire security model of an opaque session id.
 * Expired entries are dropped on access; there is no background sweep
 * (documented trade: bounded staleness, zero threads).
 */
class InMemorySessionStore(
    private val ttl: Duration = 30.minutes,
) : SessionStore {

    private class Entry(val data: Map<String, String>, @Volatile var expiresAt: Long)

    private val sessions = ConcurrentHashMap<String, Entry>()
    private val random = SecureRandom()

    override suspend fun create(data: Map<String, String>): String {
        val bytes = ByteArray(ID_BYTES)
        random.nextBytes(bytes)
        val id = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
        sessions[id] = Entry(data, now() + ttl.inWholeMilliseconds)
        return id
    }

    override suspend fun load(id: String): Map<String, String>? {
        val entry = sessions[id] ?: return null
        if (entry.expiresAt < now()) {
            sessions.remove(id)
            return null
        }
        entry.expiresAt = now() + ttl.inWholeMilliseconds // sliding expiry
        return entry.data
    }

    override suspend fun save(id: String, data: Map<String, String>) {
        sessions[id] = Entry(data, now() + ttl.inWholeMilliseconds)
    }

    override suspend fun delete(id: String) {
        sessions.remove(id)
    }

    private fun now(): Long = java.lang.System.currentTimeMillis()

    private companion object {
        const val ID_BYTES = 16
    }
}

/** The request's live session, attached by [SessionSystem]. */
data class SessionComponent(val id: String, val data: Map<String, String>) : Component

/**
 * AUTHENTICATION-phase system: resolves the session cookie against the
 * store; if the session carries a principal (the [PRINCIPAL_ID]/
 * [PRINCIPAL_NAME] convention), attaches [PrincipalComponent] too — which
 * is what `AuthGuardSystem` and business filters key on (ADR 0042).
 */
class SessionSystem(
    private val store: SessionStore,
    override val priority: Int = 0,
) : System {
    override val phase = ExecutionPhase.AUTHENTICATION
    override val filter = EntityFilter(with = setOf(HttpRequestComponent::class))

    override suspend fun execute(context: SystemContext) {
        for (entity in context.entities) {
            val request = context.world.get<HttpRequestComponent>(entity) ?: continue
            resolveSession(context, entity, request)
        }
    }

    private suspend fun resolveSession(
        context: SystemContext,
        entity: io.ecsweb.core.ecs.Entity,
        request: HttpRequestComponent,
    ) {
        val sessionId = request.cookie(COOKIE_NAME) ?: return
        val data = store.load(sessionId) ?: return

        context.commands.attach(entity, SessionComponent(sessionId, data))
        val principalId = data[PRINCIPAL_ID]
        if (principalId != null) {
            context.commands.attach(
                entity,
                PrincipalComponent(principalId, data[PRINCIPAL_NAME] ?: principalId),
            )
        }
    }

    companion object {
        const val COOKIE_NAME = "ECSSESSION"
        const val PRINCIPAL_ID = "principal.id"
        const val PRINCIPAL_NAME = "principal.name"

        /** The session cookie for [sessionId] — HttpOnly, Lax, session-lived. */
        fun sessionCookie(sessionId: String): ResponseCookie =
            ResponseCookie(COOKIE_NAME, sessionId)

        /** A Max-Age=0 cookie: the browser deletes its copy (logout). */
        fun expiredSessionCookie(): ResponseCookie =
            ResponseCookie(COOKIE_NAME, "", maxAgeSeconds = 0)
    }
}
