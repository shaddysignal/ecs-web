package io.ecsweb.core.http

/**
 * Framework-own HTTP status (ADR 0021). Just the code — reason phrases are a
 * wire detail the transport adapter fills in when encoding.
 */
@JvmInline
value class HttpStatus(val code: Int) {

    val isSuccess: Boolean get() = code in SUCCESS_RANGE

    override fun toString(): String = code.toString()

    companion object {
        val OK = HttpStatus(200)
        val CREATED = HttpStatus(201)
        val ACCEPTED = HttpStatus(202)
        val NO_CONTENT = HttpStatus(204)
        val MOVED_PERMANENTLY = HttpStatus(301)
        val FOUND = HttpStatus(302)
        val NOT_MODIFIED = HttpStatus(304)
        val BAD_REQUEST = HttpStatus(400)
        val UNAUTHORIZED = HttpStatus(401)
        val FORBIDDEN = HttpStatus(403)
        val NOT_FOUND = HttpStatus(404)
        val METHOD_NOT_ALLOWED = HttpStatus(405)
        val CONFLICT = HttpStatus(409)
        val PAYLOAD_TOO_LARGE = HttpStatus(413)
        val UNPROCESSABLE_ENTITY = HttpStatus(422)
        val TOO_MANY_REQUESTS = HttpStatus(429)
        val INTERNAL_SERVER_ERROR = HttpStatus(500)
        val NOT_IMPLEMENTED = HttpStatus(501)
        val BAD_GATEWAY = HttpStatus(502)
        val SERVICE_UNAVAILABLE = HttpStatus(503)

        private val SUCCESS_RANGE = 200..299
    }
}
