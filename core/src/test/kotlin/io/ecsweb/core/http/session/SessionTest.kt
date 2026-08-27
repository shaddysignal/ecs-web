package io.ecsweb.core.http.session

import io.ecsweb.core.ecs.Component
import io.ecsweb.core.ecs.EntityFilter
import io.ecsweb.core.ecs.ExecutionPhase
import io.ecsweb.core.ecs.System
import io.ecsweb.core.ecs.SystemContext
import io.ecsweb.core.ecs.SystemPipeline
import io.ecsweb.core.http.ErrorRenderingSystem
import io.ecsweb.core.http.HttpHeaders
import io.ecsweb.core.http.HttpStatus
import io.ecsweb.core.http.RequestProcessor
import io.ecsweb.core.http.auth.AuthGuardSystem
import io.ecsweb.core.http.auth.AuthRequired
import io.ecsweb.core.http.auth.PrincipalComponent
import io.ecsweb.core.http.jsonResponse
import io.ecsweb.core.http.routing.NotFoundSystem
import io.ecsweb.core.http.routing.RouterSystem
import io.ecsweb.core.http.routing.routes
import io.ecsweb.core.http.testRequest
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private data object WhoAmI : Component

private class WhoAmISystem : System {
    override val phase = ExecutionPhase.BUSINESS_LOGIC
    override val priority = 0
    override val filter = EntityFilter(with = setOf(WhoAmI::class, PrincipalComponent::class))
    override suspend fun execute(context: SystemContext) {
        for (entity in context.entities) {
            val principal = context.world.get<PrincipalComponent>(entity) ?: continue
            context.commands.attach(entity, jsonResponse(mapOf("name" to principal.name)))
        }
    }
}

internal class SessionTest {

    private fun processor(store: SessionStore): RequestProcessor {
        val pipeline = SystemPipeline().apply {
            register(RouterSystem(routes { get("/whoami", AuthRequired) { WhoAmI } }))
            register(SessionSystem(store))
            register(AuthGuardSystem())
            register(WhoAmISystem())
            register(ErrorRenderingSystem())
            register(NotFoundSystem())
        }
        return RequestProcessor(pipeline)
    }

    private fun requestWithSession(id: String) =
        testRequest("/whoami", headers = HttpHeaders.of("Cookie" to "${SessionSystem.COOKIE_NAME}=$id"))

    @Test
    fun `a stored session authenticates the request`() = runBlocking {
        val store = InMemorySessionStore()
        val id = store.create(
            mapOf(SessionSystem.PRINCIPAL_ID to "u1", SessionSystem.PRINCIPAL_NAME to "Ann"),
        )

        val response = processor(store).process(requestWithSession(id))

        assertEquals(HttpStatus.OK, response.status)
        assertTrue(""""name":"Ann"""" in response.bodyText)
    }

    @Test
    fun `no session cookie means 401 on guarded routes`() = runBlocking {
        val response = processor(InMemorySessionStore()).process(testRequest("/whoami"))

        assertEquals(HttpStatus.UNAUTHORIZED, response.status)
    }

    @Test
    fun `an unknown session id means 401, not an error`() = runBlocking {
        val response = processor(InMemorySessionStore()).process(requestWithSession("forged-id"))

        assertEquals(HttpStatus.UNAUTHORIZED, response.status)
    }

    @Test
    fun `a revoked session stops authenticating immediately`() = runBlocking {
        val store = InMemorySessionStore()
        val id = store.create(mapOf(SessionSystem.PRINCIPAL_ID to "u1"))
        val processor = processor(store)

        assertEquals(HttpStatus.OK, processor.process(requestWithSession(id)).status)
        store.delete(id) // the server-side model's whole point (ADR 0042)
        assertEquals(HttpStatus.UNAUTHORIZED, processor.process(requestWithSession(id)).status)
    }

    @Test
    fun `sessions expire after their ttl`() = runBlocking {
        val store = InMemorySessionStore(ttl = 50.milliseconds)
        val id = store.create(mapOf(SessionSystem.PRINCIPAL_ID to "u1"))

        delay(120)

        assertNull(store.load(id), "expired sessions must not load")
    }

    @Test
    fun `session ids are unguessable-grade`() = runBlocking {
        val store = InMemorySessionStore()
        val ids = List(100) { store.create(emptyMap()) }

        assertEquals(100, ids.toSet().size, "ids must be unique")
        assertTrue(ids.all { it.length >= 20 }, "128-bit ids encode to 22 base64url chars")
    }

    @Test
    fun `a session without principal keys attaches no principal`() = runBlocking {
        val store = InMemorySessionStore()
        val id = store.create(mapOf("cart" to "3 items")) // anonymous session

        val response = processor(store).process(requestWithSession(id))

        assertEquals(HttpStatus.UNAUTHORIZED, response.status, "session ≠ authentication")
        assertNotNull(store.load(id), "the session itself is still valid")
    }
}
