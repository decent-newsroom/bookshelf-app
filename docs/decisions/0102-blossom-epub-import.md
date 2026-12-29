# ADR 0102 — Import EPUBs from Blossom links

**Accepted and implemented in source.** Owner build and device verification are pending.

## Context

Readers may already store EPUBs as content-addressed Blossom blobs and need an offline copy in My Books.

## Decision

Accept public HTTPS blob URLs whose final path component contains a SHA-256 hash, optionally followed by an extension. Download on the IO dispatcher with a size limit and no HTTPS-to-HTTP redirects. Verify the downloaded bytes against the link hash before deduplication and the existing bounded EPUB validation and installation. Errors leave no installed partial import. Do not retain the link or credentials. The resulting copy has the same identity, storage, reading and removal behavior as a document-picker import. Authentication-required blobs are outside this flow.

## Consequences

Import requires network access and a public blob URL, but subsequent reading is offline. The server sees the request. Signed or query-bearing URLs may be used but are not stored as publication metadata.
