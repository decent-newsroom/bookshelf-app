# ADR 0104 — Keep EPUB prose paragraphs in one reader block

**Accepted; owner build and device verification pending.** Extends [ADR 0101](0101-native-epub-reader.md).

## Context

Size-based splitting of a long paragraph creates separate Compose text layouts and forces a line break within the paragraph.

## Decision

Keep normalized prose flows in one text block, using their existing semantic boundaries. Preserve the existing chunking of verbatim text. Invalidate the saved pixel layout signature so existing positions are restored from their text anchors after the layout changes. Existing document byte and complexity limits remain in force.

## Consequences

Long prose paragraphs wrap naturally across the previous chunk boundary. Extremely long individual paragraphs require a larger single text layout, within the existing EPUB document size limit.
