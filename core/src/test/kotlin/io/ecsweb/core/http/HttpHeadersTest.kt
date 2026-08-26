package io.ecsweb.core.http

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

internal class HttpHeadersTest {

    @Test
    fun `lookup is case-insensitive`() {
        val headers = HttpHeaders.of("Content-Type" to "text/plain")

        assertEquals("text/plain", headers["content-type"])
        assertEquals("text/plain", headers["CONTENT-TYPE"])
        assertTrue("cOnTeNt-TyPe" in headers)
    }

    @Test
    fun `repeated headers keep all values, get returns the first`() {
        val headers = HttpHeaders.of("Accept" to "text/html", "Accept" to "application/json")

        assertEquals("text/html", headers["accept"])
        assertEquals(listOf("text/html", "application/json"), headers.getAll("accept"))
    }

    @Test
    fun `missing header is null and empty list`() {
        assertNull(HttpHeaders.EMPTY["anything"])
        assertEquals(emptyList(), HttpHeaders.EMPTY.getAll("anything"))
    }
}
