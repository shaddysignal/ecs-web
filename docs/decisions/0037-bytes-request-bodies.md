# 0037 — Request bodies are bytes; text honors the declared charset

**Date:** 2026-08-27 · **Status:** accepted (GAPS.md Tier 1 #1)

ADR 0028's argument, finally applied to the other direction: request bodies
*are* bytes, and `body: String` UTF-8-decoded them at parse time — corrupting
every binary upload before any system could see it, and ignoring the charset
the client declared. The audit's most embarrassing find, precisely because
we'd already fixed the mirror image.

`HttpRequestComponent.body` is now `ByteArray` (regular class, not data —
same equality reasoning as ADR 0028); `bodyText` decodes lazily using the
charset from the request's own `Content-Type` (via Netty's `HttpUtil`,
UTF-8 fallback); `jsonBody` reads through `bodyText`. Conformance tests pin
byte-for-byte survival of binary bodies and ISO-8859-1 decoding.

**Revisit when:** multipart uploads (v0.8) — they'll want a body view that
isn't one flat array.
