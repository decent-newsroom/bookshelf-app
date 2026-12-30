# ADR 0105 — External EPUB links and Gutenberg discovery

[ADR 0106](0106-gutenberg-source-lookup.md) supersedes the automatic selection rule below.

**Accepted and implemented in source.** Owner build and device verification are pending. Extends [ADR 0102](0102-blossom-epub-import.md).

My Books accepts public HTTPS EPUB links as well as picker documents. The existing public-address, redirect and archive-size restrictions apply to every download. A URL ending in a SHA-256 content address is checked against the downloaded bytes; other links have no expected content hash. All downloads use the existing bounded EPUB validation and installation path.

For recognized Gutenberg URL paths, search for the Gutenberg identifier using the existing publication search. Save a single matching Nostr publication to My Books through the existing directory flow and open it; use the local EPUB import when discovery fails, returns no match or is ambiguous. The URL is not persisted. This lookup is best effort and depends on the search service indexing the identifier.
