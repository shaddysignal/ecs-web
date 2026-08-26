# 0021 — Framework-own HTTP vocabulary; Netty stops at the adapter

**Date:** 2026-08-26 · **Status:** accepted (supersedes the Netty-as-`api` clause of ADR 0019)

## Context

ADR 0019 made the Netty leak *honest* (`api(netty-codec-http)`) but left it a
leak: the example app imported `io.netty.handler.codec.http.HttpMethod` to
declare a route. The app is the framework's first consumer — every
third-party import it needs is framework API telling users "you must also
learn my dependency." Decision (user's call): patch every leak the example
app exposes into framework-own types.

## Decision

Three vocabulary types in `io.ecsweb.core.http`, and a boundary rule:

- **`HttpMethod`** — `@JvmInline value class` over the name, with canonical
  constants. A value class rather than an enum because HTTP's method set
  isn't closed (custom methods are legal), and at runtime it erases to a
  plain String — the abstraction is free.
- **`HttpStatus`** — value class over the code. *Just* the code: reason
  phrases are a wire detail the adapter supplies when encoding
  (`HttpResponseStatus.valueOf(code)`).
- **`HttpHeaders`** — immutable, case-insensitive lookup (RFC 9110: header
  *names* are case-insensitive; values untouched), multi-value aware.
  Replaces Netty's mutable `HttpHeaders` in `HttpRequestComponent` — which
  also closes a quiet immutability hole: the old field was a mutable Netty
  object inside our "immutable" component.

**The boundary rule:** Netty types may appear only inside the transport
adapter (`HttpRequestHandler`, `HttpChannelInitializer`, `HttpServer`
internals). Conversion happens exactly twice per request:
`HttpRequestComponent.from(msg)` inbound (now `internal` — it was a public
API taking a Netty type) and `writeResponse` outbound.

## Enforcement, not intention

Two machine-checkable proofs, both now true:

1. `grep io.netty app/src/main` → **zero imports**. The example app compiles
   against the framework alone.
2. `netty-codec-http` flipped `api` → `implementation`. This is ADR 0019's
   rule working in reverse: once no public type mentions Netty, Gradle
   *allows* the honest-narrow declaration — and from now on, any future
   accidental leak of a Netty type into public API will fail some consumer's
   build instead of shipping.

## Costs, honestly

- Conversion at the boundary (a String wrap, a headers map copy) —
  nanoseconds against the request's ~2.6µs pipeline, and the headers copy
  replaces one we already did for buffer-lifetime reasons (ADR 0013).
- Our `HttpHeaders` is deliberately poorer than Netty's (no combined-value
  parsing, no typed accessors) — features get added when a consumer needs
  them, not speculatively (ADR 0005's rule).
- Wire-level tests (`HttpRequestHandlerTest`) still speak Netty — correctly:
  they test the adapter, and both vocabularies meet there.

## Revisit when

- v0.2 response headers: `HttpResponseComponent` gains our `HttpHeaders`.
- A second transport (the original ADR 0019 trigger) — now cheap: it only
  has to produce/consume the vocabulary types.
