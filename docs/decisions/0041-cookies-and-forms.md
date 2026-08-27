# 0041 — Set-Cookie and forms: the half-built features completed

**Date:** 2026-08-27 · **Status:** accepted (GAPS.md Tier 2)

## Set-Cookie

`ResponseCookie` — framework-own (ADR 0021), safe defaults (`HttpOnly` on,
`SameSite=Lax`, path `/`), encoded by Netty's `ServerCookieEncoder`
(ADR 0014's never-hand-roll rule; cookie attribute syntax is a bug farm).
Two carriage routes, deliberately:

- `HttpResponseComponent.cookies` — for the system that *builds* the
  response (login sets its own cookie).
- `ResponseCookiesComponent` — the CORS pattern (ADR 0039) again, for
  cross-cutting setters (session refresh) whose response doesn't exist yet;
  merged post-pipeline, so cookies survive error renders.

Wire rule pinned by test: **one `Set-Cookie` line per cookie** — RFC 6265
forbids comma-joining them (a comma is legal *inside* cookie values), which
is exactly the multi-value header trap GAPS.md flagged.

## Forms

`formParams`/`formParam` on the request — lazy, and only when the declared
`Content-Type` is `application/x-www-form-urlencoded` (the first place the
framework respects the declared type; `jsonBody`'s leniency is still open).
Parsing is `QueryStringDecoder` once more: form bodies *are* query strings —
including `+`-for-space, which the conformance test pins. Multipart remains
future work (needs the non-flat body view ADR 0037 anticipated).
