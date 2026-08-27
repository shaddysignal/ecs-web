package io.ecsweb.core.http

/**
 * Framework-own, immutable HTTP headers (ADR 0021). Lookup is
 * case-insensitive (RFC 9110: header *names* are case-insensitive); values
 * keep their exact bytes-as-received. A repeated header keeps all its values.
 */
class HttpHeaders private constructor(
    private val byLowerName: Map<String, List<String>>,
) {

    /** First value of [name], or null. */
    operator fun get(name: String): String? = byLowerName[name.lowercase()]?.firstOrNull()

    fun getAll(name: String): List<String> = byLowerName[name.lowercase()].orEmpty()

    operator fun contains(name: String): Boolean = name.lowercase() in byLowerName

    /** Header names, lowercase (original casing is not significant and not kept). */
    fun names(): Set<String> = byLowerName.keys

    /** Merged headers; on a name collision, [other]'s values win. */
    operator fun plus(other: HttpHeaders): HttpHeaders =
        HttpHeaders(byLowerName + other.byLowerName)

    override fun toString(): String = byLowerName.toString()

    companion object {
        val EMPTY = HttpHeaders(emptyMap())

        fun of(vararg headers: Pair<String, String>): HttpHeaders =
            HttpHeaders(
                headers.groupBy({ it.first.lowercase() }, { it.second }),
            )

        internal fun fromNetty(headers: io.netty.handler.codec.http.HttpHeaders): HttpHeaders =
            HttpHeaders(
                headers.names().associate { name -> name.lowercase() to headers.getAll(name) },
            )
    }
}
