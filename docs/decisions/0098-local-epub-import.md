# ADR 0098: Local EPUB import foundation

Status: Accepted; extended by [ADR 0099](0099-local-epub-reader.md); owner build and device verification pending.

## Decision

Allow multiple EPUB files to be selected through the Android document picker without a Nostr account. Copy each original unchanged into app-private storage under `filesDir/bookshelf/epubs`; use its SHA-256 digest for exact-file deduplication. Keep parsed metadata and any extracted cover separately. Bound archive and entry expansion, reject unsafe paths and unsupported encryption, and disable XML external entities. The default My Books order places local EPUB cards after saved Nostr books. Removing a card after confirmation also deletes the local asset and metadata.

The import does not publish the file, extracted content, cover or local path. Local EPUB identities are not Nostr publication coordinates and do not enter the existing Nostr library synchronization.

## Scope and consequences

This import is a foundation, not the full [EPUB plan](../plans/epub-local-publications.md). ADR 0099 adds a Readium reader and local position; isolation, external publication identities, library cards, reviews, highlights and annotations remain incomplete. Imported metadata is limited to the fields currently extracted; no matching between different editions or files is attempted.
