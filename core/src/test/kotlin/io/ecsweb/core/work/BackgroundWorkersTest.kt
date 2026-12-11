package io.ecsweb.core.work

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

internal class BackgroundWorkersTest {

    @Test
    fun `submitted work runs`() {
        val done = AtomicInteger()
        BackgroundWorkers().use { workers ->
            assertTrue(workers.trySubmit { done.incrementAndGet() })
            // close() drains before returning, so no sleep-and-hope needed.
        }
        assertEquals(1, done.get())
    }

    @Test
    fun `close drains everything already queued`() {
        val done = AtomicInteger()
        BackgroundWorkers(parallelism = 1).use { workers ->
            repeat(20) {
                assertTrue(
                    workers.trySubmit {
                        delay(5)
                        done.incrementAndGet()
                    }
                )
            }
        }
        assertEquals(20, done.get(), "close must finish queued work, not cancel it")
    }

    @Test
    fun `a full queue refuses instead of blocking`() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val workers = BackgroundWorkers(parallelism = 1, queueCapacity = 1)
        try {
            assertTrue(workers.trySubmit { gate.await() }) // occupies the worker
            // Give the worker a moment to take the first job off the queue.
            var queued = false
            var attempts = 0
            while (!queued && attempts < 50) {
                queued = workers.trySubmit { gate.await() }
                attempts++
                if (!queued) delay(10)
            }
            assertTrue(queued, "second job should fit the queue")
            assertFalse(workers.trySubmit { }, "third must be refused — bounded means bounded")
        } finally {
            gate.complete(Unit)
            workers.close()
        }
    }

    @Test
    fun `a failing job does not kill the worker loop`() {
        val done = AtomicInteger()
        BackgroundWorkers(parallelism = 1).use { workers ->
            assertTrue(workers.trySubmit { error("boom") })
            assertTrue(workers.trySubmit { done.incrementAndGet() })
        }
        assertEquals(1, done.get(), "the loop must survive a failed job")
    }

    @Test
    fun `submits after close are refused`() {
        val workers = BackgroundWorkers()
        workers.close()

        assertFalse(workers.trySubmit { })
    }
}
