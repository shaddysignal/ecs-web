# 0036 — Rendering as a pipeline stage: results, renderers, negotiation

**Date:** 2026-08-27 · **Status:** accepted (user-driven; scope user-selected)

## Context — the asymmetry the user found

The error path was architecturally ahead of the happy path: errors flowed as
*data → renderer system*, while success responses were rendered **inside**
business systems at attach time (`jsonResponse(dto)` next to the domain
logic). Consequence: a cookie/param/Accept-driven format choice had no seam
to act on — by the time anything downstream ran, the domain result was
already serialized bytes. Cookies weren't even parsed.

## Decision 1 — compute/render split, as an *option*

- Business systems may attach **result components** (pure domain data,
  e.g. `GreetingResult`); renderer systems in RESPONSE turn results into
  responses.
- **Both styles stay legal.** Direct `HttpResponseComponent` attach remains
  right for single-representation endpoints (`CreateGreetingSystem` keeps it,
  deliberately, as the demo of the fused style). The split is what you opt
  into where presentation varies — the ceremony (ADR 0018's trade) is paid
  only where it buys something.

## Decision 2 — negotiation via value→type promotion

Filters dispatch on component *types*, never values — so "client wants HTML"
can't be filtered as a field. `FormatNegotiationSystem` (PRE_ROUTING)
decides once — precedence: `?format=` param → `format` cookie → `Accept` →
configured default — and attaches a **marker type** (`JsonRequested` /
`HtmlRequested`). Renderers then select purely by filter
(`with = {GreetingResult, HtmlRequested}`): no branching inside systems, the
whole negotiation visible to the scheduler. Same move as ADR 0034's route
markers; it's the general ECS technique for dispatching on a value.

Accept parsing is deliberately naive (substring, no q-values) — full
content negotiation is its own spec; param and cookie are the escape
hatches. Cookies parse lazily on `HttpRequestComponent.cookies` via Netty's
`ServerCookieDecoder` (ADR 0014's never-hand-roll-parsers rule).

## Decision 3 — 404 became data (the live demo caught it)

Live verification exposed `NotFoundSystem` as a pre-ErrorComponent relic
attaching plain text directly — 404s bypassed the renderer stack and
ignored negotiation. It now attaches `ErrorComponent`, and had to move
**RESPONSE → POST_PROCESSING** to do it: the renderers live in RESPONSE, and
a same-phase attach is invisible until the barrier (the buffer-visibility
rule — quiz Q7's exact discussion, forcing a phase move in production code).
Its `without` filter still yields to any BUSINESS_LOGIC-attached response.

Result, verified live: `/nope` answers a JSON error body by default and an
HTML error page under `Accept: text/html`, through the same renderer
machinery as every other error.

## Security thread

Two renderers now interpolate request-derived text into HTML
(`GreetingHtmlRenderer`'s name, `ErrorRenderers.HTML`'s message). Both pass
through `htmlEscape`; tests attack both with `<script>`. The rule stated
once: anything echoing request-derived strings into markup escapes, no
exceptions.

## Revisit when

- More formats (XML, CSV) or q-value negotiation — the marker-type set and
  the negotiation system grow together.
- Renderer registration boilerplate grows — a `renderers { }` DSL in the
  ADR 0024 no-new-semantics style.
