# 0009 — Components are pure data; lifecycle hooks removed

**Date:** 2026-08-26 · **Status:** accepted

## Context

`Component` was an interface with `onAttach()`/`onDetach()` — every component
had to implement both, and nothing ever called them.

## Decision

`Component` is now a bare marker interface. Data lives in components; *all*
behavior lives in systems. Prefer immutable data classes; "changing" a
component means attaching a replacement.

## Why

The hooks were object-orientation reflexively applied to an architecture whose
entire point is separating data from behavior:

- **They invert the dependency direction.** A component with behavior knows
  about the world around it; ECS gets its composability precisely because
  components know nothing — any system can operate on any data.
- **They hide execution.** The pipeline's promise (ADR 0004) is that logic
  runs in a declared phase at a declared priority. A hook firing inside a
  command-buffer apply at a phase boundary is logic running *outside* the
  schedule — unordered, unfilterable, invisible to the scheduler's isolation
  reasoning.
- **The real need has a better shape.** "React to a component
  appearing/disappearing" is legitimate (e.g. release a pooled buffer on
  detach), and mature ECS frameworks serve it with *world-level* observers or
  event components processed by ordinary systems — the reaction stays in the
  schedule. We'll add that if and when a concrete case appears.

The mechanical tell that something was wrong: every implementor would have
stubbed both methods empty. An interface whose methods are universally stubbed
is charging rent and providing nothing.

## Revisit when

A real attach/detach reaction shows up in Phase 3+ — design world observers or
lifecycle *event components* then, keeping the reaction inside the pipeline.
