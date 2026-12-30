# ADR 0111 — Route-scoped reading state and Settings operations

Accepted for Android. Extends [ADR 0110](0110-feature-state-and-lifetimes.md). Verification of this cleanup is pending.

## Context

The activity host was carrying local EPUB files, media adapters, storage settings and a tab factory alongside its navigation actions. The app root observed every search draft and position update to produce a single coordinate-indexed map of reading badges. When two editions shared a coordinate, their order in that map could determine which edition appeared complete.

## Decision

Keep the existing activity and process lifetimes. Construct the nine cross-screen feature models through the activity's ViewModel store. My Books and Settings use a shared tab factory on first visit. Pass reader resources directly to the UI. Confirmed EPUB writes use the retained library scope. The picker, edition lookup and refresh of visible rows follow the route.

Collect state at the point of use. Home and My Books compute saved positions for Continue Reading and sorting. Each other cover resolves its displayed edition when composed. The text reader reuses its publication fingerprint across scroll observations. Search submissions, reader sessions and Settings operations have explicit states. A reader that never displayed content cannot flush progress.

During an account switch, hide reading and label data until both stores have switched to the same current signer. A ready guest is a distinct state. Skip an obsolete label switch if the signer changed during the reading load.

Storage statistics and pending publications have independent owners. Settings coalesces overlapping scans, reads each outbox from its revision stream, and retries failed reads on refresh. Each queue retains its dispatcher. Clearing caches never clears a publication.

## Consequences

Changing the search draft or scrolling through a chapter no longer requires rebuilding an application-wide badge map. Delivery notices and cache statistics can update independently. There are no changes to storage formats, networking protocols, or the user's publication choices.

The owner should verify a revised edition beside its saved copy, rotation during import, returning to a matched chapter, changing signers during a load and reconnecting after an offline search. Use Compose recomposition counts to assess performance on a device.
