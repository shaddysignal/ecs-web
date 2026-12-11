package io.ecsweb.core.http.metrics

import io.ecsweb.core.http.HttpMethod
import io.ecsweb.core.http.HttpStatus
import kotlinx.serialization.Serializable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.LongAdder

/**
 * In-process request metrics, keyed by (method, route template, status)
 * — ADR 0025. Route *templates* keep label cardinality bounded: a million
 * different `/users/{id}` hits are one series, not a million.
 *
 * Concurrency: many worlds record in parallel. [LongAdder] over [AtomicLong]
 * for the hot counters — adders shard their state across cells under
 * contention and only pay a sum at snapshot time, which is exactly the
 * write-often/read-rarely shape of metrics.
 */
class MetricsRegistry {

    private data class Key(val method: String, val route: String, val status: Int)

    private class Stats {
        val count = LongAdder()
        val totalNanos = LongAdder()
        val maxNanos = AtomicLong()
    }

    private val stats = ConcurrentHashMap<Key, Stats>()

    fun record(method: HttpMethod, route: String, status: HttpStatus, durationNanos: Long) {
        val entry = stats.computeIfAbsent(Key(method.name, route, status.code)) { Stats() }
        entry.count.increment()
        entry.totalNanos.add(durationNanos)
        entry.maxNanos.accumulateAndGet(durationNanos, ::maxOf)
    }

    /** A weakly-consistent point-in-time view — fine for metrics, by design. */
    fun snapshot(): List<RouteMetric> = stats.map { (key, s) ->
        val count = s.count.sum()
        RouteMetric(
            method = key.method,
            route = key.route,
            status = key.status,
            count = count,
            totalMillis = s.totalNanos.sum() / NANOS_PER_MILLI,
            maxMillis = s.maxNanos.get() / NANOS_PER_MILLI,
        )
    }.sortedWith(compareBy({ it.route }, { it.method }, { it.status }))

    private companion object {
        const val NANOS_PER_MILLI = 1_000_000.0
    }
}

@Serializable
data class RouteMetric(
    val method: String,
    val route: String,
    val status: Int,
    val count: Long,
    val totalMillis: Double,
    val maxMillis: Double,
)
