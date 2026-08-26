# 0013 — The Netty ↔ coroutines bridge

**Date:** 2026-08-26 · **Status:** accepted

## Context

Netty hands us requests on **event-loop threads** — a small, fixed pool
multiplexing all connections. The pipeline is `suspend`. Connecting the two
wrongly is the classic way to build a server that collapses under load.

## The rules the design follows

1. **Never occupy an event-loop thread with request work.** A stalled event
   loop stalls *every connection assigned to it*. So the handler immediately
   hops: `scope.launch { … }` onto `Dispatchers.Default`.
2. **Never block a coroutine with `runBlocking` on the event loop** — that's
   rule 1 wearing a disguise.
3. **Copy out of pooled buffers *before* going async.**
   `SimpleChannelInboundHandler` releases the request (and its pooled
   `ByteBuf`) the moment `channelRead0` returns. Any async code still holding
   a reference reads freed memory — Netty's `IllegalReferenceCountException`
   at best. Hence `HttpRequestComponent.from(msg)` runs synchronously on the
   event loop and copies method/uri/headers/body into plain immutable Kotlin
   data; the coroutine never sees a Netty buffer.
4. **Writing back is safe from any thread.** `ctx.writeAndFlush` marshals
   itself onto the channel's event loop — the one Netty operation designed to
   be called from outside.

## Scope design

One `CoroutineScope(SupervisorJob() + Dispatchers.Default)` owned by
`HttpServer`, cancelled in `close()`:

- **SupervisorJob**: a failed request's exception must not cancel the scope —
  with a plain `Job`, one uncaught failure would kill request processing for
  the whole server (scope cancellation is permanent). Supervisor = failures
  stay per-child.
- Server-owned (not per-channel): request lifetimes are independent of
  connection lifetimes in principle, and shutdown is one `scope.cancel()`.
- `CancellationException` is rethrown, not swallowed, in the handler's catch —
  swallowing it breaks cooperative cancellation during shutdown.

## Error and connection semantics

- Pipeline exception → caught in the coroutine → 500 (`ADR 0011`'s fail-fast
  ends here, where HTTP knowledge lives). The connection survives — the
  request failed, not the transport.
- `exceptionCaught` (wire-level: malformed HTTP, I/O error) → close; there is
  no one to answer coherently.
- Keep-alive: honored per `HttpUtil.isKeepAlive(request)` (HTTP/1.1 defaults
  to keep-alive), header set on the response, channel closed after the write
  only for `Connection: close`.

## Known accepted limitation

HTTP/1.1 *pipelining* (a client sending request 2 before response 1) can get
out-of-order responses, since each request is an independent coroutine. Real
clients don't pipeline (browsers disabled it years ago; HTTP/2 solved it
properly). If it ever matters: serialize per-channel by chaining a
`Job`/actor per connection.

## Verification

`EmbeddedChannel` tests (keep-alive, close, 500-mapping) run the coroutine on
`Dispatchers.Unconfined` — inline until first suspension — so the async
handler becomes synchronously testable. The E2E test covers the real
threaded path over a socket.
