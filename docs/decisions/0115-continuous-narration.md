# ADR 0115 — Continuous narration and reader synchronization

Accepted for Android development. Extends [ADR 0112](0112-narration-foundation.md) and replaces its single-chapter limit, single-passage lookahead and bookmark policy.

## Context

A reader can leave the screen, lock the phone or browse another passage while listening. Chapter loading must survive these actions. Generated audio, the passage currently playing and the user's ordinary reading checkpoint can all refer to different parts of a book.

## Decision

Keep the existing Media3 service and a single selected provider. Feed the player a bounded queue with opaque IDs and book and chapter metadata. Publish only complete private files. Adjust the 30-second lookahead for playback speed and synthesis time. Cap future playback at 12 passages and 90 seconds, allowing a single longer passage. Retain one prior playlist item and the preceding chapter's segment plan. A seek that requires regeneration or a source change retires obsolete files and cancels outstanding work. A delayed chapter keeps playback buffering. A failed lookahead drains ready audio before offering retry at the missing passage or chapter.

Use a data-only chapter source. Walk the chosen Nostr outline in order, preserving repeated occurrences and stopping at unresolved branches. Prefer matching local content. Permit a bounded batch fetch only with validated internet and cancel the fetch on connectivity loss. Reuse EPUB's checked document loader in linear spine order. Explicitly opened notes stay separate. Bound a search through empty sections to 64 advances and 60 seconds. Keep the chosen voice, pause intent and sleep timer across natural boundaries.

Record the last passage actually playing for each publication in device-only shared preferences. Include the occurrence, revision, block, displayed UTF-16 range and up to 80 UTF-16 units of context. Exclude these preferences from cloud backup and device transfer. A changed chapter requires a unique contextual match in that occurrence. Ambiguous matches fall back to the existing physical reading position or chapter start for listening. An explicit resume can reload a different chapter. Neither voice preview nor a restarted process starts book playback automatically.

Draw a temporary highlight and follow the spoken line in either reader. Scrolling and navigation detach following. Keep automatic viewport changes out of reading observations and account tracking, including during disposal. On **Read here**, pause and locate the spoken line before committing the ordinary local checkpoint. For Nostr, retain a semantic supplement until deliberate navigation. For EPUB, reuse the existing text anchor and preserve the return position for notes. A replacement session cannot complete an older handoff. Removing an EPUB clears its narration bookmarks.

## Consequences and owner checks

- The service may read a future chapter before it becomes visible. The reader retains its own validated loading path. Offline continuation requires available text and an installed offline voice.
- The system speech provider can receive upcoming passages. Keep the picker disclosure visible and require an explicit choice. Generated audio stays temporary. No new listening or progress events go to Nostr.
- Verify continuous locked-screen playback across nested chapters and linear EPUB sections, including an illustration-only section, repeated chapter references, delayed downloads, offline retry and a timer expiring in a later chapter.
- Exercise rapid skips, provider replacement, audio focus loss, headset controls, inline clips and a prerecorded audiobook. Check for stale speech, unexpected resume, incorrect recording checkpoints and leaked files.
- Start at a selection and the top visible line. Browse away, follow again, rotate and change type size. Try Read here near the last line, in a note and after a revision. Verify manual resume after restart, ambiguous text fallback and independent reading, saved highlight and account state.

Build, unit tests and device acceptance remain pending owner verification.
