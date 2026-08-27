# 0042 — Sessions and auth: the AUTHENTICATION phase gets its contract

**Date:** 2026-08-27 · **Status:** accepted (user-selected: server-side store)

## The model (user's pick over signed cookies)

Cookie carries an opaque 128-bit `SecureRandom` id — unguessability *is* the
security model; data lives behind `SessionStore` (suspend interface — a
Redis impl is one class away) with an in-memory implementation: sliding TTL,
expiry-on-access, no background sweep (documented trade: zero threads,
bounded staleness). The decisive property over signed cookies: **revocation
is `store.delete(id)`** — pinned by the test where a deleted session stops
authenticating on the very next request.

## The auth contract

- `SessionSystem` (AUTHENTICATION phase) resolves cookie → store → attaches
  `SessionComponent`, plus `PrincipalComponent` when the session carries the
  `principal.*` keys. **Session ≠ authentication** — an anonymous session
  (a cart) attaches no principal; a test pins the distinction.
- `PrincipalComponent(id, name)` is the phase's whole contract: downstream
  systems filter on *that the request is authenticated*, never on how.
- `AuthGuardSystem` (VALIDATION): `with = {AuthRequired}, without =
  {Principal}` → 401 as error data, rendered like every error (ADR 0036).
  Declarative auth is a filter, not an interceptor chain.

## Route markers — the third ask finally forced the API

`AuthRequired` needed to ride routes *alongside* payloads, and the
single-payload limitation had already pinched twice (format markers in
v0.6, CORS-per-route hypothetical in ADR 0039). `Route` gains
`markers: List<Component>`; the DSL takes varargs:
`get("/me", AuthRequired) { MeRequest }`. Parameter-order lesson paid for
live: `markers` must precede the `payload` parameter or Kotlin binds
trailing lambdas to the wrong slot — the compile error was the reminder
that DSL ergonomics are part of the API contract.

Demo lifecycle verified live: anonymous `/me` → 401; form login → cookie;
authenticated `/me` → principal JSON; logout → revoked server-side + Max-
Age=0 cookie → 401 again.

## Revisit when

- Credential verification (password hashing) — deliberately out: the
  framework owns the *shape* (principal, guard, session), apps own identity.
- Session fixation hardening (rotate id on login) — worth an ADR when a
  real login flow lands.
