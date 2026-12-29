# ADR 0103 — Reader alignment takes precedence over publisher hints

**Accepted; owner build and device verification pending.** Extends [ADR 0101](0101-native-epub-reader.md).

## Context

EPUB publisher alignment hints could override the reader's Left setting, leaving text justified despite the selected preference.

## Decision

Apply the reader's selected paragraph alignment to shared text blocks regardless of publisher alignment hints. The existing specialized alignment settings for tables and preformatted blocks remain in effect. Preserve direction metadata separately.

## Consequences

Changing alignment applies consistently to imported EPUB text, including text with publisher alignment hints. Publisher-centered and other explicitly aligned text blocks follow the selected reader alignment.
