package io.ecsweb.core.utils

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration

/**
 * Waits up to [timeout] for everything launched in [scope] to finish
 * (ADR 0023): each launched coroutine is a child of the scope's job, so the
 * supervision tree doubles as the in-flight registry. False means the
 * timeout won and work is still running — the caller cancels the scope next.
 *
 * [scope] is a parameter, not a receiver, on purpose: inside `runBlocking`
 * and `withTimeoutOrNull` the implicit receiver is *their* scope, so a bare
 * `coroutineContext` there would name the waiter's own (childless) job and
 * the drain would return at once (ADR 0050).
 */
internal fun awaitChildren(scope: CoroutineScope, timeout: Duration): Boolean {
    val inFlight = scope.coroutineContext.job.children.toList()
    return runBlocking { withTimeoutOrNull(timeout) { inFlight.joinAll() } != null }
}
