# 0014 — Request and response are components; hand-rolled parsing deleted

**Date:** 2026-08-26 · **Status:** accepted

## Context

Two pre-existing model classes (`RequestContext`, `RequestObject`) predated
the ECS core and didn't fit it: mutable `var` fields, a `contentBuffer` for
manual chunk accumulation (obsolete — `HttpObjectAggregator` already delivers
complete requests), routing fields for a router that doesn't exist, and a
hand-rolled query parser that **didn't URL-decode** (`name=Anna%20Lee` would
greet "Anna%20Lee") and dropped duplicate keys.

## Decision

The request enters the ECS *as data on the entity*, like everything else:

- **`HttpRequestComponent`** — immutable; method, uri, decoded path, decoded
  multi-value query params, headers, body. Systems that derive new facts
  (route match, auth principal) attach *new* components; nobody edits the
  request.
- **`HttpResponseComponent`** — status + content type + body, attached by
  whichever system decides the outcome. The one-component-per-type rule
  (ADR 0008) gives override semantics for free: a later phase attaching a
  response *replaces* the earlier one — that's how an error page will beat a
  half-built success response, with no special mechanism.
- Both live in `io.ecsweb.core.http` alongside the transport code; the `ecs`
  package stays HTTP-free. The dependency points one way: the transport
  adapter knows the ECS, never the reverse.

Parsing: **`QueryStringDecoder`** (already on the classpath, ADR 0006's
`netty-codec-http`) replaces the hand-rolled parser — URL-decoding of path
and parameters, multi-value keys, edge cases handled by a decade-hardened
implementation. The fix for the TODO item "URL-decode the params" was
*deletion*, not repair: don't hand-roll what the platform provides, especially
in parsing, where the edge cases are where the bugs (and CVEs) live.

The old `RequestContext.path`/`params` also had an init-order trap — computed
once from a `var uri` in the class body, silently stale after reassignment.
Immutability removes the entire bug class rather than the one bug.

Both old classes are deleted. Fields we'll want again (`remainingPath` for
routing) will be reborn as components of the router that actually uses them
(`RouteMatchComponent`), owned by the feature instead of speculatively global.

## Revisit when

- Routing lands: `RouteMatchComponent` (pattern, path params, remaining path).
- Non-text bodies: `body: String` becomes bytes + charset when uploads matter.
- JSON: serialization returns (ADR 0005 anticipated this) as response-body
  encoding in the transport layer or a `POST_PROCESSING` system.
