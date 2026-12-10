# ADR 0068 — Shared audiobook playback settings

Status: Accepted

Date: 2026-12-10

The audiobook header opens a settings sheet so the player card can focus on transport and seeking. Settings provides a Playback page with the same speed choices and Auto-play next chapter switch. Both surfaces use the process-wide playback coordinator, including when a book is playing in the background or no audiobook has been opened.

Store speed in the existing device-local audiobook preferences alongside auto-play. An installation with no saved speed uses 1×. Changes apply immediately to an attached player and are applied again when the service attaches. Listening bookmarks continue to store the recording position independently.

## Owner verification

- Change speed and auto-play from the audiobook header and confirm the same selections in Settings > Playback.
- Change speed from Settings while a book is playing in the background. Restart the app and confirm both selections apply to a newly opened audiobook.
- Confirm that the player card retains play, pause, skip, and seek. Check that the sheet closes with Back and that its controls remain reachable at large font sizes.
