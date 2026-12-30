# ADR 0112 — Chapter narration through the shared media session

Accepted for Android. Extends [ADR 0064](0064-audiobook-playback-and-downloads.md), [ADR 0068](0068-shared-playback-settings.md) and [ADR 0101](0101-native-epub-reader.md). Owner build, unit tests and device verification are pending.

## Context

A reader can listen to a text chapter without an audio edition. The chapter may outlive the reader route. Bookshelf needs Android media controls, reliable pausing during synthesis gaps and an explicit choice before a system speech provider receives any text.

## Decision

Use the existing Media3 service, local controller and player. AppGraph supplies an engine factory and a private audio store. The service lifetime owns the coordinator and synthesis work. The reader supplies an immutable snapshot of the loaded chapter or EPUB section. Navigation and scroll observations never drive playback. The mini-player and notification reopen the publication through ordinary reader resume.

The [neural voice extension](0113-offline-neural-voices.md) adds an in-app provider. When the reader selects Android, the Listen sheet discovers installed voices on a separate short-lived engine. It shows the Android default package, prefers matches for the publication language and requires an explicit voice choice. The adapter checks the reported default and exact offline voice before calling `synthesizeToFile`. Android can fall back to another provider. Bookshelf cannot independently verify the bound package or network behavior. Do not pass decrypted publications to system TTS. No text or audio is sent to a Bookshelf backend.

Reuse the native reader projection. Split narration at structural and locale-aware sentence boundaries with a word or character fallback. Store chapter occurrence, revision, block identity and exclusive UTF-16 ranges for each passage. The first release starts at the beginning of a loaded chapter body or EPUB spine occurrence. A file with several EPUB navigation anchors is one section.

Give Media3 an opaque entry for the current passage and one for the following passage. A loader waits for atomic file publication off the player thread, keeping slow synthesis in ordinary buffering. Synthesis never calls Play. The active generation owns unique media and utterance IDs. A backward seek can regenerate a passage. Obsolete results cannot repopulate the playlist. The previous entry can stay in the window for Android transport controls.

Each entry has a dedicated file source which accepts only its own opaque URI and a live, published file supplied by the store. Keep the existing guarded audiobook factory and transport command restrictions. Files live under `cacheDir/narration/session-*` with a 64 MiB total published budget. Watch staging size, retire files after the player releases its references and remove abandoned sessions on startup.

Starting a new source ends the previous one. Save the last real recording checkpoint before giving up an audiobook. Share speed, but ignore audiobook chapter auto-play during narration. Stop at the chapter boundary or when the optional sleep timer expires, including elapsed time while paused. Do not persist a narration bookmark or voice choice, mark a publication finished, alter a literary highlight or publish listening progress.

## Verification

Run the [foundation checklist](../plans/native-book-narration-phase-1.md#5-phase-1-acceptance-tests). Include a downloaded Nostr chapter and an imported EPUB in airplane mode, a short last section, screen lock during initial buffering, rotation during a pause, repeated rapid skips, audio focus loss, an inline clip, timer expiry and source replacement while synthesis is pending. Check ordinary reader progress and audiobook auto-play both ways. Verify that changing the system default or removing the selected voice requires a new choice.
