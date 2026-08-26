# 0018 — Routing: routes attach components; systems filter on them

**Date:** 2026-08-26 · **Status:** accepted

## Context

Every framework needs routing; the question was what a route *maps to*. This
is the decision that determines whether the ECS is the framework's real
architecture or just plumbing under a conventional handler framework.

## Options

1. **Routes have handlers** (`Route(GET, "/users/{id}") { req -> response }`)
   — Ktor/Express style. Familiar, compact… and it abandons the thesis: the
   handler becomes a second place where behavior lives, invisible to phases,
   priorities, and filters. The pipeline would degenerate into "middleware
   before the real framework".
2. **Routes attach components** — a match attaches `RouteMatchComponent`
   (path params, remaining path) plus an optional *payload* component built
   from the match (`{ UserLookup(it.param("id")!!) }`). Business logic stays
   in ordinary systems filtering on the payload type.

## Decision

Option 2. Routing is *translation, not dispatch*: the ROUTING phase turns
"GET /users/42" into typed data on the entity, and `EntityFilter` — already
the framework's selection mechanism — does what dispatch tables do elsewhere.

What falls out for free:

- **404 is a filter, not a special case.** `NotFoundSystem` (RESPONSE phase)
  fires on `without = {RouteMatch, HttpResponse}` — "nobody claimed this
  request" is literally a query. The application registers it explicitly;
  the framework never sneaks systems into a pipeline.
- **Cross-cutting features hook the same data**: a metrics or auth system
  filters on `RouteMatchComponent` without knowing any route.
- **Feature files compose naturally**: payload component + its system(s)
  travel together (see `app`'s `Greeting.kt`, `Health.kt`).
- Testability: routing is `RoutePattern.match(path)` — a pure function with
  its own unit tests, no HTTP anywhere.

Semantics: first matching route wins (registration order — specific before
wildcard); patterns support literals, `{param}` captures, and a trailing
wildcard capturing `remainingPath` (for future static files). Method mismatch
is simply "no match" (a 405 distinction is a later refinement).

## The cost, honestly

More ceremony per endpoint than a handler lambda: a component class + a
system. For a 5-endpoint demo that's noticeable; the bet is that it pays at
"real service" scale where cross-cutting concerns dominate — and v0.2's route
DSL sugar can compress the ceremony without changing the model.

## A war story for the quiz

The KDoc for `RoutePattern` originally contained the literal example
`/static/*` inside a comment — and **Kotlin block comments nest**, so the
`/*` character pair inside the KDoc opened a comment that never closed:
a syntax error two files away. The doc now spells the star out.

## Revisit when

- Route count makes first-match-wins ordering fragile → most-specific-wins
  scoring or a trie.
- v0.2 DSL; 405 Method Not Allowed handling.
