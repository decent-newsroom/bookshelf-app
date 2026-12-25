# ADR 0078: Batched reader content

- Status: Accepted
- Date: 2026-12-25
- Extends: 0030, 0061

## Context

The 500-body opening limit left later chapters inaccessible in large publications. Raising the eager limit would increase network work and rendering latency, and would multiply retained untrusted content.

## Decision

Resolve the bounded publication outline as before, but initially fetch 50 text chapter bodies and represent other known leaves as deferred placeholders. Selecting a deferred or unavailable chapter loads its 50-chapter batch, preserving occurrence identities and positions. A batch retains at most 500 available bodies in the active result. Unresolved outlines can be retried. Existing outline resource limits and the requirement for complete structure before claiming whole-book progress remain in force.

Saved snapshots retain deferred placeholders and merge previously downloaded matching bodies. A reader action downloads remaining known chapters in bounded batches, atomically persisting each batch. Partial failures are reported and prior snapshots remain usable. Offline reading uses downloaded content only. Snapshots are limited to 5,000 chapter slots and 16 MiB per book; the cache has a 256 MiB total budget and 32-entry limit with least-recently-used eviction. Old snapshots retain the separate historical 500-chapter completeness safeguard. Audiobook paths retain their existing body limits. Text refresh's original limit is superseded by [ADR 0079](0079-batched-book-refresh.md).

## Consequences

Large text books no longer stop at the first 500 known chapters. Network availability, outline limits, and snapshot capacity can still prevent a complete offline copy; the reader reports incomplete downloads. Full offline copies can use more memory when opened because snapshot decoding remains whole-buffered. Owner-run build, tests, and device checks remain necessary.
