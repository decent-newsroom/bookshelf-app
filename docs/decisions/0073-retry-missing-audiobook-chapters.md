# ADR 0073 — Retry missing audiobook chapters

- Status: Accepted
- Date: 2026-12-10
- Extends: ADRs 0061 and 0064

## Context

Chapter lookups can return partial results when a relay times out or an HTTP batch fails. The player can open with a usable subset of an audiobook, including for a title without an offline download.

## Decision

- Resolve book sections with best-effort HTTP batches by event ID and by coordinate. Keep verified events from successful batches and continue after a failed batch. Propagate cancellation.
- Show an accessible retry icon in the Chapters header when a section event or a retryable division is missing. Require validated internet and keep the open playlist visible while the request runs. Distinguish an unloaded chapter from a loaded section without valid audio metadata.
- Recheck the outline of the open publication and reuse loaded sections that match its references. Apply recovered sections in publisher order and retain the current playback occurrence and offset when rebuilding the active queue. Cache the recovered metadata through the reader snapshot for saved books. Offline downloads continue to use their separate explicit update action.

## Owner verification

- Open an undownloaded audiobook with a section temporarily unavailable. Confirm the playable chapters remain usable, then restore the section source and use the retry icon. Verify chapter order, playback position, and the icon disappearing when all sections resolve.
- Leave one section unavailable after a retry and confirm the icon remains usable. Check that the icon is disabled offline and that closing the player cancels its request.
