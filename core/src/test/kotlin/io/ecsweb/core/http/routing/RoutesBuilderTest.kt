package io.ecsweb.core.http.routing

import io.ecsweb.core.ecs.Component
import io.ecsweb.core.http.HttpMethod
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

private data class Tag(val value: String) : Component

internal class RoutesBuilderTest {

    private fun List<Route>.matchTag(method: HttpMethod, path: String): String? =
        firstNotNullOfOrNull { it.match(method, path) }
            ?.filterIsInstance<Tag>()
            ?.firstOrNull()
            ?.value

    @Test
    fun `dsl builds working routes with method dispatch`() {
        val routes = routes {
            get("/things/{id}") { Tag("get-" + it.param("id")) }
            post("/things") { Tag("post") }
        }

        assertEquals("get-7", routes.matchTag(HttpMethod.GET, "/things/7"))
        assertEquals("post", routes.matchTag(HttpMethod.POST, "/things"))
        assertNull(routes.matchTag(HttpMethod.DELETE, "/things/7"))
    }

    @Test
    fun `groups prefix their routes and nest`() {
        val routes = routes {
            group("/api") {
                get("/health") { Tag("health") }
                group("/v2") {
                    get("/health") { Tag("health-v2") }
                }
            }
        }

        assertEquals("health", routes.matchTag(HttpMethod.GET, "/api/health"))
        assertEquals("health-v2", routes.matchTag(HttpMethod.GET, "/api/v2/health"))
        assertNull(routes.matchTag(HttpMethod.GET, "/health"), "group prefix must apply")
    }

    @Test
    fun `dsl preserves declaration order for first-match-wins`() {
        val routes = routes {
            get("/things/special") { Tag("special") }
            get("/things/{id}") { Tag("param") }
        }

        assertEquals("special", routes.matchTag(HttpMethod.GET, "/things/special"))
        assertEquals("param", routes.matchTag(HttpMethod.GET, "/things/other"))
    }
}
