package io.ecsweb.core.http.routing

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull

internal class RoutePatternTest {

    @Test
    fun `literal pattern matches exactly`() {
        val pattern = RoutePattern("/health")

        assertNotNull(pattern.match("/health"))
        assertNull(pattern.match("/health/deep"))
        assertNull(pattern.match("/healthz"))
        assertNull(pattern.match("/"))
    }

    @Test
    fun `root pattern matches root only`() {
        val pattern = RoutePattern("/")

        assertNotNull(pattern.match("/"))
        assertNull(pattern.match("/anything"))
    }

    @Test
    fun `params are captured by segment name`() {
        val match = RoutePattern("/users/{id}/orders/{orderId}").match("/users/42/orders/7")

        assertNotNull(match)
        assertEquals("42", match.param("id"))
        assertEquals("7", match.param("orderId"))
        assertEquals("", match.remainingPath)
        assertEquals("/users/{id}/orders/{orderId}", match.pattern, "match must carry the template")
    }

    @Test
    fun `param segment does not match across slashes`() {
        assertNull(RoutePattern("/users/{id}").match("/users/42/orders"))
        assertNull(RoutePattern("/users/{id}").match("/users"))
    }

    @Test
    fun `trailing wildcard captures the remaining path`() {
        val match = RoutePattern("/static/*").match("/static/css/app.css")

        assertNotNull(match)
        assertEquals("css/app.css", match.remainingPath)
    }

    @Test
    fun `wildcard also matches nothing remaining`() {
        val match = RoutePattern("/static/*").match("/static")

        assertNotNull(match)
        assertEquals("", match.remainingPath)
    }

    @Test
    fun `params and wildcard combine`() {
        val match = RoutePattern("/files/{bucket}/*").match("/files/img/2024/a.png")

        assertNotNull(match)
        assertEquals("img", match.param("bucket"))
        assertEquals("2024/a.png", match.remainingPath)
    }

    @Test
    fun `wildcard anywhere but last is rejected at construction`() {
        assertFailsWith<IllegalArgumentException> { RoutePattern("/static/*/deep") }
    }
}
