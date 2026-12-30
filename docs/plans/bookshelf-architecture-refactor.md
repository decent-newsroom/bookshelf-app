# Refactoring Bookshelf around its existing features

**Status — The owner reported a passing build and tests for the refactor at `426d705`. Verification of the follow-up cleanup and device scenarios is pending.** The original plan below was written against `d8f3d9a`. The [architecture guide](../ARCHITECTURE.md) and [ADR 0110](../decisions/0110-feature-state-and-lifetimes.md) describe the implementation.

## Implementation record

The seven areas were migrated together in one working tree. Search and shell have separate retained state. Home owns both community preview and expanded detail refreshes. The My Books route retains the Gutenberg edition chooser and optional original EPUB. Mercury now delegates to specialized operations. Reader sessions own their request ID alongside loaded content, while the shell owns publication identity and return destination. Settings uses injected stores. The aggregate root state and its temporary adapters are gone.

Tests added during the migration cover interrupted Search and link requests, Back transitions, edition choices, stale rating responses, session replacement, directory signatures, reader interruptions, EPUB windows, relay reads and ranking. Static review is separate from build and device acceptance. The exit checks below remain an owner checklist. In particular, verify rotation during signing and downloads, service cold starts, account changes, offline cache reuse, reading position after reflow and a device upgrade with existing data.

[ADR 0111](../decisions/0111-route-scoped-reading-and-settings.md) records the follow-up cleanup. Added coverage includes account handoff during disk reads, interrupted imports, offline Search recovery, reader restoration, edition-aware badges and independent Settings operations.

## Original recommendation

Keep the single Android module, Kotlin, Compose, manual dependency injection and existing stores. Move ownership of work to the feature that knows when it should start, stop and survive navigation. Start with Search. Leave the two most sensitive changes, reader sessions and signing, until the app has tests for interruptions and late results.

The goal is for a developer to change search ranking, add an EPUB navigation action or adjust review delivery without editing unrelated parts of the app. A reader should see the same library, resume at the same passage and get the same signer prompts after each release.

**Keep the full product.** Home, My Books, Audiobooks and Settings stay in place. Preserve guest use, optional Nostr identity, discovery through HTTP and relays, community shelves, local EPUBs, text and audio, progress, labels, highlights, reviews, sharing, tutorials and offline operation. New formats, narration, a visual redesign, protocol changes and a storage migration are separate decisions.

## Where the previous design created risk

| Evidence at the planning revision | Consequence for the refactor |
| --- | --- |
| `BookshelfViewModel.kt` (removed) spans 2,809 lines. Its 65-field UI state mixes search results, loading flags, account data, forms and pending signatures. | Split by who can change each value and how long it lives. Moving methods to extension files would leave the same ownership problem. |
| [BookshelfApp](../../app/src/main/java/eu/decentnewsroom/bookshelf/ui/BookshelfApp.kt) chooses screens using a local EPUB hash and several independent flags. It also switches label owners and initiates sync. | Give navigation one owner. Move account transitions out of composition so a screen appearing cannot become a prerequisite for synchronization. |
| [MyBooksScreen](../../app/src/main/java/eu/decentnewsroom/bookshelf/ui/library/MyBooksScreen.kt) performs cache scans, imports, Gutenberg lookup and removal. [SettingsViewModel](../../app/src/main/java/eu/decentnewsroom/bookshelf/ui/settings/SettingsViewModel.kt) and the root both apply the local relay setting. | Keep UI gestures in Compose. Make one component responsible for each operation and each subscription that changes state. |
| [MercuryBookRepository](../../app/src/main/java/eu/decentnewsroom/bookshelf/data/mercury/MercuryBookRepository.kt) combines search, mapping, reference lookup, loading, refresh and broadcast. [AppGraph](../../app/src/main/java/eu/decentnewsroom/bookshelf/AppGraph.kt) is also accessed inside feature code. | Supply only the operations a feature uses. Preserve shared clients, cache instances, authentication and concurrency limits. |

## Target ownership

Keep the existing `ui/<feature>`, `data/<area>`, `domain` and `playback` packages. Add classes alongside their consumers as work moves. A feature with independent asynchronous work gets a state holder. Use a ViewModel when Android needs to retain it. Menus, rows and individual buttons usually need only values and callbacks.

| Owner | Owns | Lifetime and handoff |
| --- | --- | --- |
| App graph and Android entry points | Factories, shared stores, network clients, connectivity, application jobs and media dependencies | One graph per process. Activity and services can start independently. |
| Shell | Top-level destination, return destination, active overlay, link requests, opening identity, transient notices | Retained by the activity. Compose hosts Back, the signer launcher, picker, permissions, clipboard and share intents. |
| Home and community shelves | Curated and community lists, author display, opened shelf, partial results and hinted retries | Keep Home state across reader visits. Cancel superseded work when settings or connectivity change. |
| Search | Draft, submitted query, results, warnings and request cancellation | Retain session results across navigation. Cancel active requests on exit. |
| My Books | Shelf projection, filters, local content matches, EPUB import and removal | Observe membership and local imports. Route successful Nostr matches through the shared save action. |
| Book details and reviews | Selected edition, profile and rating loads, recommendations, reviews and one composer shared with the reader | Dismissal cancels display requests. A signed review already queued remains deliverable. |
| Reader | One opening operation and one active text or EPUB session, contents, updates, selection and local position | Replace on a new open. Keep layout measurement and scrolling in Compose. |
| Audiobooks | Library and player presentation, download commands, playlist recovery | Playback and transfers remain owned by their services. Leaving the player releases its UI subscriptions. |
| Account and directory | Session changes, profile, relay configuration, saving and directory synchronization | Survive tab changes. Invalidate pending account work when the signer changes. |
| Reading, labels, highlights and reviews | Each workflow owns its own edits, drafts, privacy checks and delivery rules | Screen state can disappear while pending work remains in the appropriate durable store. |
| Settings | Preferences, storage statistics, confirmations and actions on existing stores | Extend the existing Settings feature. Keep tutorial navigation local. |

### Dependency and state rules

1. Construct dependencies in `AppGraph`. Pass factories into the host and constructor arguments into state holders. Service entry points may obtain the graph directly. A screen receives a feature state and actions. Its previews and tests need no initialized graph.
2. A route collects its own lifecycle-aware state. A feature observes shared data from its owner and sends a typed action such as open, save or request a signature. Features never call another ViewModel. The shell routes navigation and Android effects. Avoid a global event bus or a new aggregate of all feature states.
3. Keep one writer for each durable fact. Directory membership, device resume, account tracking, finished history, EPUB positions and listening offsets have different meanings. Continue deriving badges and Continue reading with the existing presentation rules. Check account ownership before displaying account data.
4. Give each operation a cancellation owner. Check the current request, edition or account again before applying late results. Propagate coroutine cancellation. Keep recoverable errors with their feature. Acknowledge one-time effects by identity so rotation cannot repeat a launch or dismiss a newer notice.
5. Introduce a small interface when it isolates a real dependency or makes a failure testable. Keep pure functions and concrete stores where they work. Revisit Gradle modules only if a stable boundary needs build-time enforcement or measured build performance warrants it.

### Example flow through the proposed architecture

Opening a matching chapter crosses several features. The shell can connect them without owning the results, chapter bodies or progress history.

```mermaid
sequenceDiagram
    participant Search as Search route
    participant Shell as Shell
    participant Reader as Reader session
    participant Content as ReaderContentCoordinator
    participant View as Reader surface
    participant Progress as Progress handler
    Search->>Shell: Open summary and matched chapter
    Shell->>Reader: Start request with a fresh ID
    Reader->>Content: Check local snapshot first
    Content-->>Reader: Return available detail or a miss
    opt Missing snapshot and online
        Reader->>Content: Load and prepare verified chapters
        Content-->>Reader: Return prepared detail
    end
    alt Current request with available detail
        Reader-->>View: Display detail and initial target
        View->>Progress: Report actual position and request ID
        Progress->>Progress: Save resume and check tracking eligibility
    else Current request without usable content
        Reader-->>Shell: Restore origin with an opening error
    end
```

Canceling or superseding the request invalidates both completion paths. The diagram omits the independent check for a newer edition after a cache hit.

## Migration sequence

Each step should leave the app releasable. Split larger steps by the handoffs below. Keep the existing entry point as a delegating adapter during each move. Switch callers, remove the old writer and drop the adapter once its last caller moves. Never run two writers or two delivery loops to compare results.

### 1. Extract Search and establish the pattern

**First pull request.** Introduce `SearchUiState` in `ui/search` and pass it to [SearchScreen](../../app/src/main/java/eu/decentnewsroom/bookshelf/ui/search/SearchScreen.kt). Initially project it from the existing root state. Pass saved coordinates and book-opening errors separately. Keep the existing callbacks and reusable tutorial form. Add tests for the projection and submitted query behavior. This change requires no new network client or navigation system.

**Second pull request.** Move query editing, validation, toggles, job cancellation and generation checks to a retained `SearchViewModel`. Supply a narrow interface backed by the existing repository.

```kotlin
internal interface PublicationSearch {
    suspend fun searchOutcome(query: BookSearchQuery): BookSearchOutcome
    suspend fun cachedSearchOutcome(query: BookSearchQuery): BookSearchOutcome?
}
```

Keep the shared search cache in the repository. Use an activity-retained instance and cancel its active request explicitly when Search closes, a book opens or the tab changes. Rotation alone must not count as leaving Search.

Preserve two less obvious consumers before deleting the root search fields. Offline incoming links can resolve against held results and cover badges need the result summaries. Pass those summaries to the existing lookup and presentation functions without copying the entire search state.

**Exit check.** Submit A, then B, complete B first and deliver A late. Only B is visible. Changing a toggle affects the next submission. Going offline cancels the request and a fresh cached hit causes zero remote calls. Opening a match positions once across rotation. No Search job remains in the root.

### 2. Make navigation and opening explicit

Start with a pure transition function tested against the existing Back handlers. Represent the base tab, an optional Search or community destination, and one active opening or reader. Store the return destination explicitly. Model details, actions and composer transitions separately so a sheet can close without ending the underlying session.

Reuse [ReaderPublicationId](../../app/src/main/java/eu/decentnewsroom/bookshelf/data/reader/ReaderPublicationId.kt) for a Nostr coordinate or a local EPUB hash. Carry an independent request ID for each open, even when reopening the same book. The shell holds the destination and request ID. The session owns loaded content. Save only the small restoration data needed by current routes. Keep book bodies, signer payloads and search results out of saved instance state.

| Scenario | Expected transition |
| --- | --- |
| Back during opening, then a late response | The original operation stays canceled. The reader cannot reappear. |
| Return from a community book or a player opened from Audiobooks | Restore the opened community shelf or Audiobooks respectively. Ordinary reader Back returns Home. |
| Close a local EPUB | Restore its underlying destination and flush its position. |
| Rotate during an initial book link, then receive the same warm intent | Consume the initial intent once and treat the warm intent as a new request. Process recreation resolves the current intent afresh. |
| Resolve a library card through a link | Show details without signing, saving or starting a reader. |

**Exit check.** Cover every transition above with a test. Fail an open from Search and verify the error appears there. Check Home scroll position, Settings subpage Back and tutorial return paths on a device. Follow [ADR 0054](../decisions/0054-incoming-nostr-book-links.md).

### 3. Move discovery, details and library work out of the shell

- **Home.** Move curated and community loading into the Home feature. Keep their jobs independent. Retain cached shelves on refresh failure, unresolved entries and the current relay hint policy. Preserve the existing startup and reconnect triggers.
- **Book details.** Move profile, rating and recommendation requests together. Key them by the displayed edition. Keep the recommendation cache and coalescing in the repository. Share review editing and prefill between sheet and inline entry points. Leave signing with the existing bridge until step 6.
- **My Books.** Move `ShelfRow`, `projectShelf`, options and cached-content search behind the library state. Isolate importing in a small workflow that returns either a local import or a matched Nostr publication. Keep the Android picker in Compose. Preserve file validation, deduplication, per-file failures, Gutenberg fallback, confirmed removal and source-specific actions.

**Exit check.** Change the displayed book before its ratings arrive. Disable community shelves during a hinted retry. Filter a mixed shelf while offline and verify that search changes no snapshot access times. Import duplicate files, remove one import and retain the original picker file. An unrelated screen must trigger none of these operations.

### 4. Separate the data operations that now have clear consumers

Move one responsibility at a time behind the existing Mercury API. Extract shared index and chapter mapping first. Then separate search planning and ranking, reference resolution, and publication loading. Keep `PublicationOutlineResolver` for expansion and `ReaderContentCoordinator` for snapshot, merge and rendering decisions. Expose original verified event retrieval for explicit local broadcast separately from display snapshots.

Keep the directory and chapter transports distinct. Use narrow access to profile, rating and directory operations over the existing Quartz client. Preserve `NostrEventVerifier`, contextual checks, NIP-42 challenges, NIP-65 routing, source preferences and transport limits. A profile lookup must never alter active-account routes.

**Exit check.** Run the existing Mercury contract, resilience, search, opening, outline and relay suites. Compare request counts, order, partial results, cancellation and fallback on the same fixtures. Empty successes and HTTP 4xx responses remain authoritative. Discovery never loads chapter bodies to render cards.

### 5. Separate reader sessions from rendering and playback

Move Nostr opening and refresh first, then progress, then local EPUB loading. Reuse the shared [ReaderSurface](../../app/src/main/java/eu/decentnewsroom/bookshelf/ui/reader/ReaderSurface.kt), block renderer, typography and selection controls. Keep the existing source-specific data models.

| Path | State and work to keep together |
| --- | --- |
| Nostr text | Nested outline occurrences, cache-first opening, revision confirmation, manual and background batches, retry and raw AsciiDoc fallback. Render newly prepared text through `ChapterHtmlCache`. |
| Local EPUB | Package and spine occurrences, fragment jumps, auxiliary note return stack, bounded neighboring documents, local images, generation-checked writes and private anchors. No synthetic Nostr identity or automatic remote media. |
| Audiobook | Ordered playlist, recording revision, download availability and listening bookmark. Keep the Media3 player alive across navigation. Inline chapter audio remains foreground-only and releases on reader exit. |

Use the existing session and snapshot checks to prevent a late background batch from replacing manual work. Stop prefetch when an update awaits confirmation. A declined or failed update preserves the current copy. Inject media loading and playback dependencies into the relevant adapters.

Keep layout coordinates and text measurement in Compose. Send one positioned observation to the progress owner. Preserve explicit target → local resume → tracked fallback → beginning. Flush the last valid position on disposal, even after navigation clears the selected book, while rejecting callbacks from a superseded session. Keep `ReaderTrackingGate` and serialized actions so a queued advance cannot undo Reset or Stop.

**Exit check.** Reopen a cached book with a slow network. Race a manual chapter jump against prefetch. Reopen the same coordinate before the previous reader disposes. Check that incomplete content alone cannot establish 100% and a verified endpoint never auto-publishes Finish. Reflow an EPUB, follow a footnote and return. Confirm a saved highlight still resolves after reopening. See [progress](../decisions/0046-coordinated-reader-progress-and-thumbnail-indicators.md), [cache-first opening](../decisions/0081-cache-first-reader-opening.md) and [native EPUBs](../decisions/0101-native-epub-reader.md).

### 6. Isolate account changes, signing and delivery

1. Give one account coordinator responsibility for applying the local relay setting, observing the active session and coordinating the reading and label owners. Preserve the active session in `BookshelfRelaySync`. Hide account overlays during handoff. Recover interrupted label imports before enabling publication. Keep directory saves local-first and preserve guest data.
2. Adapt [ExternalSignerEffects](../../app/src/main/java/eu/decentnewsroom/bookshelf/ui/shell/ExternalSignerEffects.kt) to a typed pending request and result callback. Keep one activity launcher and the current priority and consumed-request rules. Move producers individually. Each producer retains its draft and validates the returned account, request and signed event before committing. Scrolling cannot prompt for a signature.
3. Separate delivery triggers from display jobs. Keep current submission, connectivity, foreground, periodic and manual triggers specific to each workflow. Retain the existing dispatchers, mutexes and independent outboxes. Do not extend an activity retry loop to the whole process or start a second scheduler in Settings.

| Workflow | Responsibility that stays specific to this workflow |
| --- | --- |
| Directory | Commit membership through `LocalBookshelfStore` before requesting a signature. Retry the full local directory on explicit sync. |
| Reading | Keep the three-second advance window, foreground recovery, private defaults and per-relay finish ordering in `ReadingStateRepository`. |
| Labels | Keep import recovery, owner and privacy checks, draft revision checks and targeted deletions. A partial relay read cannot erase known assignments. |
| Highlights | Keep private selection independent of publication. Require signed source evidence for publication and track both the highlight and cited chapter at each destination. |
| Reviews | Preserve the signed event, rating cache merge and independent local and remote acknowledgements. Retry on existing triggers without adding polling. |

**Exit check.** Rotate while signing, switch accounts before a result returns, reject a directory signature and restart after enqueueing a review. Expect one prompt, no stale account write, retained local membership and the same signed event ID on retry. Verify that label import survives interruption, highlights retain chapter acknowledgements, and reading-list delivery preserves per-relay finish dependencies.

### 7. Retire the root state and finish wiring

Remove remaining feature state and constructor defaults that read the graph. Retain a small shell ViewModel for navigation and Android coordination. Remove `BookshelfUiState` after its final consumer migrates. Let Settings observe account status, use injected cache operations and request retries through the same dispatchers as the rest of the app. Verify cold starts from both Android services before removing compatibility accessors.

**Exit check.** Feature screens and ViewModels can be constructed without initializing `AppGraph`. Only entry points and dependency wiring reference it. No single state object contains book bodies, search results and pending signatures. Opening Settings adds no relay configuration writer. A search or typography change can ship without touching publication delivery.

## Release safeguards

| Boundary | Regression check throughout the migration |
| --- | --- |
| Connectivity | Use `ValidatedInternetConnectivity`. Offline rating reads and suggestions use only `BookRatingCache`. Eligible signed work may use configured local Citrine. Remote delivery waits for validated internet. |
| Storage | Open existing installs and legacy snapshots. Keep paths, keys, file formats, backup rules, cache budgets and [temporary expiry](../decisions/0097-temporary-reader-snapshots.md) unchanged. Clearing formatting never deletes EPUB originals, positions or highlights. Clearing downloads preserves membership, progress and outboxes. |
| Publication | Persist signed reviews before delivery and merge into the independent rating cache. Preserve retries and acknowledgement history. [Clear pending](../decisions/0060-user-completion-of-pending-publications.md) remains a terminal user action for reviews and highlights only. |
| Lifecycle | Test rotation, process recreation, offline recovery, account changes, playback with a locked screen and foreground re-entry. Count launches and remote requests with fakes. A canceled operation must never replace a newer result. |

For each step, add tests before switching the owner. Use controllable fake responses and clocks for races. Reuse the existing test suites and record the relevant device checks with the change. Follow the [owner-run verification process](../DEVELOPMENT.md#build-and-test-ownership). Treat an unverified device scenario as pending.

Record implemented boundaries in the architecture guide and add or supersede the relevant ADR when each decision lands. Record shipped features and fixes in the changelog. If a step changes user-visible behavior unexpectedly, revert that extraction while keeping its regression test. The unchanged storage formats allow the previous code to read the same data.
