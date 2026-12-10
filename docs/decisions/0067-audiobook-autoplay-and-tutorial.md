# ADR 0067 — Audiobook auto-play and tutorial

Status: Accepted

Date: 2026-12-10

## Decision

- Keep chapter auto-play on by default for existing and new installations. Store the switch in device-local audiobook preferences and apply it when the Media3 playback service attaches. The UI and Android transport use the same playback coordinator.
- Pause at each chapter boundary when auto-play is off. Pressing Play continues into the next chapter. At the end of a contiguous offline queue, the coordinator checks the next chapter when the listener resumes, or immediately when auto-play is on. The existing offline availability and completion rules continue to apply. [Media3 chapter-boundary API](https://developer.android.com/reference/androidx/media3/exoplayer/ExoPlayer#setPauseAtEndOfMediaItems(boolean))
- Add **Listen to audiobooks** to the bundled offline tutorial catalog. Its three steps cover playback, auto-play, and downloads. The final action opens the existing Audiobooks tab through the typed tutorial destination.

## Owner verification

- Play across chapter boundaries with the switch on and off, including while locked. With auto-play off, confirm Play from the app and Android media controls continues into the next chapter.
- In airplane mode, test two adjacent downloaded chapters and a gap. Confirm the intermediate pause preserves the bookmark and that an inaccessible next chapter produces the connectivity message when playback attempts to continue. Confirm the final playable chapter still records completion for a complete edition.
- Restart the app and confirm the switch retains its value across titles. Open the tutorial offline and check its final action and the existing Close and Back behavior.
