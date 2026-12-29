# ADR 0100: EPUB contents recovery

**Partly superseded by [ADR 0101](0101-native-epub-reader.md).** Retain bounded archive recovery, nested groups and distinct fragments. The native plan replaces [Readium](0099-local-epub-reader.md) as the source of reading order, preferred contents, navigation lifecycle and locator-based section selection. The decision below records the prototype. Owner verification of the native reader is pending.

## Context

Readium can open a book whose navigation document has no usable contents. Its reading order can contain untitled resources, so displaying the file paths gives little help finding a chapter.

## Decision

Keep Readium responsible for rendering, navigation and resume. Build an in-memory outline after attaching the navigator so page turns and locator saving can proceed independently. Prefer Readium's table of contents when it has at least two distinct local destinations, or one for a single-document book. Count different fragments as separate destinations.

When needed, read bounded samples from the imported ZIP on the IO dispatcher. Try EPUB 3 navigation, EPUB 2 NCX and legacy HTML contents. Preserve groups and fragments, and resolve links relative to the document that declares them. Allow jumps only to local resources in Readium's reading order. If no usable outline is found, sample documents for headings and titles, then use numbered sections. Small spines can also expose individually anchored headings.

## Consequences

Existing imports benefit when reopened. Recovery adds no persistent state or network requests. Large or irregular documents may still show numbered sections. Readium often reports only the current resource, so an exact subsection within a shared resource can be ambiguous. The sheet retains the last selected section within that resource when an anchor is unavailable.

Device checks should cover nested and missing contents, two targets in one file, changing chapters, reopening at a saved position, and Paper, Sepia and Night on narrow and landscape screens.
