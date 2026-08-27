# 0029 — Static files: a system like any other, defended in layers

**Date:** 2026-08-27 · **Status:** accepted

## Decision

`StaticFileSystem(root)` — an ordinary BUSINESS_LOGIC system filtering on
`StaticFileRequest`, whose payload a wildcard route builds from
`remainingPath` (the field ADR 0014 predicted routing would one day need).
Misses attach `ErrorComponent`, composing with whatever error renderer the
app registered. Nothing in the transport knows files exist.

## The security section (the real content)

Serving files from a URL is the canonical path-traversal target. Defense in
layers, each pinned by a test:

1. **Normalize check**: `root.resolve(rel).normalize()` must still
   `startsWith(root)` — kills `../../etc/passwd`.
2. **Real-path check**: after existence, `toRealPath()` (symlinks resolved)
   must *also* be under the root's real path — kills a symlink inside the
   root pointing out, which layer 1 cannot see (`normalize()` is purely
   lexical; the test proves layer 1 alone would have served the secret).
3. **Uniform 404** for traversal, symlink escape, missing file, and
   over-cap files alike — a 403 would tell a prober "the defense noticed
   you", and different answers for missing-vs-denied let them map the tree.
4. **Size cap** (16 MB default): whole files are read into memory until
   streaming lands; unbounded reads would be a memory-DoS via one large
   file.

Also: blocking file IO (`Files.readAllBytes`) runs under
`withContext(Dispatchers.IO)` — the first real `Dispatchers.IO` use in the
codebase. The pipeline runs on the *sized* Default pool where a blocked
thread starves CPU work; IO is the elastic pool built for exactly this.

Content types come from an owned extension map, not
`Files.probeContentType` — the latter is installation-dependent (null on
minimal containers). Determinism beats cleverness in a header.

## Revisit when

- Streaming / `FileRegion` zero-copy (v0.5, with ADR 0028's sealed body).
- Caching headers (ETag/Last-Modified) when a real frontend sits on this.
