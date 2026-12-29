# ADR 0098: Local EPUB import foundation

Accepted. [ADR 0101](0101-native-epub-reader.md) retains this import foundation. Owner build and device verification are pending.

## Decision

Allow multiple EPUB files to be selected through the Android document picker without a Nostr account. Copy each original unchanged into app-private storage under `filesDir/bookshelf/epubs`; use its SHA-256 digest for exact-file deduplication. Keep parsed metadata and any extracted cover separately. Bound archive and entry expansion, reject unsafe paths and unsupported encryption, and disable XML external entities. The default My Books order places local EPUB cards after saved Nostr books. Removing a card after confirmation also deletes the local asset and metadata.

The import does not publish the file, extracted content, cover or local path. Local EPUB identities are not Nostr publication coordinates and do not enter the existing Nostr library synchronization.

## Scope and consequences

The [implementation record](../plans/epub-local-publications.md) tracks native reading under [ADR 0101](0101-native-epub-reader.md). Imported metadata is limited to the fields currently extracted. Matching editions and publishing library cards, reviews or highlights remain separate decisions.
