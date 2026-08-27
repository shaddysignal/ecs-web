# 0038 — Method semantics: HEAD, 405 + Allow, OPTIONS

**Date:** 2026-08-27 · **Status:** accepted (GAPS.md Tier 1 #2–#3)

## HEAD: route fallback + transport strip

`Route.match` lets HEAD fall through to GET routes (RFC 9110: HEAD *is* GET
without a body). The division of labor keeps everyone honest: systems see
the truthful method on the request component and compute the **full**
response (Content-Length must match what GET would send); the *transport*
sends the headers and drops the body — for files, without ever opening the
file. Pinned at both levels: processor (routing) and EmbeddedChannel
(stripping with preserved Content-Length).

## 405: the router learns the difference between "no" and "not like that"

A miss now has two shapes: no route's *pattern* matches → stay unrouted
(NotFound's 404); some pattern matches but no method does → attach
`ErrorComponent(405)` carrying an `Allow` header. Which required
`ErrorComponent` to gain a `headers` field — some errors are *defined* by
their headers (Allow on 405, Retry-After on 503 someday), and renderers
merge them in whatever format they render. GET in Allow implies HEAD;
OPTIONS is always allowed.

A plain OPTIONS (no CORS preflight headers) to a known path answers
204 + Allow directly from the router.

One prior test asserted the old wrong behavior (`method mismatch is not a
match` expected 404) — updated, with a comment explaining the change. Tests
encode beliefs; conformance work corrects beliefs.

**Revisit when:** per-route OPTIONS handlers, or `Allow` on 501s.
