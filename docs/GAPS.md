# Gap analysis — where the framework actually stands

---

# Audit #3 (2026-08-28): RFC conformance + framework parity

Third sweep, new method: triangulate against RFC 9110/9111/9112 *and* what
Ktor/Spring-class frameworks ship. Live-probed with raw sockets where the
spec corner allowed it (evidence inline).

## Tier 1 — conformance violations & security (probed)

1. **Missing `Host` header is accepted.** Probed: `GET /health HTTP/1.1`
   with no Host → **200**. RFC 9112 §3.2: MUST answer 400. Trivial check in
   the handler.
2. **Absolute-form request targets break routing.** Probed:
   `GET http://example.com/health HTTP/1.1` → **404** (the scheme becomes a
   path segment). RFC 9112 §3.2.2: servers MUST accept absolute-form. Fix
   in `HttpRequestComponent.from`: strip scheme+authority before path
   parsing.
3. **No CSRF protection anywhere** — while we ship cookie sessions + form
   parsing + an HTML-site example. A state-changing form POST rides the
   session cookie automatically; SameSite=Lax mitigates cross-*site* POSTs
   but is not a CSRF story by itself. Every comparable framework ships
   CSRF middleware; ours would be an ECS-natural pair (token-issuing system
   + validating guard, same shape as AuthGuard).
4. **Negotiated responses don't emit `Vary`.** FormatNegotiation switches
   the body on `Accept`/cookie/param, but only CORS sets `Vary: Origin` —
   a shared cache may serve the HTML variant to a JSON client (RFC 9111
   cache-correctness bug). One header in the negotiation system.
5. **Oversized headers answer 400, not 431.** Probed: 20KB header → 400
   (our decoderResult catch-all). 431/414 exist to tell clients *what* to
   shrink; Netty's exception types distinguish the cases.
6. **`OPTIONS *` answers 404** (probed). RFC 9110 §9.3.7's server-wide
   OPTIONS; niche, one router special-case.

## Tier 2 — HTTP/REST maturity (unprobed; absent by construction)

7. **No write preconditions**: `If-Match`/`If-Unmodified-Since` → 412 is
   *the* HTTP optimistic-concurrency mechanism (lost-update protection for
   PUT/PATCH); we only do read-side 304s on static files. Real REST
   frameworks treat this as table stakes.
8. **Errors aren't `problem+json` (RFC 9457)**: our `{status,message}` is
   ad-hoc where a standard exists; adoption is one renderer swap
   (`ErrorRenderers.PROBLEM_JSON`) plus content type.
9. **Accept parsing ignores q-values** (documented as deliberate in
   ADR 0036; still a spec gap for proactive negotiation).
10. **No `remoteAddress` on `HttpRequestComponent`** — systems cannot know
    the client IP (rate limiting, audit logs, geo). And behind a load
    balancer, no `Forwarded`/`X-Forwarded-*` handling means wrong
    scheme/client even once exposed. Frameworks solve both together.
11. **Range requests** (206/416/`Accept-Ranges`) — standing "Later" item;
    FileRegion already supports offsets.

## Tier 3 — framework parity (what Ktor/Spring users would miss first)

12. **No shipped test-kit.** `testRequest`/`EchoSystem` live in core's
    *test* sourceset — apps can't import them; every consumer re-invents
    request builders. Gradle's `java-test-fixtures` publishes exactly this.
    The single biggest DX gap vs any real framework.
13. **No security-headers helper** (HSTS, X-Content-Type-Options,
    X-Frame-Options, CSP) — a trivial always-on system in every framework;
    one OBSERVABILITY-adjacent system here.
14. **Auth schemes**: only session cookies attach a principal. Basic and
    Bearer/JWT authenticators are missing — the `PrincipalComponent`
    contract (ADR 0042) makes them drop-in AUTHENTICATION systems.
15. **No rate limiting** — ECS-natural (PRE_ROUTING system + registry,
    keyed on the currently-missing remote address, #10).
16. **No external configuration story** — ports/timeouts/policies are
    constructor args only; fine philosophically, but no documented pattern
    for env/config-file binding.
17. **OpenAPI generation** — an *opportunity* more than a gap: routes are
    already data (ADR 0018), so spec generation needs no annotations or
    reflection, unlike the frameworks. Unbuilt.
18. Standing, still-parked: multipart + compression (ADR 0044 Tier A,
    awaiting a demanding scenario), WebSockets (Tier C), HTTP client
    guidance (audit #2 P6).

## Reading the three audits together

Audit #1 found *absence* (checklist vs spec), #2 found *friction* (building
real apps), #3 found *divergence* (vs peers and the letter of the RFCs).
Remaining Tier-1 items are small fixes; the strategic items are the
test-kit (#12) and the security cluster (#3, #13, #14, #15) — which chain
naturally: remote address → rate limiting; CSRF → sessions; schemes →
principal.

## Suggested shaping (for decision, not decided)

- **v0.11 "conformance & cache correctness"**: Host check, absolute-form,
  Vary, 431/414, OPTIONS *, preconditions/412, problem+json option
  (Tier 1 + #7, #8) — small, mostly transport/router.
- **v0.12 "security & identity"**: remoteAddress + Forwarded, CSRF system,
  security-headers system, Basic/Bearer authenticators, rate limiting
  (#3, #10, #13–15).
- **v0.13 "DX"**: test-kit via test-fixtures, config pattern doc, OpenAPI
  generation from routes (#12, #16, #17).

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
