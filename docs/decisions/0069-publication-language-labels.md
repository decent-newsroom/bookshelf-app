# ADR 0069 — Publication language labels

Status: Superseded by [ADR 0070](0070-publication-labels-in-book-details.md)

Date: 2026-12-10

Publication indexes can carry labels for multiple purposes, including licenses and languages. The shared publication mapper uses the mark on each lowercase `l` tag to identify the language namespace. [NIP-32](https://github.com/nostr-protocol/nips/blob/master/32.md)

Use the first nonblank label marked `ISO-639-1` in publisher order for the single Language field. Accept an explicit mark when the event has no uppercase `L` tags. When the event has `L` tags, require a matching `ISO-639-1` declaration. An unmarked label without a declaration implies `ugc`. If no language label qualifies, omit the Language row.

Existing cached summaries can retain the previous value until their publication metadata is refreshed.
