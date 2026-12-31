# ADR 0116 — Reading privacy and pending publications

Implemented for Android. Owner verification pending. Extends [ADR 0048](0048-progress-visibility-and-tracking-entry-points.md) and [ADR 0111](0111-route-scoped-reading-and-settings.md).

## Context

The reading list and finished history switches used the opposite convention from the label switch. The page omitted two other ways to publish reading activity. Highlights and reviews require individual signing decisions, and their delivery queues can outlive an account session.

## Decision

Use checked switches for public sharing. Map the existing device-only flags at the UI boundary and preserve stored choices. Require a ready signer session for changes and discard the preview on account changes. Preview reading list changes and finished books independently, with no preselection. Confirm that enabling label publication includes every existing and future label for the account.

Explain per-item publication and link to the existing tutorials. Imported EPUB highlights stay local. Keep signing, outbox ownership and relay policies unchanged. Reading progress & privacy, Account & Sync and Storage & Offline share device-wide pending counts, relay details and retry. Retry requires pending work and either validated internet or a configured local relay. Manual completion remains in Storage & Offline under [ADR 0060](0060-user-completion-of-pending-publications.md).

## Verification

Check private and mixed sharing preferences, cancelling previews, signing out while selecting entries, returning from each guide, and partial deliveries with and without a local relay. Confirm that re-enabling a list can resume paused work while unchecked private changes remain on the device.
