package io.ecsweb.core.http.sse

import io.ecsweb.core.http.HttpHeaders
import io.ecsweb.core.http.HttpResponseComponent
import io.ecsweb.core.http.ResponseBody
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * One Server-Sent Event (ADR 0048). Multi-line [data] is split into one
 * `data:` line each, per the SSE spec. A [comment] event (`: text`) carries
 * no data — its use is the keep-alive heartbeat: the wire idle timeout
 * (ADR 0043) kills connections with no traffic, so a quiet stream should
 * emit [SseEvent.keepAlive] more often than the server's `idleTimeout`.
 */
data class SseEvent(
    val data: String = "",
    val event: String? = null,
    val id: String? = null,
    val retryMillis: Long? = null,
    val comment: String? = null,
) {
    fun encode(): String = buildString {
        comment?.let { append(": ").append(it).append('\n') }
        id?.let { append("id: ").append(it).append('\n') }
        event?.let { append("event: ").append(it).append('\n') }
        retryMillis?.let { append("retry: ").append(it).append('\n') }
        if (comment == null) {
            data.split('\n').forEach { line -> append("data: ").append(line).append('\n') }
        }
        append('\n')
    }

    companion object {
        fun keepAlive(): SseEvent = SseEvent(comment = "keepalive")
    }
}

/**
 * An SSE response: `text/event-stream`, uncacheable, streaming the encoded
 * [events]. The flow is collected by the transport after the pipeline — a
 * client disconnect cancels it (write your producers cancellation-aware).
 */
fun sseResponse(events: Flow<SseEvent>): HttpResponseComponent = HttpResponseComponent(
    contentType = "text/event-stream",
    body = ResponseBody.Chunks(events.map { it.encode().encodeToByteArray() }),
    headers = HttpHeaders.of("Cache-Control" to "no-store"),
)
