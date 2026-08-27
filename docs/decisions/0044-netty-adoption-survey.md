# 0044 — Lean-on-Netty survey; adoption deferred behind the scenario audit

**Date:** 2026-08-27 · **Status:** survey recorded; adoption deferred (user
decision: let scenario pain prioritize)

## Question

Are we hand-rolling HTTP/RFC machinery that Netty already ships? (ADR 0014's
never-hand-roll rule, applied as an audit of ourselves.) All findings
verified present in `netty-codec-http:4.2.7.Final` on our classpath.

## Tier A — unused machinery that closes known gaps

| Netty piece | What it closes | Note |
|---|---|---|
| `HttpPostRequestDecoder` (multipart) | RFC 7578 file uploads — GAPS' largest open item | disk/memory spooling included; also covers urlencoded |
| `HttpContentCompressor`/`Decompressor` | zero compression support today | compressed responses can't take the sendfile path — design wrinkle |
| `DateFormatter` | **a shipped bug**: our If-Modified-Since uses java.time RFC-1123 only; RFC 9110 requires also accepting RFC 850 + asctime dates | also the missing `Date` header |
| `HttpServerExpectContinueHandler` | explicit 100-continue (currently untested aggregator delegation) | |
| `decoderResult()` check | **found by this survey**: HttpServerCodec forwards malformed requests with a failed DecoderResult attached — we never check it and may process garbage | 3-line fix → 400; belongs in the conformance suite |

## Tier B — Netty has it; ours is better *for us*

- **`CorsHandler`**: a channel handler that short-circuits preflights before
  the pipeline — they'd vanish from metrics, correlation, and future
  per-route policy components. Our `CorsSystem` stays (ECS-integrated,
  tested); the alternative is recorded here deliberately.
- **`HttpServerKeepAliveHandler`**: would replace our hand-rolled keep-alive;
  marginal — ours is small, explicit, tested.

## Tier C — future features that are adoption-shaped, not build-shaped

`WebSocketServerProtocolHandler` (RFC 6455 complete), h2c upgrade handlers,
`netty-codec-http3` (QUIC) upstream. When the roadmap reaches them, the work
is integration, not implementation.

## Decision

Record, don't adopt yet: the scenario-driven audit runs against the current
framework, and real pain prioritizes the adoptions. The two defect-grade
items (DateFormatter dates, decoderResult garbage) are queued first
regardless — they're bugs, not features.

## The meta-lesson

The survey found a bug (unchecked decoderResult) *by reading the dependency's
API surface* — auditing what your platform hands you is a bug-finding
technique, not just an architecture exercise.
