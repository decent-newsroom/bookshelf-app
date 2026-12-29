# ADR 0101 — Read local EPUBs in the native Compose reader

**Accepted and implemented in source.** Owner build and device verification are pending.

Extends [ADR 0076](0076-structured-chapter-blocks.md) and [ADR 0098](0098-local-epub-import.md). Supersedes [ADR 0099](0099-local-epub-reader.md) and the Readium-specific parts of [ADR 0100](0100-epub-contents-recovery.md). Its bounded local contents recovery remains applicable.

## Context

The separate navigator duplicates reader controls, adapts only some preferences and supplies its own pagination, navigation and locators. The current integration leaves script execution and automatic remote requests unresolved. Bookshelf already renders selectable structured text and can recover an outline from local EPUB files. Sharing this work gives both sources the same reading experience and makes offline reading independent of a browser runtime.

## Decision

Treat EPUB as an input format. Support unencrypted, reflowable EPUB 2 and 3 with local XHTML. Optimize for prose, nonfiction and poetry. Report fixed-layout books, unsupported encryption and unsupported required content with recoverable errors. No fallback reader.

```text
Verified Nostr chapter → asciidoc-kmp → CSS-free HTML ──┐
                                                        ├→ shared blocks → Compose
Local EPUB → validated package/spine → normalized XHTML─┘
```

- Extract structural and inline parsing from the reader UI. Use Jsoup locally, retaining ordered text, semantic spans, destinations and media references. Compose owns typography, layout, selection and interactions. Accept limited publisher hints for meaning such as emphasis or verse whitespace. Omit publisher themes, embedded fonts and arbitrary CSS layout. No EPUB-to-AsciiDoc step, Pandoc, conversion service or WebView.
- Adapt the existing reader at the point where it needs identity, metadata, an outline, lazy chapter documents, assets and actions. Leave Nostr verification, sources, snapshots, revisions and synchronization behind the Nostr adapter. No synthetic events or coordinates. A spine occurrence identifies reading order. Several nested Contents targets can address different anchors within it without repeating the body.
- Treat inputs as untrusted. Bound reads, expansion, parsing, image decoding and cache size. Do cancellable work off the UI thread. Discard executable and interactive content. Resolve local resources only within the validated archive. No automatic external requests, including through the Nostr media loaders. Explicit external links use the existing HTTPS policy and confirmation.

## Storage and resume

Keep the original under `filesDir/bookshelf/epubs` and its SHA-256 identity, metadata and cover. Store native reading positions separately from Nostr and disposable data, using deterministic occurrence and text anchors. EPUB support has never shipped, so the first release needs no Readium locator migration or compatibility layer.

Cache only regenerable, versioned derivatives under `cacheDir`. Eviction, clearing and parser upgrades preserve originals and progress. Confirmed removal clears the import, its positions and derived data. No book, asset, local anchor or reading activity enters Nostr.

## Consequences

Bookshelf assumes responsibility for package indexing, navigation, text fidelity and safe resource access. Complex layouts can lose visual detail. Keep selections and private anchors usable by shared features. External publication identity, social features, narration and search are separate work.

The [implementation record](../plans/epub-local-publications.md) tracks owner acceptance on the Readium-free build.
