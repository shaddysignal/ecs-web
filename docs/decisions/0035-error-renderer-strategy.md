# 0035 — `ErrorRenderer`: unwelding the format from the slot

**Date:** 2026-08-27 · **Status:** accepted (user-initiated design correction)

## Context

The user caught the smell: `ErrorRenderingSystem` was simultaneously "the
default rendering slot at `RENDER_LAST`" and "JSON, hardcoded". Wanting HTML
as a *default* meant hand-writing a whole system; ADR 0034's override
pattern required an anonymous `System` implementation just to change ~5
lines of body-building. Archaeology, not design: v0.2 needed *a* renderer,
JSON matched the demo, and nothing since had revisited the default's
insides. The features-follow-usage discipline (ADR 0005) worked as intended
— the refactor arrived with its first real consumer.

## Decision

```kotlin
fun interface ErrorRenderer { fun render(error: ErrorComponent): HttpResponseComponent }
object ErrorRenderers { val JSON: ErrorRenderer; val HTML: ErrorRenderer }

class ErrorRenderingSystem(
    priority: Int = RENDER_LAST,
    filter: EntityFilter = with(ErrorComponent),
    renderer: ErrorRenderer = ErrorRenderers.JSON,
)
```

Slot (priority), scope (filter), and format (renderer) are now three
independent constructor axes. ADR 0034's whole custom-renderer example
collapsed to a constructor call — the test diff is the argument.

Two boundaries respected, worth distinguishing:

- **Not ADR 0009's violation**: ADR 0034 rejected a render lambda *on
  `ErrorComponent`* (behavior inside data). A strategy *configuring a
  system* keeps behavior in the system layer — the same shape as
  `StaticFileSystem(root)`.
- **Not framework-sneaks-systems**: `ErrorRenderers.JSON/HTML` are parts on
  a shelf; *registration* remains the app's explicit act (ADR 0018).

Security note that surfaced immediately: `ErrorRenderers.HTML` interpolates
`error.message` into markup, and error messages routinely embed
request-derived text (paths, params) — so it escapes via [htmlEscape], and a
test feeds it `<script>` to prove reflection arrives neutralized.

## Revisit when

- Renderers need request context (locale, correlation id) — widen the
  functional interface to take the entity/world view then, not
  speculatively.
