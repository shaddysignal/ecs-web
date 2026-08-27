# 0047 — Audit small-cuts and the two Netty-survey defects

**Date:** 2026-08-28 · **Status:** accepted

Grab-bag from audit P3–P5 and ADR 0044's defect queue — each small, all
pinned by tests:

- **Legacy HTTP dates (defect)**: `If-Modified-Since` parsing switched to
  Netty's `DateFormatter`, which accepts all three RFC 9110 formats; a test
  revalidates with an RFC 850 date the old java.time parser silently
  rejected. `Last-Modified` formatting rides the same class, and every
  response now carries a `Date` header (RFC SHOULD).
- **decoderResult (defect)**: the handler now checks
  `msg.decoderResult().isSuccess` before touching a request — garbage
  answers 400 and closes (framing is unrecoverable). Pinned in the
  conformance suite.
- **Typed path params (P4)**: `RouteMatchComponent.long("id")` / `int(…)` —
  null for absent *or* non-numeric, callers 404 as before, parse dance gone.
- **`redirect()` / `htmlResponse()` helpers (P5)** — the html-site example
  deleted its local copies.
- **`blockingIo { }` (P3)**: ADR 0029's Dispatchers.IO rule as a named
  utility; the DB-shaped pain beyond it (transactions, pooling) stays
  documented in the audit, deliberately unbuilt — it wants a real design
  pass, not a wrapper.
