# 0030 — HTTP/2 by translation, negotiated by ALPN

**Date:** 2026-08-27 · **Status:** accepted

## Context

HTTP/2 changes the wire completely (binary frames, one multiplexed
connection, header compression) — but our pipeline consumes
`HttpRequestComponent`s, not wires. The question was how much of the
framework h2 would touch.

## Decision — answer: almost none of it

Netty's h2 stack is arranged so each stream becomes a **child channel**
speaking HTTP/1-style objects:

```
SslHandler (ALPN advertises h2, http/1.1)
└─ ApplicationProtocolNegotiationHandler
   ├─ "h2"       → Http2FrameCodec + Http2MultiplexHandler
   │                └─ per stream: Http2StreamFrameToHttpObjectCodec
   │                              + HttpObjectAggregator + HttpRequestHandler
   └─ otherwise  → HttpServerCodec + HttpObjectAggregator + HttpRequestHandler
```

The last two handlers in both branches are *the same classes* — the
aggregator/handler stack is reused verbatim, so components, systems,
timeouts, metrics, and correlation ids all work over h2 without change. The
E2E test drives Java's `HttpClient` in HTTP_2 mode through the full stack
and asserts the negotiated version. This is ADR 0021's boundary rule earning
interest: protocols are an adapter concern, and only the adapter moved.

Choices inside:

- **ALPN, TLS-only** (`TlsConfig(http2 = true)`, on by default): browsers
  don't speak cleartext h2c, so the upgrade dance isn't worth its code. The
  flag lives on `TlsConfig` because that's the only place it means anything.
- **Fallback is free**: ALPN picks per connection during the handshake — an
  http/1.1-only client (our HTTPS E2E test's `HttpsURLConnection`) lands on
  the classic pipeline. One server, both protocols, no config.
- **Translation over native frames**: `Http2StreamFrameToHttpObjectCodec`
  costs a per-stream object translation and hides h2-native features (push,
  priorities — both effectively dead in practice). Taking streams natively
  would mean a second request model for features nobody's asked for.
- Test honesty: `java.net.http` has no per-connection hostname-verifier
  hook, so the test JVM sets
  `jdk.internal.httpclient.disableHostnameVerification` — scoped to the
  Gradle test task, commented as never-ship.

## Revisit when

- BoringSSL benchmarks (ADR 0026's trigger — ALPN was the stated reason to
  re-evaluate; JDK ALPN works, so the case is now purely performance).
- Server push / stream-native features: only with a concrete consumer.
