package io.ecsweb.core.ecs

/**
 * Marker for data attachable to an [Entity].
 *
 * Components are pure data — no behavior, no lifecycle hooks (ADR 0009).
 * All logic that reacts to components existing, appearing, or disappearing
 * belongs in a [System]. Prefer immutable data classes; replacing a component
 * (a new [EntityCommands.attach]) is the sanctioned way to "change" one.
 */
interface Component
