# 0032 — Conditional requests: ETag, Last-Modified, 304

**Date:** 2026-08-27 · **Status:** accepted

## Decision

`StaticFileSystem` responses carry two cache validators, and honor their
request-side counterparts:

- **`ETag`**: `"size-mtimeMillis"` — changes when the file changes, cheap to
  compute from the stat we already do, no content hashing. (A hash-based
  strong ETag survives touch-without-change; size+mtime is the standard
  pragmatic tradeoff — nginx does the same.)
- **`Last-Modified`**: RFC 1123 format, GMT — mostly for older caches; also
  human-readable in curl output.
- **`If-None-Match` beats `If-Modified-Since`** (RFC 9110 §13.1.3): if the
  client sent an ETag, the date header is ignored entirely.
- **HTTP dates have second granularity**, so the mtime comparison truncates
  to seconds — comparing raw millis would spuriously re-send within the
  same second.
- A hit answers **304 with an empty body but the same validators** — the
  client needs the ETag repeated to keep revalidating.

Why bother when files stream cheaply: a 304 saves the *client's* time and
the *network*, not our disk — for assets fetched on every page load, the
saved round-trip payload is the whole point of the headers.

Live-verified: first request 200/349 bytes with ETag; revalidation with
`If-None-Match` → 304/0 bytes.

## A workflow note

This ADR's code triggered the first *user-triaged* detekt finding
(`ReturnCount` in `notModified`): the user chose "fix — hard to follow as
written", and the guard-chain became a single `when` mapping one branch per
RFC rule. The involve-the-user workflow (quiz round 3 feedback) is now live.

## Revisit when

- `Cache-Control` policies (max-age, immutable) — needs an opinion about
  asset fingerprinting first.
- Range requests, which interact with `If-Range`.
