# 0024 — Ergonomics: response headers and the routes DSL

**Date:** 2026-08-27 · **Status:** accepted

## Response headers on the component

`HttpResponseComponent` gains `headers: HttpHeaders = EMPTY` (our immutable
type, ADR 0021) — cookies, Cache-Control, Location all become expressible.

Precedence needed deciding: the transport writes component headers first,
then the `contentType` field, then the correlation id — **framework-owned
headers win**. A system setting a conflicting `Content-Type` header loses to
the typed field (pinned by test, including the hostile case); if that ever
feels wrong, the answer is using the field, which exists precisely so the
common case is typed rather than stringly.

## The routes DSL — sugar with a hard rule

```kotlin
routes {
    get("/greet/{name}") { GreetRequest(it.param("name") ?: "World") }
    group("/api") {
        post("/greet") { CreateGreeting }
    }
}
```

The rule: **the DSL adds no semantics.** It compiles to the same
`List<Route>` the constructor takes — declaration order still is match order
(first wins, ADR 0018), payload factories are unchanged, `group` is pure
prefix concatenation (and nests). A DSL that *only* reshapes data can't
drift from the model it sugars; a DSL that adds behavior becomes a second
API to learn and test. `RoutesBuilder`'s constructor is `internal` so the
only entry point is `routes { }` — builders don't escape.

Kotlin mechanics on display: lambda-with-receiver (`RoutesBuilder.() -> Unit`)
is the whole trick — `get(...)` inside the block resolves against the
implicit receiver.

## A build lesson that surfaced en route

The `@Serializable` test DTOs added to *core's* tests failed at runtime with
`SerializationException` — core never applied the serialization compiler
plugin (ADR 0019 put it "where @Serializable classes live", which was only
`app` at the time). The rule held; its inputs changed: core now applies the
plugin too. Runtime-failing serializer lookups, not compile errors, are how
this manifests — worth remembering.

## Revisit when

- Middleware-like per-group payloads (`group("/admin") { requires(Auth) }`) —
  only with a concrete auth story.
- Typed header names/values if stringly headers breed bugs.
