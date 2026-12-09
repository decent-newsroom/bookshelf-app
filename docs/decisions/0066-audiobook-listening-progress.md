# ADR 0066 — Audiobook listening progress

Status: Accepted

Date: 2026-12-09

Audiobook cards resolve the device-local bookmark against the same playlist they open. During a staged update this can be the current offline edition. A progress bar is duration-weighted and requires a complete chapter sequence with known durations. The card can show the saved chapter and timestamp when the whole-book percentage is unavailable.

The existing bookmark format gains an optional playlist revision at playback end. A complete matching edition can display Finished and replay from the beginning. Earlier bookmarks retain their chapter and offset. A different recording resets the offset according to the existing resume rule.
