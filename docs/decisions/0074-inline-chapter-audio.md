# ADR 0074 — Play embedded audio in text chapters

- Status: Accepted
- Date: 2026-12-10
- Extends: ADR 0064

## Context

AsciiDoc audio macros already produce audio elements in chapter HTML. The native text conversion discards those elements, so readers cannot play clips embedded in regular chapters.

## Decision

- Read audio elements from the rendered fragment and insert native Compose controls in document order. Cached chapter HTML can supply the same elements. Convert the chapter text as a single fragment and resolve highlight offsets in the resulting chapter text.
- Keep one Media3 player per open reader. Explicit playback starts a clip and pauses audiobook playback if active. Selecting another clip replaces the current one. The player pauses when the app stops and is released on reader exit.
- Stream progressive media over public HTTPS using the existing audio transport, including its validated internet and redirect checks. Clip state lives in the reader session. The audiobook service continues to own playlist playback, downloads, and listening bookmarks.

## Device checks

- Open a regular chapter with two `audio::https://…[]` blocks separated by text. Play, pause, and seek, then start the second clip. Check text links and highlights on both sides of the controls.
- Reopen a saved chapter and check that controls are present. Try playback offline, reconnect and retry, then background and leave the reader while a clip plays.
