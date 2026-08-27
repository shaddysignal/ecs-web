package io.ecsweb.core.http


import kotlin.test.Test
import kotlin.test.assertEquals

internal class JsonSupportTest {

    @Test
    fun `serializes the value with json content type`() {
        // Map serializers are built in — no @Serializable needed for the test.
        val response = jsonResponse(mapOf("greeting" to "Hello"))

        assertEquals("""{"greeting":"Hello"}""", response.bodyText)
        assertEquals(JSON_CONTENT_TYPE, response.contentType)
        assertEquals(HttpStatus.OK, response.status)
    }

    @Test
    fun `status can be overridden`() {
        val response = jsonResponse(mapOf("error" to "nope"), HttpStatus.BAD_REQUEST)

        assertEquals(HttpStatus.BAD_REQUEST, response.status)
    }
}
