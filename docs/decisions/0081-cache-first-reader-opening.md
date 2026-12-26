# ADR 0081: Cache-first reader opening

- Status: Accepted
- Date: 2026-12-26
- Extends: 0078, 0079

## Context

Opening a saved book waited for online structure and chapter requests even when a usable snapshot was already available.

## Decision

Open saved reader snapshots and downloaded audiobook playlists immediately, then check the latest root and initially loaded chapter revisions in a separate cancellable job. Merge matching cached content into the result, retaining newer cached chapter revisions. If a changed root or previously available chapter revision is found, offer the user an update; acceptance fetches a complete non-regressing revision before writing the saved snapshot or staging replacement audiobook audio. Declining preserves the current copy. A result without publication revision changes may improve the existing reader session only if its snapshot is still current and no competing reader operation is active. Navigation cancels the job. Failures leave the local copy visible. Without a local copy, use the existing online or offline opening behavior.

## Consequences

Readers can start using available content without network latency and choose whether to update their cached copy. The initial check covers the root and the bounded initial chapter batch, so changes confined to later deferred chapters are discovered through other refresh operations. A background result may be discarded when another reader operation wins, and another open may fetch it again. Owner-run build, tests and device verification remain necessary.
