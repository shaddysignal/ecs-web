package io.ecsweb.examples.webhooks

import io.ecsweb.core.ecs.Component
import io.ecsweb.core.ecs.ExecutionPhase
import io.ecsweb.core.ecs.System
import io.ecsweb.core.ecs.system
import io.ecsweb.core.http.ErrorComponent
import io.ecsweb.core.http.HttpRequestComponent
import io.ecsweb.core.http.HttpResponseComponent
import io.ecsweb.core.http.HttpServer
import io.ecsweb.core.http.HttpStatus
import io.ecsweb.core.http.jsonResponse
import io.ecsweb.core.http.preset.standardPipeline
import io.ecsweb.core.http.routing.RouteMatchComponent
import io.ecsweb.core.work.BackgroundWorkers
import kotlinx.coroutines.delay
import org.slf4j.Logger
import org.slf4j.LoggerFactory
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

data object HookRequest : Component

/** Attached once the HMAC checks out — downstream trusts this, not headers. */
data class VerifiedHook(val source: String, val deliveryId: String, val payload: ByteArray) : Component

private const val SIMULATED_WORK_MILLIS = 100L
private val logger: Logger = LoggerFactory.getLogger("io.ecsweb.examples.webhooks")

/**
 * AUTHENTICATION-phase HMAC check over the RAW body bytes (ADR 0037's
 * payoff: signatures verify what was sent, not a re-encoding). Constant-time
 * compare via MessageDigest.isEqual.
 */
fun signatureVerifySystem(secrets: Map<String, String>): System =
    system<HttpRequestComponent>(ExecutionPhase.AUTHENTICATION, with = setOf(HookRequest::class)) { request ->
        attach(verify(secrets, get<RouteMatchComponent>()?.param("source"), request))
    }

private fun verify(secrets: Map<String, String>, source: String?, request: HttpRequestComponent): Component {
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

/** VALIDATION: webhook providers retry — the same delivery must ack 200 but not re-process. */
fun dedupSystem(): System {
    val seen = ConcurrentHashMap.newKeySet<String>() // state lives in the closure, as it did in the class
    return system<VerifiedHook>(ExecutionPhase.VALIDATION) { hook ->
        if (!seen.add("${hook.source}:${hook.deliveryId}")) {
            attach(jsonResponse(mapOf("status" to "duplicate")))
        }
    }
}

/**
 * Fast-ack: 202 now, process later. v0.9 (was audit note F-W1): "later" is
 * now the framework's [BackgroundWorkers] — bounded queue, drain-on-close.
 */
fun enqueueSystem(workers: BackgroundWorkers): System =
    system<VerifiedHook>(ExecutionPhase.BUSINESS_LOGIC, without = setOf(HttpResponseComponent::class)) { hook ->
        val outcome = if (workers.trySubmit { process(hook) }) {
            jsonResponse(mapOf("status" to "accepted"), HttpStatus.ACCEPTED)
        } else {
            // Backpressure surfaces as 503 — the provider will retry.
            ErrorComponent(HttpStatus.SERVICE_UNAVAILABLE, "Queue full, retry later")
        }
        attach(outcome)
    }

private suspend fun process(hook: VerifiedHook) {
    delay(SIMULATED_WORK_MILLIS) // stand-in for forwarding/processing
    logger.info("Processed {} delivery {} ({} bytes)", hook.source, hook.deliveryId, hook.payload.size)
}

private const val PORT = 8083

fun main() {
    val secrets = mapOf("github" to "s3cr3t") // demo; real apps read config

    // Outside-in lifecycles: the server closes first (drains requests → no
    // new submits), then workers drain their queue (ADR 0046).
    BackgroundWorkers().use { workers ->
        val pipeline = standardPipeline {
            routes { post("/hooks/{source}") { HookRequest } }
            systems(signatureVerifySystem(secrets), dedupSystem(), enqueueSystem(workers))
        }
        HttpServer(pipeline).use { server ->
            Runtime.getRuntime().addShutdownHook(Thread { server.close() })
            server.start(PORT)
        }
    }
}
