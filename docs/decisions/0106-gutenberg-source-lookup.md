# ADR 0106 — Gutenberg source lookup

Accepted. Supersedes the automatic selection rule in [ADR 0105](0105-external-epub-links.md).

Gutenberg download and catalog links share an ebook number. For example, `/ebooks/97.epub3.images` maps to `https://www.gutenberg.org/ebooks/97`. Source searches can also return books numbered 979 or 9792, and the general search result limit can hide the intended book.

Use the existing connectivity and retry checks for two parallel publication searches. Query the `d` field with the trailing separator in `pg97-` and query `identifier` with the canonical source URL so editions with other naming conventions can appear. Inspect up to 100 results per request and keep the latest revision per coordinate. Offer openable publications matching the complete number from source metadata or, when unavailable, the publication identifier.

Even one match requires a choice. Show publisher keys and any cached names in the import sheet. Selecting an edition uses the existing save-and-open flow. The original EPUB remains available during and after discovery. Dismissing cancels discovery and retains the draft link. Results live only in the open sheet. If neither query yields a usable match, proceed with the original download. Cancellation propagates.
