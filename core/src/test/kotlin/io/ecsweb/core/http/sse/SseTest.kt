package io.ecsweb.core.http.sse

import kotlin.test.Test
import kotlin.test.assertEquals

internal class SseTest {

    @Test
    fun `a full event encodes all fields in spec order`() {
        val event = SseEvent(data = "hello", event = "greeting", id = "7", retryMillis = 1500)

        assertEquals("id: 7\nevent: greeting\nretry: 1500\ndata: hello\n\n", event.encode())
    }

    @Test
    fun `multi-line data becomes one data line each`() {
        assertEquals("data: a\ndata: b\n\n", SseEvent(data = "a\nb").encode())
    }

    @Test
    fun `a comment event carries no data lines`() {
        assertEquals(": keepalive\n\n", SseEvent.keepAlive().encode())
    }
}
