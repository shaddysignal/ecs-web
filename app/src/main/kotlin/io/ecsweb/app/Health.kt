package io.ecsweb.app

import io.ecsweb.core.ecs.Component
import io.ecsweb.core.ecs.ExecutionPhase
import io.ecsweb.core.ecs.System
import io.ecsweb.core.ecs.system
import io.ecsweb.core.http.jsonResponse
import kotlinx.serialization.Serializable

/** Marker payload — a route can attach a bare "this is that kind of request" flag. */
data object HealthRequest : Component

@Serializable
data class HealthDto(val status: String)

fun healthSystem(): System =
    system<HealthRequest>(ExecutionPhase.BUSINESS_LOGIC) { attach(jsonResponse(HealthDto(status = "ok"))) }
