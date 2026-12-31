# ADR 0117 — Publish highlights from imported EPUBs

Implemented for Android. Owner verification pending. Extends [ADR 0101](0101-native-epub-reader.md) and [ADR 0045](0045-observable-highlight-delivery-status.md). Supersedes the local-only EPUB highlight rule in [ADR 0116](0116-reading-privacy-settings.md).

## Context

A reader can highlight a passage in a local EPUB without an account. The separate EPUB list lacked the publishing controls available on Nostr books. Its source is an imported file with local anchors, while Nostr highlights cite a signed chapter event.

## Decision

Use the shared Highlights list, composer, signer and outbox for both sources. Keep selections private by default and require explicit publication of each passage. Preserve existing per-import UUIDs and anchors. Older records with no heading or creation time use available section information and insertion order. Do not copy the private locator into public context.

Read the package metadata on open. Prefer a checksum-valid electronic ISBN, then the package identifier and other ISBNs. Consider an explicitly marked source ISBN only as a last resort because it can refer to a print edition. Show the citation and any surrounding text before signing. [Highlight threading](../HIGHLIGHT_THREADING.md) documents the external tags and fallback when an ISBN is absent. Keep file bytes, paths, raw identifiers, hashes and navigation anchors on the device.

Check the saved passage, import generation and signer account before and after signing. Verify the signed event against the exact draft. Persist the signed event and local UUID before delivery. Keep its link in the outbox even if writing the local publication marker fails. Removing an import deletes its private reading state while the signed delivery remains independent.

A chapterless queue entry must be a signed EPUB highlight with a valid citation. Retry the original event only at outstanding destinations. Use the existing offline local relay and validated remote routing rules. A Nostr chapter citation still requires its verified source and separate acknowledgements for both events. Settings shows the cited chapter explanation only for queues containing Nostr chapter deliveries.

## Verification

Open an existing imported book and check saved jumps, duplicate selections, guest access and private deletion. Preview an ISBN, a Gutenberg source and a book with bibliographic fields alone. Check cancellation, account changes and removal during signing. Verify offline publication, restart, mixed-queue retry and removal after queuing. Confirm an EPUB never sends a chapter and a Nostr highlight still waits for both acknowledgements.
