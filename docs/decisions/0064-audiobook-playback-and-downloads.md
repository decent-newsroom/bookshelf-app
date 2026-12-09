# ADR 0064 — Audiobook playback and downloads

Status: Accepted

Date: 2026-12-09

[ADR 0065](0065-audiobooks-navigation.md) moves the download library to the Audiobooks tab.

## Decision

- Treat a verified kind-30040 index with `type=audiobook` as a playlist. Use the existing depth-first publication resolver and occurrence identities. Read verified chapter `imeta` URL and audio MIME values alongside optional `reader` and positive, whole-second `duration` tags. The first valid audio attachment wins. The player bypasses the AsciiDoc pipeline.
- Use a single Media3 playback service for app controls, audio focus, headset handling, and system transport controls. Bookshelf owns playlist setup. Opening a playlist leaves the current session alone until Play is tapped. Media bookmarks are private to the device and keyed by publication, occurrence, and recording revision.
- Download progressive audio on demand over any validated connection. Store the Media3 download index, recording spans, and ordered offline edition independently of the text cache. Key recordings by verified chapter revision and normalized URL. A per-cache budget of 2 GiB includes partial media writes. Existing downloads stay available until an explicitly requested update is complete.
- The shared audio data source validates HTTPS destinations and redirects, blocks local address ranges, and gates remote traffic on validated connectivity. Playback reads the download cache without writing media to it. When offline, the playlist advances through contiguous downloaded tracks and pauses at the next gap.
- Keep each download discoverable in My Books. Canceling keeps completed tracks, removing a download releases media unused by other retained editions, and clearing the audiobook cache removes all editions and pending transfers. Both audio data and listening bookmarks are covered by the existing app-private backup exclusions.

## Owner verification

- Use the Alice publication to confirm publisher order, Chapter 8 narrator Kristen McQuillin, and the `13:18` duration. Play into the next chapter and check media controls from the lock screen.
- Download an audiobook, close the app, enable airplane mode, and reopen it from Audiobooks. Check rebinding the player, resuming after restart, seeking, and paused playback at an unavailable chapter.
- Interrupt and retry a download, cancel with completed chapters, refresh and replace an offline edition, then clear the separate audiobook cache. Verify listening bookmarks and ordinary text-book downloads through these operations.
