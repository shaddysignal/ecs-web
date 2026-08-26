# 0019 — JSON via kotlinx-serialization; `api` vs `implementation` made honest

**Date:** 2026-08-26 · **Status:** accepted; the Netty-types-in-API clause
(decision 2, item 2) is superseded by [ADR 0021](0021-framework-own-http-vocabulary.md) —
the API now speaks framework-own types and `netty-codec-http` is back to
`implementation`. The serialization-as-`api` clause stands.

## Context

Typed JSON responses were the last missing "simple framework" feature.
ADR 0005 removed kotlinx-serialization as unused and predicted its return —
this is it, with usage.

## Decision 1 — kotlinx-serialization, split correctly across modules

- `core` offers `jsonResponse(value, status)` → an `HttpResponseComponent`
  with `application/json` content type. It's `inline` + `reified` so the
  serializer resolves at the call site — compile-time, reflection-free.
- The **compiler plugin** is applied by `app`, not `core`: plugins belong
  where `@Serializable` classes are declared, and core declares none.
- Response bodies stay `String` in the component: serialization happens in
  the system that decides the response; the transport stays byte-dumb.

## Decision 2 — the `api` vs `implementation` lesson (paid for twice today)

Gradle's split is a machine-checked statement about *API surface*:
`implementation` = "my internals use this"; `api` = "my public types expose
this, consumers must compile against it".

Both cases showed up in one build:

1. `jsonResponse` is public **inline** — its body compiles *into* callers,
   so callers need the serialization runtime on their compile classpath →
   `api(kotlinx-serialization-json)`. Inline functions make even
   body-internals part of the API surface — a Kotlin-specific twist on the
   rule.
2. The app failed to compile with `Unresolved reference 'HttpMethod'`:
   `Route(HttpMethod.GET, …)` and `HttpRequestComponent.method` expose Netty
   HTTP types in core's public API, but Netty was declared `implementation` —
   a dishonest declaration that Gradle enforced the moment an external module
   actually used the API → `netty-codec-http` became `api`. (The transport
   internals — `netty-handler`, native epoll/kqueue — correctly remain
   `implementation`: no public type mentions them.)

The general rule: **the `api`/`implementation` split is documentation that
can't lie** — it fails the consumer's build instead of going stale. Corollary
made visible here: exposing a third-party type in your API (Netty's
`HttpMethod`) welds consumers to that library; acceptable for a Netty-native
framework, but now it's a *choice* recorded on paper, not an accident.

Also required: the convention plugin now applies `java-library`, which is
what provides the `api` configuration at all.

## Revisit when

- v0.2 typed request bodies (`jsonBody<T>()`, malformed-JSON → 400).
- If a second transport ever appears, the Netty-types-in-API decision is the
  first thing to unwind (own `HttpMethod`/`Headers` abstractions).
