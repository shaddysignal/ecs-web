package io.ecsweb.examples.webhooks

import io.ecsweb.core.ecs.Component
import io.ecsweb.core.ecs.Entity
import io.ecsweb.core.ecs.EntityFilter
import io.ecsweb.core.ecs.ExecutionPhase
import io.ecsweb.core.ecs.System
import io.ecsweb.core.ecs.SystemContext
import io.ecsweb.core.http.ErrorComponent
import io.ecsweb.core.http.HttpRequestComponent
import io.ecsweb.core.http.HttpResponseComponent
import io.ecsweb.core.http.HttpServer
import io.ecsweb.core.http.HttpStatus
import io.ecsweb.core.http.jsonResponse
import io.ecsweb.core.http.preset.standardPipeline
import io.ecsweb.core.http.routing.RouteMatchComponent
import io.ecsweb.core.work.BackgroundWorkers
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.delay
import org.slf4j.LoggerFactory

data object HookRequest : Component

/** Attached once the HMAC checks out — downstream trusts this, not headers. */
data class VerifiedHook(val source: String, val deliveryId: String, val payload: ByteArray) : Component

/**
 * AUTHENTICATION-phase HMAC check over the RAW body bytes (ADR 0037's
 * payoff: signatures verify what was sent, not a re-encoding). Constant-time
 * compare via MessageDigest.isEqual.
 */
class SignatureVerifySystem(private val secrets: Map<String, String>) : System {
    override val phase = ExecutionPhase.AUTHENTICATION
    override val priority = 0
    override val filter = EntityFilter(with = setOf(HookRequest::class))

    override suspend fun execute(context: SystemContext) {
        for (entity in context.entities) {
            val request = context.world.get<HttpRequestComponent>(entity) ?: continue
            context.commands.attach(entity, verify(context, entity, request))
        }
    }

    private fun verify(context: SystemContext, entity: Entity, request: HttpRequestComponent): Component {
        val source = context.world.get<RouteMatchComponent>(entity)?.param("source")
        val secret = source?.let { secrets[it] }
            ?: return ErrorComponent(HttpStatus.NOT_FOUND, "Unknown hook source")
        val signature = request.headers["x-hook-signature"]
            ?: return ErrorComponent(HttpStatus.UNAUTHORIZED, "Missing signature")
        val expected = hmacHex(secret, request.body)
        // Constant-time: never let a comparison's timing leak the prefix.
        return if (MessageDigest.isEqual(expected.toByteArray(), signature.lowercase().toByteArray())) {
            VerifiedHook(source, request.headers["x-delivery-id"] ?: "unknown", request.body)
        } else {
            ErrorComponent(HttpStatus.UNAUTHORIZED, "Bad signature")
        }
    }

    private fun hmacHex(secret: String, payload: ByteArray): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(secret.toByteArray(), "HmacSHA256"))
        return mac.doFinal(payload).joinToString("") { "%02x".format(it) }
    }
}

/** VALIDATION: webhook providers retry — the same delivery must ack 200 but not re-process. */
class DedupSystem : System {
    override val phase = ExecutionPhase.VALIDATION
    override val priority = 0
    override val filter = EntityFilter(with = setOf(VerifiedHook::class))

    private val seen = ConcurrentHashMap.newKeySet<String>()

    override suspend fun execute(context: SystemContext) {
        for (entity in context.entities) {
            val hook = context.world.get<VerifiedHook>(entity) ?: continue
            if (!seen.add("${hook.source}:${hook.deliveryId}")) {
                context.commands.attach(entity, jsonResponse(mapOf("status" to "duplicate")))
            }
        }
    }
}

/**
 * Fast-ack: 202 now, process later. v0.9 (was audit note F-W1): "later" is
 * now the framework's [BackgroundWorkers] — bounded queue, drain-on-close.
 */
class EnqueueSystem(private val workers: BackgroundWorkers) : System {
    override val phase = ExecutionPhase.BUSINESS_LOGIC
    override val priority = 0
    override val filter = EntityFilter(
        with = setOf(VerifiedHook::class),
        without = setOf(HttpResponseComponent::class),
    )

    override suspend fun execute(context: SystemContext) {
        for (entity in context.entities) {
            val hook = context.world.get<VerifiedHook>(entity) ?: continue
            val queued = workers.trySubmit { process(hook) }
            val outcome = if (queued) {
                jsonResponse(mapOf("status" to "accepted"), HttpStatus.ACCEPTED)
            } else {
                // Backpressure surfaces as 503 — the provider will retry.
                ErrorComponent(HttpStatus.SERVICE_UNAVAILABLE, "Queue full, retry later")
            }
            context.commands.attach(entity, outcome)
        }
    }

    private suspend fun process(hook: VerifiedHook) {
        delay(SIMULATED_WORK_MILLIS) // stand-in for forwarding/processing
        logger.info("Processed {} delivery {} ({} bytes)", hook.source, hook.deliveryId, hook.payload.size)
    }

    private companion object {
        const val SIMULATED_WORK_MILLIS = 100L
        val logger = LoggerFactory.getLogger(EnqueueSystem::class.java)
    }
}

private const val PORT = 8083

fun main() {
    val secrets = mapOf("github" to "s3cr3t") // demo; real apps read config

    // Outside-in lifecycles: the server closes first (drains requests → no
    // new submits), then workers drain their queue (ADR 0046).
    BackgroundWorkers().use { workers ->
        val pipeline = standardPipeline {
            routes { post("/hooks/{source}") { HookRequest } }
            systems(SignatureVerifySystem(secrets), DedupSystem(), EnqueueSystem(workers))
        }
        HttpServer(pipeline).use { server ->
            Runtime.getRuntime().addShutdownHook(Thread { server.close() })
            server.start(PORT)
        }
    }
}
