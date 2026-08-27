# Gap analysis — where the framework actually stands

**Status update (v0.8):** Tiers 1–4 closed. Tier 1 → v0.7 (ADRs 0037–0039,
plus the conformance suite and the Tier-5 pins #14/#15). Tier 2 (Set-Cookie,
forms) → ADR 0041. Tier 3 (slowloris, body cap) → ADR 0043. Tier 4
(auth/sessions) → ADR 0042. Remaining open: multipart, jsonBody content-type
check, access log, Date header, `SystemPipeline.validate()` — see ROADMAP.

**Netty survey addendum (ADR 0044):** two new defect-grade items found —
(19) If-Modified-Since parses only RFC-1123 dates (RFC 9110 requires RFC 850
+ asctime too; Netty's `DateFormatter` fixes it), and (20) malformed requests
carry a failed `decoderResult()` we never check — garbage may be processed
as parsed. Both queued ahead of feature adoptions; adoption itself deferred
behind the scenario audit (user decision).

**Date:** 2026-08-27, after v0.6. A deliberate pause: what's missing, what
quietly fell off lists, and what was never on any list. Live-probed where
possible (evidence noted). Feeds version planning; severity is a judgment,
argue with it.

## Tier 1 — defect-grade (violates specs or corrupts data today)

1. **Request bodies are `String`.** `HttpRequestComponent.body` UTF-8-decodes
   at parse time — binary uploads (images, protobuf, gzip) are corrupted
   before any system sees them. The exact asymmetry ADR 0028 fixed for
   *responses*, never applied to requests. Also: the request's own
   `Content-Type` charset is ignored (everything is assumed UTF-8).
2. **HEAD requests 404.** Live-verified: `HEAD /greet/You` → 404. RFC 9110:
   HEAD must behave as GET without a body. The router matches methods
   literally; no HEAD→GET fallback, and the transport would need to
   suppress the body.
3. **Wrong method gives 404, not 405.** Live-verified: `PUT /greet/You` →
   404. The router can't distinguish "no path" from "path exists, method
   doesn't" — a match failure is just a miss. 405 + `Allow` header needs
   the router to collect near-misses. (Flagged in ADR 0018 as "later";
   still open.)
4. **No CORS, and OPTIONS 404s.** Live-verified. Any browser frontend on
   another origin cannot call this API at all — preflights die. For a
   framework with JSON APIs as its demo, this is the largest practical
   adoption blocker.

## Tier 2 — half-built features (one direction works, the other doesn't)

5. **Cookies are read-only.** v0.6 parses request cookies, but there is no
   `Set-Cookie` API: no cookie type (name/value/Max-Age/HttpOnly/Secure/
   SameSite), no encoder, only hand-built header strings. The negotiation
   demo can *obey* a `format` cookie that the server has no way to set.
   Multiple `Set-Cookie` headers also need care (they must not be
   comma-joined — needs a test against our multi-value header writing).
6. **No form support.** Live-verified: an `application/x-www-form-urlencoded`
   POST can only be rejected. No urlencoded parsing (trivial —
   `QueryStringDecoder` again), no `multipart/form-data` (file uploads —
   larger, pairs with #1).
7. **`jsonBody` ignores request `Content-Type`** — parses anything as JSON,
   never checks what the client declared. Lenient-by-accident, undocumented.

## Tier 3 — operational holes

8. **Slowloris is open.** Request *processing* has a deadline (ADR 0023),
   but nothing bounds the *wire*: a client can open a connection, send
   headers byte-by-byte forever, or hold idle keep-alive connections
   indefinitely. No `IdleStateHandler`, no header-read timeout, no
   connection cap. The one genuinely security-shaped operational gap.
9. **Aggregator limit hardcoded** (512 KB) — not configurable per server;
   the 413 path it produces is untested. `Expect: 100-continue` handling is
   delegated to Netty's aggregator — believed fine, never pinned by a test.
10. **No access log option** — metrics aggregate, but there's no per-request
    log line (an OBSERVABILITY system away; never written).
11. **No `Date` response header** (RFC SHOULD; trivial in the transport).

## Tier 4 — silently fell off the plan

12. **Auth/sessions.** Original v0.3 roadmap listed "sessions/auth systems";
    v0.3 shipped without them and the item vanished during check-off. The
    AUTHENTICATION phase is an empty name — no principal component, no
    auth-scheme primitives, nothing to hang a session on (which also blocks
    real `Set-Cookie` use cases, #5).
13. **Micrometer/percentiles** (ADR 0025 revisit clause) and **BoringSSL
    benchmarks** (ADR 0026/0030) — parked with triggers, still legitimately
    parked; listed for completeness.

## Tier 5 — subtleties worth pinning with tests (behavior currently accidental)

14. **`%2F` in paths**: `QueryStringDecoder.path()` percent-decodes *before*
    segmentation — an encoded slash may change how a path splits into route
    segments. The static-file layer re-defends itself (ADR 0029), but route
    matching semantics for encoded slashes are undefined and untested.
15. **Trailing slashes**: `/greet/` matches `/greet` (empty segments are
    filtered) — reasonable, but undocumented and untested as a contract.
16. **Two format markers on one entity**: nothing prevents an app system
    attaching both `JsonRequested` and `HtmlRequested`; two renderers then
    both fire and the higher-priority buffer silently wins.
17. **Pipeline misconfiguration is a runtime 500**: registering
    `ErrorComponent` producers with no renderer, or routes with no router,
    fails per-request instead of at startup. A `SystemPipeline.validate()`
    could catch structural gaps at boot.
18. **Despawning the request entity mid-pipeline** → the processor reads a
    response off a dead entity → 500. Legal-but-weird; untested.

## What this says about process

Three of the four Tier-1 items are *protocol-correctness* gaps invisible to
our test style: every test exercises routes we defined with methods we
chose. Nothing probes the negative space of the spec (methods we didn't
route, requests we didn't imagine). A small **HTTP-conformance test suite**
— HEAD, 405, OPTIONS, odd encodings, forms, binary bodies — would have
caught all of them and should arrive with the fixes, not after.

## Suggested shaping (for discussion, not decided)

- **v0.7 "protocol correctness"**: bytes request bodies + charset, HEAD,
  405+Allow, CORS system, conformance test suite (Tier 1 + #7, #14, #15).
- **v0.8 "state & sessions"**: Set-Cookie API, forms (urlencoded first),
  auth primitives + session component (Tiers 2/4).
- **Ops sprinkle** (any version): IdleStateHandler + aggregator config (#8,
  #9); access-log system (#10).
- SSE/streaming (old v0.7) slides behind protocol correctness.
