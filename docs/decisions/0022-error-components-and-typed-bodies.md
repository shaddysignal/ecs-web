# 0022 — The failure path: error components and typed bodies

**Date:** 2026-08-27 · **Status:** accepted

## Context

v0.1 had exactly one failure channel: exceptions → fail-fast → 500
(ADR 0011). Correct for *defects*, wrong for the everyday failures of a web
service — a malformed body or a failed validation is the **client's** fault
and deserves a 4xx, not a stack trace and a 500.

## Decision — errors are data, like everything else here

Two channels, cleanly split:

- **Defects** (bugs, broken invariants): throw. ADR 0011 unchanged —
  cancellation, discarded buffers, 500 at the transport.
- **Domain failures** (bad input, missing resource, denied access): attach
  `ErrorComponent(status, message, cause?)` and keep going. It's a component,
  so the whole existing machinery applies to it unchanged — filters can
  select on it, later systems can inspect it, and rendering it is just
  another system.

`ErrorRenderingSystem` (RESPONSE phase, priority `Int.MAX_VALUE`) turns it
into a JSON error body. The priority is the design: running last means its
command buffer **applies last**, so an error overrules any success response
another system attached — the "error page beats half-built response" flow
ADR 0014 predicted, implemented with zero new mechanism, purely by
attach-replaces (ADR 0008) plus deterministic buffer order (ADR 0011).
`cause` is logged, never rendered — stack traces don't belong in responses.

## Typed bodies complete the loop

`jsonBody<T>()` (throwing — for when malformed input *would be* a defect) and
`jsonBodyOrNull<T>()` (the system-facing form). The intended idiom, shown in
the demo's `CreateGreetingSystem`:

```kotlin
when (val dto = request.jsonBodyOrNull<CreateGreetingDto>()) {
    null -> ErrorComponent(HttpStatus.BAD_REQUEST, "Body must be JSON like …")
    else -> jsonResponse(…, HttpStatus.CREATED)
}
```

Malformed JSON becomes a 400 with a helpful message; the pipeline never
throws for a client mistake. The `OrNull` shape (rather than Result or a
sealed outcome) matches the codebase's existing nullable-fetch idiom
(`world.get`, `queryParam`) — one convention, everywhere.

## Costs / notes

- Two error channels means system authors must choose — the KDoc rule of
  thumb: *whose fault is it?* Client → component; server → throw.
- The rendering system is registered by the app (framework sneaks in nothing,
  ADR 0018); an app can swap it for its own renderer (HTML, problem+json).

## Revisit when

- Content negotiation (v0.3): error rendering per Accept header.
- Per-route error mapping if apps outgrow one global renderer.
