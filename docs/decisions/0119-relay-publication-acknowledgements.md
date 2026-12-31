# ADR 0119 — Wait for relay publication acknowledgements

Implemented for Android. Owner verification pending. Supersedes the publication waiting rules in [ADR 0016](0016-retryable-local-bookshelf-publication.md), [ADR 0017](0017-quartz-directory-relay-transport.md) and [ADR 0060](0060-user-completion-of-pending-publications.md).

## Context

A relay can store an event before Bookshelf receives its acknowledgement. Quartz 1.13.1 defaults to 15 seconds in `publishAndCollectResults`, the same limit Bookshelf supplied explicitly. A later reply could leave an accepted event queued for another attempt.

## Decision

Use Quartz `publish` and a connection listener for both the original `EVENT` and the single retry after authentication. Register the destinations before sending. Match each `OK` by relay and event ID. A successful socket write alone leaves delivery pending. A failed send, connection failure, disconnect or exhausted Quartz retry budget ends the affected attempt. Cancellation and client shutdown release waiters. Read, signer and NIP-42 handshake limits stay separate.

Start publication in queue order. Let the application scope await replies for reviews, highlights, personal labels and reading state. The dispatcher serializes scheduling and persistence. A manual or automatic retry skips outstanding event and relay pairs, and multiple highlights can observe the same chapter delivery. Merge each reply into the current durable record. Apply the existing duplicate acknowledgement rule to reviews as well.

Quartz 1.13.1 replaces the target set for an event when it receives another publish call for that ID. Share a writer across concurrent events at each destination and release it after its last observer finishes. This permits independent delivery to local and remote relays without dropping outstanding destinations.

Start a reading-list removal on each relay only after that relay confirms all prerequisite labels. Recheck account, privacy and connectivity before sending dependent work. **Clear pending** saves the terminal user marker before cancelling outstanding waits. Older directory replies cannot reapply local edits or clear a newer draft. Local book broadcasts issue events in outline order and collect confirmations independently.

## Consequences

A connected but silent relay can keep its writer and pending confirmations alive. Other events continue to publish. A restart can retry a destination whose acknowledgement was never saved.

## Verification

Exercise delayed, unrelated and duplicate replies, transport failures, cancellation, client shutdown, and restart during partial delivery. Hold one reply across a forced sync, enqueue another event and verify it publishes once. Release the reply and verify the original event completes. Check manual completion and per-relay reading dependencies.
