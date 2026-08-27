# 0028 — The response body is bytes; text is the convenience

**Date:** 2026-08-27 · **Status:** accepted (deliberate breaking change)

## Context

`HttpResponseComponent.body: String` was v0.1 pragmatism that quietly took a
position: it made binary responses (images, fonts, downloads) *inexpressible*
— a String round-trip through UTF-8 corrupts arbitrary bytes. Static file
serving forced the issue, exactly as the roadmap predicted.

## Decision

`body: ByteArray`, with a secondary `String` constructor
(`body.encodeToByteArray()`) and a `bodyText` accessor — HTTP bodies *are*
bytes on the wire; text is an encoding layered on top, and the type now says
so. The transport wraps the array (`Unpooled.wrappedBuffer`, no copy) where
the String path used to pay an encode.

Two consequences handled deliberately:

- **No longer a `data class`.** `ByteArray` in a data class silently breaks
  structural equality (arrays compare by identity) — a data class with
  broken `equals` is worse than a plain class without one. Component
  identity comparison was never part of the contract; `copy()` had no users.
- **Breaking change policy**: pre-1.0, done once, loudly. Call sites using
  `body = "text"` kept compiling via the secondary constructor; assertions
  moved to `bodyText`. A byte-for-byte wire test now pins that binary
  payloads survive untouched.

## Not chosen: sealed `ResponseBody` (Text/Bytes/Stream)

More future-proof (v0.5 streaming would slot in), but every consumer pays a
`when` today for a variant that doesn't exist yet. When streaming lands it
can arrive as that refactor — with a design informed by a real
`FileRegion`/backpressure story instead of a guess.

## Revisit when

Streaming (large files, SSE) — the sealed-type refactor's actual trigger.
