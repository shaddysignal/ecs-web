# 0034 — Per-route error mapping: marker-filtered renderers

**Date:** 2026-08-27 · **Status:** accepted (user-selected from presented options)

## Context

Deferred since v0.2: API routes want JSON errors, web routes want HTML.
Options presented: a renderer registry keyed by route pattern (strings creep
back in; second dispatch mechanism), a render lambda on `ErrorComponent`
(behavior inside data — ADR 0009 violation), or pure composition — chosen.

## Decision

No new API. The pieces already existed:

- Routes attach payload/marker components (ADR 0018) — so "is an API
  request" is already a component type.
- A custom renderer is an ordinary RESPONSE-phase system filtered on
  `(ErrorComponent + marker)`.
- It wins over the default by **buffer application order** (ADR 0011/0022):
  register it at a priority above the default renderer's, and its attach
  replaces the default's.

The one framework change: `ErrorRenderingSystem.RENDER_LAST` dropped from
`Int.MAX_VALUE` to `1_000_000` — MAX was a design bug in waiting, priority
space with no room above ("last, definitely" is not expressible as a
maximal priority when someone else needs to be laster). Constants that claim
extremes steal headroom from composition.

```kotlin
class ApiErrorRenderer : System {
    override val phase = ExecutionPhase.RESPONSE
    override val priority = ErrorRenderingSystem.RENDER_LAST + 1_000
    override val filter = EntityFilter(with = setOf(ErrorComponent::class, ApiMarker::class))
    // attaches its own response — applies after the default's, so it wins
}
```

Pinned by test: an HTML renderer filtered on a marker overrides the default
JSON renderer for marked entities only.

## Why this is the ECS answer

Both rejected options added a *second* dispatch mechanism (string patterns,
embedded lambdas) next to the one the framework already has — filters.
When the existing mechanism can express the feature, a new one is a tax on
every future reader. This is ADR 0018's routing argument, replayed for
errors.

## Revisit when

Renderer chains get deep (negotiation by Accept header) — a content-type
negotiation component in POST_PROCESSING might then be cleaner than
priority stacking.
