package io.ecsweb.core.work

import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.slf4j.LoggerFactory

/**
 * Work that outlives the request (ADR 0046, audit P2): a bounded queue fed
 * from systems, drained by a worker pool with a real shutdown story —
 * `close()` stops intake, lets workers finish everything already queued
 * (bounded by [drainTimeout]), then cancels stragglers. The same drain
 * shape as `HttpServer.close()` (ADR 0023).
 *
 * Standalone and composable (user-selected over server-owned): compose
 * lifecycles outside-in so the server stops producing before workers stop
 * consuming —
 *
 * ```
 * BackgroundWorkers().use { workers ->
 *     HttpServer(pipeline).use { it.start(8080) }
 * } // server drained first → no new submits → queue drains → workers stop
 * ```
 */
class BackgroundWorkers(
    parallelism: Int = DEFAULT_PARALLELISM,
    queueCapacity: Int = DEFAULT_QUEUE_CAPACITY,
    private val drainTimeout: Duration = DEFAULT_DRAIN_TIMEOUT,
) : AutoCloseable {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val queue = Channel<suspend () -> Unit>(queueCapacity)

    init {
        repeat(parallelism) {
            scope.launch {
                for (job in queue) runJob(job) // completes when the closed queue empties
            }
        }
    }

    /**
     * False when the queue is full or the workers are closed — the caller
     * decides the backpressure answer (a webhook receiver answers 503 and
     * lets the provider retry).
     */
    fun trySubmit(job: suspend () -> Unit): Boolean = queue.trySend(job).isSuccess

    override fun close() {
        queue.close() // stop intake; buffered jobs still get consumed
        val drained = runBlocking {
            withTimeoutOrNull(drainTimeout) {
                scope.coroutineContext.job.children.toList().joinAll()
                true
            }
        } ?: false
        if (!drained) {
            logger.warn("Background drain exceeded {}; cancelling remaining work", drainTimeout)
        }
        scope.cancel()
    }

    private suspend fun runJob(job: suspend () -> Unit) {
        try {
            job()
        } catch (e: CancellationException) {
            throw e
        } catch (@Suppress("TooGenericExceptionCaught") e: Exception) {
            // Boundary catch-all: one failed job must not kill the worker loop.
            logger.error("Background job failed", e)
        }
    }

    companion object {
        const val DEFAULT_PARALLELISM = 2
        const val DEFAULT_QUEUE_CAPACITY = 256
        val DEFAULT_DRAIN_TIMEOUT: Duration = 15.seconds
        private val logger = LoggerFactory.getLogger(BackgroundWorkers::class.java)
    }
}
