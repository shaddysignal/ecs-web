package io.ecsweb.core.http

/**
 * Framework-own HTTP method (ADR 0021): applications never touch Netty types.
 *
 * A value class over the method name rather than an enum: HTTP allows custom
 * methods, so the set isn't closed — and at runtime this is just a String.
 * Equality is by name (methods are case-sensitive per RFC 9110; the constants
 * are the canonical uppercase forms).
 */
@JvmInline
value class HttpMethod(val name: String) {

    override fun toString(): String = name

    companion object {
        val GET = HttpMethod("GET")
        val HEAD = HttpMethod("HEAD")
        val POST = HttpMethod("POST")
        val PUT = HttpMethod("PUT")
        val DELETE = HttpMethod("DELETE")
        val PATCH = HttpMethod("PATCH")
        val OPTIONS = HttpMethod("OPTIONS")
        val TRACE = HttpMethod("TRACE")
    }
}
