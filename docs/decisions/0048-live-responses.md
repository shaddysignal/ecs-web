# 0048 — Live responses: Chunks, SSE, and cancellation all the way down

**Date:** 2026-08-28 · **Status:** accepted (theme user-selected)

## The variant ADR 0031 promised

`ResponseBody.Chunks(Flow<ByteArray>)` — and adding it was the sealed-type
design cashing out: every transport `when` (write path, `bodyText`) became a
compile error until handled. `sizeBytes = UNKNOWN_SIZE` → the transport
sends `Transfer-Encoding: chunked` instead of Content-Length.

## The three coroutine mechanisms that carry the feature

1. **Backpressure is an awaited write.** The transport collects the flow and
   `awaitWrite()`s each chunk's Netty future (a
   `suspendCancellableCoroutine` bridge) before pulling the next. The
   socket's pace becomes the producer's pace — cold flows don't compute
   ahead, and no buffer bookkeeping exists to get wrong.
2. **Disconnect is cancellation.** A closed client fails the pending write →
   the exception cancels the collection → structured concurrency cancels
   the producer's `flow { }` block, running its `finally`. Pinned by the
   E2E: a raw socket reads two events and closes; the producer's latch
   fires within seconds. *The socket reaches into the suspend world and
   turns it off* — the whole thesis of cancellation, on one wire.
3. **The deadline boundary fell right.** ADR 0023's `withTimeout` wraps
   `pipeline.execute` only; streaming happens after the processor returns —
   so a 10s request deadline coexists with an hour-long SSE stream *by
   construction*, not by exception.

One interaction is real and documented on the API: the wire idle timeout
(ADR 0043, all-idle 60s) kills quiet streams. `SseEvent.keepAlive()` (a
`: keepalive` comment) exists precisely for producers to emit under that
period.

Failure honesty: once streaming has started, headers are on the wire — a
mid-stream error cannot become an error response. The handler's write path
now closes the connection instead (the only honest signal), separate from
the pre-stream path where 500s still work.

## SSE proper

`SseEvent(data, event, id, retryMillis, comment)` encoding per spec
(multi-line data → one `data:` line each), `sseResponse(events)` setting
`text/event-stream` + `Cache-Control: no-store`.

## Access log (the small companion)

`AccessLogSystem` — OBSERVABILITY, one line per request (method, path,
final status, µs), injectable sink for tests, its own `access` logger for
independent routing; preset slot `accessLog = true`. Metrics aggregate,
access logs enumerate; both are ordinary systems (ADR 0025's thesis, again).

## Revisit when

- WebSockets (Netty Tier C) — bidirectional wants its own design, not a
  Chunks stretch.
- h2 stream flow-control tuning if SSE-over-h2 gets heavy use.
