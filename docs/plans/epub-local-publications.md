# Local EPUB publications

**Implemented in source. Owner verification is pending.** [ADR 0101](../decisions/0101-native-epub-reader.md) places reflowable EPUB 2 and 3 in Bookshelf's Compose reader. The original import layout is unchanged. Readium and its locator prototype have been removed from the application.

[ADR 0117](../decisions/0117-epub-highlight-publication.md) adds explicit publication of individual highlights to the original local-only scope recorded below.

## Implementation record

- My Books uses typed local EPUB hashes and saved Nostr rows. The picker reports individual import failures, retains successful imports and opens the private original through the native route.
- The package index validates archive names, expansion, package layout, required content and encryption. It preserves spine occurrences and supplies nested Contents from publisher navigation or bounded heading recovery. Reads and recovery do not use external resolvers.
- The reusable data-layer blocks represent text, semantic ranges, local image references and destinations. EPUB normalization uses a bounded semantic CSS subset. The Nostr adapter retains its legacy HTML spacing and selection projection.
- The reader shares its Compose surface, opening header, typography, navigation controls, and text selection. The header uses the same local EPUB cover as My Books. Local documents load by occurrence and render as lazy rows. JPG, PNG, GIF and WebP images use a bounded raster decoder, including when a cover page wraps one of those images in SVG. Other image types use the text alternative when supplied. Auxiliary notes keep return locations and stay outside progression.
- Device-local positions recover against UTF-16 text and context or a deterministic block. Independent atomic highlight files store private selections. The cache keeps normalized markup under `cacheDir/epub`. Settings can clear it independently of the original, metadata and reading state.
- Laid-out text in prose, verse, tables and captions supplies line-level positioning. Destinations without a text layout use the containing block. Cross-block passage selection, complex publisher layout and styled vector image rendering remain limited.

## Original implementation sequence

The sequence below describes the design inputs and verification requirements at the time of cutover. Its prototype references are historical.


Start with characterization tests. Steps 2 and 3 can proceed independently. Integrate both in steps 4–6 before switching My Books and retiring Readium in step 7. Keep each step reviewable with its own tests.

### 1. Capture the compatibility baseline

- Extend `EpubContentsTest` with small generated ZIPs containing real container, OPF, spine and navigation files. Exercise first import, duplicate detection and reopening from private storage. Use self-authored text and images.
- Pair equivalent XHTML and AsciiDoc excerpts. Record expected semantic order, displayed text, spans, targets, captions and UTF-16 ranges. Include old cached HTML and highlights. `AsciidoctorChapterRendererTest` uses a test annotation callback, so also capture production spacing and selection on Android.
- Exercise existing `ReaderNavigationTest`, `ReaderTextFormattingTest`, `HighlightReaderTest`, `ChapterLinkPolicyTest`, `ReaderContentCoordinatorOfflineTest` and `MyBooksProjectionTest` cases as the relevant code moves. Preserve the existing Nostr snapshot formats.

### 2. Extract shared blocks and the reader boundary

Today `BookshelfViewModel.openBook` can show a saved snapshot immediately. For newly prepared text, `ReaderContentCoordinator.prepareForDisplay` uses `ChapterHtmlCache.renderBook` and `AsciidoctorChapterRenderer` (`asciidoc-kmp`, CSS disabled). `ChapterSection` prefers `renderedHtml` and falls back to raw `content`.

The shared parser still needs to be extracted. `HtmlChapterContent` invokes `parseChapterContent` inside Compose `remember`. `ReaderChapterBlocks.kt` uses Jsoup only for selected structures. Ordinary fragments and surrounding text go through `parseChapterMedia` in `ReaderChapterHtml.kt`, with pattern-based media handling and a Compose `AnnotatedString.fromHtml` callback.

1. Move reusable structure, text, inline ranges, media and destination parsing into a non-UI component under `data/rendering`. Evolve `ReaderChapterPart` into a common representation. Keep colors, font metrics, `AnnotatedString`, inline content and click listeners in the Compose adapter. Preserve support for current and legacy AsciiDoc fragments.
2. Keep one canonical displayed-text projection for selection, anchors and future consumers. Pin paragraph spacing, verse whitespace, U+FFFC image placeholders, figure caption offsets including leading text, table cell newlines and legacy highlight recovery. Use UTF-16 offsets with exclusive ends and safe Unicode boundaries. Verify these against step 1 before routing EPUBs through the parser.
3. Generalize only the inputs consumed by `ReaderScreen`, `ReaderNavigation` and chapter selection. Use typed publication identity, display metadata, occurrence/parent/depth and entry kind, lazy document access, asset resolution, resume callbacks and available actions. Adapt `BookDetail` and `PublicationOutlineNode` at this boundary. Their references, event kinds and coordinates stay in the Nostr source. Keep its verification, fetching, batching, offline snapshots, revision checks, tracking and delivery unchanged.
4. Share selection and private text anchors. `ReaderHighlight` and `BookshelfViewModel.saveHighlight` currently require an original `NostrEvent`. Separate private anchor data from publication evidence, preserve existing records and require verified evidence for Nostr publication. Never fabricate a chapter, event or coordinate. Expose only supported actions. Local highlights remain private. The same blocks must be readable outside Compose by [NAR-03](native-book-narration-phase-1.md#nar-03--implement-text-extraction) and future search.

### 3. Index the package safely

- Extend `EpubRepository` to resolve `META-INF/container.xml`, the OPF manifest and ordered spine `itemref` occurrences. Check package and per-item layout, encryption and required media types when building the package index. Distinguish invalid archives, exceeded limits, fixed layout and unsupported DRM.
- The importer currently checks encryption method names. For the existing font-obfuscation exception, also verify that every `CipherReference` resolves uniquely to an unused font in the manifest. Reject missing, ambiguous or non-font targets. Add a fixture declaring font obfuscation on XHTML.
- Preserve current ceilings of 256 MiB input, 10,000 entries, 64 MiB per expanded entry, 512 MiB expanded total, 4 MiB XML, 256 XML levels, 100,000 XML elements and 16 MiB covers. Count bytes actually read, reject duplicate or unsafe entries and keep external entities and DTD processing disabled. Bound enumeration before allocating collections.
- Unify `resolvePath` and `archivePath`. Split fragments from paths, decode once, normalize relative to the declaring file and match exact validated archive entries. Allow `../` within the archive. Reject escapes above root, absolute filesystem paths, authorities, schemes, backslashes, malformed escapes and ambiguous aliases. Resolve fragment-only links against the current document. Ignore publisher base overrides. Never pass an archive reference to a filesystem or URL loader.
- Move listing and removal off the UI thread too. Check cancellation while copying, inflating, indexing and traversing. Propagate cancellation through recovery handlers, close streams and clean incomplete writes. One invalid file in a batch must yield a specific, recoverable error without hiding successful imports.

### 4. Normalize one document at a time

Parse supplied local XHTML bytes with Jsoup. Feed sanitized semantic markup directly into the shared parser, bypassing AsciiDoc conversion. Preserve text nodes, Unicode, language, direction, inline order and meaningful whitespace. Unwrap unknown safe elements and retain readable descendants. Never display raw XHTML as the fallback.

| Input | Native result |
| --- | --- |
| Headings, paragraphs, dialogue, ordered and unordered lists | Preserve levels, nesting, numbering, order and paragraph boundaries. Avoid repeating a generated chapter title above the same heading. |
| Strong, italic, emphasis, superscript, subscript and inline code | Preserve nested runs and link ranges, including across line breaks. |
| Block quotes, epigraphs, attribution, poetry, preformatted and literal text | Keep attribution, line breaks, intentional indentation and blank lines. Preserve line-internal styling. |
| Rules, decorative scene separators, figures and inline images | Keep meaningful breaks and ornaments, alt text and selectable captions in order. |
| Tables, footnotes, endnotes and cross-references | Keep headers, spans and captions. Preserve note text, links and return destinations. Degrade oversized table layout to ordered readable cells within limits. |

Allow only bounded semantic hints from inline styles and local stylesheets, using simple selectors. Recognize emphasis, vertical alignment, preserved whitespace, verse indentation, alignment cues, hidden non-reading content and distinctions between prose, quotes and verse. Keep referenced notes reachable. Ignore arbitrary layout, colors, fonts, sizes, line heights, imports and URL-bearing rules. Bookshelf preferences win. Drop scripts, handlers, forms, frames, executable embeds and active media. Never execute publisher code or automatically load remote resources.

Use typed local image references scoped to the book and originating XHTML. Validate manifest membership, type, byte count and decoded pixel bounds before display. Reuse `ChapterFigureImage`, `chapterInlineImage`, caption handling and `ContentScale.Fit` with a network-free local source. Preserve alt text on failure. Keep `ChapterRemoteImage`, `isPublicMediaUrl`, `AppGraph.chapterImageLoader` and guarded audio transport restricted to their existing remote use.

Set explicit budgets for document bytes, DOM depth and node count, CSS work, block count, table dimensions, decoded pixels and concurrent work. Exercise each limit and one beyond it before cutover. Fail safely with a readable explanation if a whole chapter cannot be processed. Recovery samples are never chapter bodies.

### 5. Connect outline, links and lazy reading

- Derive the reading stream from linear spine order. Key each occurrence by file hash, spine ordinal and canonical manifest path. Keep repeated paths distinct. Use the existing hierarchical Contents presentation with independently keyed nodes and optional targets. Prefer EPUB 3 nav, then EPUB 2 NCX and legacy HTML contents. Preserve groups and fill gaps from bounded heading samples, document titles or numbered sections. Keep uncovered spine entries reachable even when other TOC entries are valid.
- `ReaderNavigation` currently indexes one list item per chapter. Map each Contents destination to an occurrence plus optional decoded fragment. For example, `Text/part.xhtml#one` and `Text/part.xhtml#two` share one body and have separate jump targets. Map IDs and named anchors to block and UTF-16 offsets during normalization. For unlabelled blocks use the stable source element path and text-run ordinal. Keep identity independent of TOC labels, pagination and cache version.
- Load a target before scrolling, wait for layout and use the visible anchor to highlight its section and ancestors. Prefer the current occurrence for same-document links. For repeated resources without other context use the first matching spine occurrence. A missing fragment falls back to the document start with feedback. Resolve linked auxiliary notes only from validated local manifest XHTML, with a return to the original passage and no extra linear progress. Send only explicit external taps through `ChapterLinkPolicy` and normalized-host confirmation.
- Reuse the reader's lazy list, controls, navigation, typography and progress observations. `ChapterPartRenderer` currently iterates all parts of a composed chapter. Split large bodies into bounded lazy groups with stable keys and cumulative offsets. Retain the package index for the open session, load the visible or requested chapter first, bound adjacent prefetch and decode images on demand. Avoid whole-archive scans on navigation. Run ZIP access on IO and parsing off main. Cancel stale requests on navigation, close and removal, ignoring late results.

### 6. Persist native reading positions

| Lifetime | Proposed storage and rules |
| --- | --- |
| Local import | Keep `filesDir/bookshelf/epubs/<sha256>.epub`, `.json` and optional `.cover` unchanged. Reuse the original bytes as authority. Build missing indexes locally on demand without picker access or reimport. |
| Durable local state | Use an independent atomic `<sha256>.position.json` beside the import. Keep it out of Nostr stores, `bookshelf_reader.xml` device transfer and cloud backup. Share appearance preferences. |
| Disposable derivatives | Use `cacheDir/epub/` keyed by hash, normalization version and canonical resource. Bound disk and memory use, write atomically, evict least recently used entries and rebuild corrupt or stale data offline. Include size and clearing in Settings. Leave `ChapterHtmlCache` and Nostr snapshot controls independent. |

Open at an explicit target, otherwise restore a valid native position. With neither, start at the first readable section. Save occurrence, fragment or deterministic block key, text offset, short context and a layout-specific scroll hint. Revalidate anchors after normalization changes, preferring context recovery within the document over stale pixels. Observe only laid-out reading positions. Coalesce scroll updates and flush on exit. Never save a placeholder, a transient note, or a stale session's observation over the last good position.

Use the linear spine ordinal and approximate fraction through the current resource for local progress. Contents aliases, lazy groups and auxiliary notes do not increase the denominator. Reserve 100% for a verified end of the final readable occurrence with complete order and no missing content. Do not trigger Nostr tracking or completion.

Cache clearing must preserve the book, cover, metadata, progress and private highlights. Confirmed removal cancels pending writes and deletes only the selected book's original, metadata and backups, cover, native position and derivatives. Check cleanup after restart and reimport.

### 7. Switch My Books and retire Readium

Exercise the native route through `onOpenEpub` with the fixtures below before making it the default. Replace the shelf coordinate workaround with a typed local key and keep local rows out of Nostr synchronization, signing, ratings, reviews, tracking, broadcast and download actions. Surface unsupported books without invoking a second reader or deleting the import.

Port useful cases from `EpubReaderContentsTest` and `EpubReaderTypographyTest`. Once supported books pass the native checks, remove `EpubReaderActivity`, its manifest entry, obsolete `ui/epub` navigation and controls, and `readium-shared`, `readium-streamer` and `readium-navigator` from `app/build.gradle.kts`. Drop `fragment-ktx` only if unused. Remove the prototype locator storage code. Repeat acceptance on the Readium-free build and update the implementation record, architecture and Unreleased entries.

## Acceptance checklist

Fixture coverage is in source. The [owner runs builds, tests and device verification](../DEVELOPMENT.md#build-and-test-ownership).

- [ ] **Reading parity** — Compare paired AsciiDoc and EPUB fixtures for prose, dialogue, styled verse, lists, tables, quotations, scene breaks, multilingual text, RTL and emoji. Compare blocks, spans, selectable ranges and caption offsets. Check Paper, Sepia and Night, font, size, spacing, alignment, rotation and large text.
- [ ] **Navigation** — Exercise EPUB 2 NCX and EPUB 3 nav, absent and partial TOCs, nested divisions, repeated spine paths, multiple anchors per resource, encoded paths, cross-file notes and backlinks. Check jump, forward, backward and resume without duplicated or missing text.
- [ ] **Offline and privacy** — Import multiple files, deduplicate, open supported books, view illustrations, clear caches and reopen in airplane mode. Also instrument online opens to assert zero automatic publication requests, including DNS, media, CSS, relay and signing work. Confirm external HTTPS links require a tap and approval.
- [ ] **Untrusted inputs** — Exercise malformed ZIP/XML, duplicates, traversal and encoded escapes, expansion and parse limits, entities, scripts, event handlers, remote resources, malicious images, fixed layout and DRM. Require safe failures or readable fallback, with no external reads or execution.
- [ ] **Native resume and lifecycle** — Check first open, restart, process death, reflow, interrupted writes, missing or corrupt positions and cache or parser version changes. Confirm that cache clearing preserves originals and progress, and that removing and reimporting a book starts it fresh without affecting other titles.
- [ ] **Performance** — Test many chapters and one large XHTML resource with images. Observe bounded memory and cache growth, responsive jumps, cancellation and no full-book rendering or repeat package scans.
- [ ] **Regression and retirement** — Recheck verified Nostr opening, offline snapshots, updates, nested Contents, highlighting, progress, tracking and guarded media. Check the final manifest, source, tests and dependency graph for remaining Readium requirements.

## Deferred work

Keep external edition identifiers distinct from exact-file hashes. Library cards, reviews and public highlights need a separate identity and explicit sharing decision. The earlier proposal's ISBN, NIP-73, NIP-22 and NIP-84 examples remain available in this file's history at `84d7e0e`. Cross-edition matching, notebooks, narration, publication-wide search, media overlays and encrypted sources are outside the first EPUB release. No separate EPUB implementations of these features are planned.
