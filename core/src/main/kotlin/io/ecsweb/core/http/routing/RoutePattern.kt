package io.ecsweb.core.http.routing

/**
 * A path pattern: literal segments, `{name}` captures, and an optional
 * trailing `*` that swallows the rest of the path into
 * [RouteMatchComponent.remainingPath].
 *
 * Examples: `/health`, `/users/{id}`, `/users/{id}/orders/{orderId}`,
 * and a trailing-star form like `/static/` + `*`.
 * (The star is spelled out because Kotlin block comments nest: a literal
 * slash-star inside this KDoc would open a comment that never closes.)
 */
class RoutePattern(val pattern: String) {

    private sealed interface Segment
    private data class Literal(val value: String) : Segment
    private data class Param(val name: String) : Segment
    private data object Wildcard : Segment

    private val segments: List<Segment> = parse(pattern)
    private val hasWildcard = segments.lastOrNull() == Wildcard
    private val fixed: List<Segment> = if (hasWildcard) segments.dropLast(1) else segments

    fun match(path: String): RouteMatchComponent? {
        val parts = split(path)
        val sizeMismatch = if (hasWildcard) parts.size < fixed.size else parts.size != fixed.size
        if (sizeMismatch) return null

        val params = mutableMapOf<String, String>()
        for ((index, segment) in fixed.withIndex()) {
            when (segment) {
                is Literal -> if (parts[index] != segment.value) return null
                is Param -> params[segment.name] = parts[index]
                Wildcard -> error("wildcard can only be the last segment")
            }
        }
        val remaining = if (hasWildcard) parts.drop(fixed.size).joinToString("/") else ""
        return RouteMatchComponent(pattern, params, remaining)
    }

    private companion object {
        fun parse(pattern: String): List<Segment> {
            val segments = split(pattern).map { part ->
                when {
                    part == "*" -> Wildcard
                    part.startsWith("{") && part.endsWith("}") ->
                        Param(part.substring(1, part.length - 1))
                    else -> Literal(part)
                }
            }
            require(Wildcard !in segments.dropLast(1)) {
                "wildcard '*' is only allowed as the last segment: $pattern"
            }
            return segments
        }

        fun split(path: String): List<String> = path.split('/').filter { it.isNotEmpty() }
    }
}
