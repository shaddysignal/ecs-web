# 0031 — Sealed `ResponseBody`; files stream through the transport

**Date:** 2026-08-27 · **Status:** accepted (user-selected from presented options)

## Context

ADR 0028 predicted its own successor: streaming was the trigger for the
sealed body type. v0.5 pulls it. Options presented and decided *with* the
user (per the involve-in-decisions workflow): sealed type won over
separate-response-components (which breaks attach-replaces-as-override) and
over a minimal two-variant enum (which just defers the same change).

## Decision

```kotlin
sealed interface ResponseBody {
    class Bytes(val bytes: ByteArray)                       // in-memory
    class FileBody(val path: Path, val sizeBytes: Long)     // transport streams it
    // future: Chunks(Flow<ByteArray>) — SSE, v0.6
}
```

Sealed is the point: the transport `when`s over variants, so adding
`Chunks` later is a *compile error* at every unhandled site — the right
failure mode for a wire-format decision. `String`/`ByteArray` convenience
constructors kept every existing call site source-compatible.

## The transport learns two ways to send a file

- **Zero-copy (`DefaultFileRegion`)** on plaintext HTTP/1.1: sendfile — the
  kernel moves bytes disk→socket and userspace never touches them. Only
  legal when *no handler needs to see the bytes*.
- **Chunked (`ChunkedNioFile` + `ChunkedWriteHandler`)** under TLS (must
  encrypt) and h2 (must frame): the bytes necessarily pass through handlers,
  so they're read in chunks — bounded memory, no sendfile.

The choice is wired structurally, not detected: the plaintext-h1 initializer
passes `zeroCopy = true`; TLS-fallback and h2-stream paths pass `false`.
(Sniffing for an `SslHandler` at write time was rejected — h2 stream child
channels don't contain one and would mis-detect.)

Consequences swept through cleanly:
- `StaticFileSystem` now attaches `FileBody` — file bytes never enter system
  memory, so v0.4's 16 MB size cap became meaningless and was **removed**.
- E2E tests pin both paths: 100 KB over plaintext (regions) and over TLS
  (chunks); an `EmbeddedChannel` test asserts the zero-copy write sequence
  (headers → `FileRegion` → last-content).

## Measured cost of the era (ADR 0017 follow-up)

JMH re-run after v0.2–v0.5: ~5.7 µs per single-system pass (was ~2.2 µs at
v0.1). The delta is dominated by the per-request `withTimeout` (a cancellable
timer registration each pass — ADR 0023's deadline has a price). Still noise
against real I/O; lever if ever needed: skip the wrapper for infinite
timeouts. Recorded, not optimized — per ADR 0017's measure-first rule.

## Revisit when

- SSE/`Chunks(Flow)` lands (v0.6): per-event flush, disconnect cancellation.
- Range requests (`206 Partial Content`) — `FileRegion` already supports
  offsets; the work is header parsing.
