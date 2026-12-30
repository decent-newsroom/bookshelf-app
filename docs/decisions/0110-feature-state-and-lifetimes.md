# ADR 0110 — Feature state and operation lifetimes

Accepted for Android. The owner reported a passing build and tests for `426d705`. Device verification is pending. Extended by [ADR 0111](0111-route-scoped-reading-and-settings.md).

## Context

A book can open from discovery, a chapter match, a tracked item, a download, an incoming link or a local EPUB. Those paths share presentation but have different cancellation, identity and persistence rules. A single activity ViewModel previously owned search, reader content, shelf loading, account changes, signing and delivery. A navigation change could inadvertently interrupt unrelated work. Several screens also reached directly into the process graph.

## Decision

Keep one Android module, Compose, manual construction and the existing process stores. `AppGraph.createHost` constructs activity-retained feature ViewModels through Android's provider. `BookshelfHost` connects typed actions across those features. It holds no Activity reference, job scope or aggregate UI state. Settings is created on first visit. The two Android services can still initialize the process graph independently.

- `ShellViewModel` owns the current destination, incoming intent consumption, lookup cancellation and transient feedback. `Destination.Reader` records the publication identity and origin. Only the local EPUB hash is stored for route restoration. The reader owns each new request ID alongside its content, including repeated opens of the same coordinate.
- Search, Home, My Books and book details own their own results and operations. Search retains drafts and results across navigation. Dismissing a sheet cancels display work. Signed reviews already saved remain eligible for delivery.
- `ReaderViewModel` owns Nostr opens, revision prompts, chapter batches and player commands. `ReadingProgressCoordinator` accepts positioned observations for the matching session. Local EPUB positions and anchors stay in the local reader session. Media3 playback and transfers remain service-owned.
- `AccountViewModel` applies local relay settings and owns directory operations. The process graph switches reading and personal label stores in order and signals when the owner is ready. The UI hides account overlays during a switch. Directory membership remains local-first.
- A single activity launcher serializes typed signer requests. The producer owns its draft, validates the result and controls delivery. Reading, labels, highlights and reviews retain their own privacy rules, queues and triggers.
- Search and reference resolution share the Mercury facade's transports and cache. Mapping, ranking, loading and verified event retrieval are separate operations. Narrow relay interfaces use the same verified client and routing policy.

## Consequences

New screen work needs an explicit owner and cancellation policy. More types and explicit factory arguments make these dependencies visible. A new Gradle module, dependency injection framework or navigation library would add migration work without resolving any further lifetime issue identified here.

The decision changes the ownership of work. Existing file paths, wire formats, cache budgets, backup rules, guest data, private EPUB identifiers and outbox formats remain in place. The [implementation record](../plans/bookshelf-architecture-refactor.md) lists the regression scenarios, including rotation during signing, offline links, local import choices, account replacement and resuming a reader after navigation.
