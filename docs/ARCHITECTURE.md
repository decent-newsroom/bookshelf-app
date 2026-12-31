# Architecture

This guide describes implemented behavior. The [decision index](decisions/README.md) records rationale and supersession; [implementation records](README.md#implementation-records-and-remaining-work) retain acceptance checks and deferred work. Build and device verification are [owner-run](DEVELOPMENT.md#build-and-test-ownership).

## Application Shape

Bookshelf is a single-module Kotlin and Jetpack Compose Android app. `AppGraph` creates shared dependencies once per process. `MainActivity` uses [BookshelfFactory](../app/src/main/java/eu/decentnewsroom/bookshelf/BookshelfFactory.kt) to obtain the retained ViewModels. The playback and download services can initialize the graph without an activity. See [ADR 0110](decisions/0110-feature-state-and-lifetimes.md).

| Source boundary | Responsibility |
| --- | --- |
| `domain` | Nostr events and book/chapter models |
| `data/discovery` | Curated catalog, NIP-19 references, shelf metadata, seeded recommendations |
| `data/mercury` | REST access, publication mapping, chapter-source settings/retrieval |
| `data/rendering` | AsciiDoc rendering and HTML cache |
| `data/bookshelf` | Device-local saved books and kind-30045 directory rules |
| `data/epub` | Device-local EPUB import, package indexing, document normalization, local assets, derivatives and private reading state |
| `data/reader` | Reader preferences and device-local resume/presentation |
| `data/audiobook` | Download catalog, audio cache, and audiobook network policy |
| `playback` | Shared Android media session, local passage sources, audiobook queue and device-local listening bookmarks |
| `narration` | Text projection, sentence segmentation, voice discovery, verified pack installation, on-device synthesis and passage scheduling |
| `data/reading` | Guest/account tracking, finished history, privacy, reading-event delivery |
| `data/ratings` | Rating normalization, aggregates/cache, review delivery |
| `data/nostr` | External signer, verified relay transport, directory/profile synchronization |
| `ui` | Lifecycle-aware routes, feature ViewModels, screen state and callbacks |
| `ui/shell` | Destinations, cross-feature actions, incoming links, signer, share and clipboard effects |

Shared controls and contextual tooltips live in `ui/components` and `ui/onboarding`. Settings and tutorials have dedicated UI packages.

### Feature lifetimes

`BookshelfHost` connects actions such as opening a chapter match, saving an imported Nostr edition and returning to a shelf. `BookshelfApp` hosts theme, navigation, permissions, the signer and snackbars. `BrowseRoute`, `ReaderRoute`, `SettingsRoute` and `BookSheets` collect the state used by their screens. The host keeps only the nine feature models used across screens. The activity supplies reader resources directly and a shared tab factory creates My Books and Settings on first visit. See [ADR 0111](decisions/0111-route-scoped-reading-and-settings.md).

Home and My Books derive saved positions for Continue Reading and sorting. Other covers resolve progress against the edition they display. The reader observes the open book's position and reuses the publication fingerprint across scroll events. A draft query change stays in Search. A progress update in the reader leaves library badges alone.

| Owner | Lifetime and cancellation |
| --- | --- |
| `ShellViewModel` | Retains the destination and current link resolution. Navigation cancels pending lookups. |
| `HomeViewModel`, `SearchViewModel` | Home keeps independent catalog and community jobs. Search retains its draft and results. Exiting cancels an active submission. Reconnection clears the offline notice and leaves retries to the user. |
| `MyBooksViewModel` | Holds view options and content matches. `EpubShelf` serializes writes and row refreshes. Confirmed imports and removals survive rotation. The route owns the Android picker and the lifetime of an edition chooser. |
| `BookDetailsViewModel` | Keys display requests by edition and shares the review editor with the reader. Review delivery runs independently of display jobs. |
| `ReaderViewModel`, `ReadingProgressCoordinator` | Own Nostr content and position observations for a single opening ID. Only a displayed reader can retain that ID for a final position flush. `EpubReaderSession` owns local document navigation. Layout, scrolling and selection stay in Compose. |
| `AccountViewModel`, `ReadingActionsViewModel`, `LabelViewModel`, `HighlightViewModel` | Manage directory, explicit reading actions, label recovery and highlight publication separately. Foreground changes originate in the activity. |
| `SettingsViewModel` | `SettingsStorage` collects statistics and clears selected caches. `SettingsPublications` observes queue revisions and calls the existing dispatchers for manual actions. |

`ReadingOwner` distinguishes a handoff from a ready guest or signed-in session. The process observer switches the reading repository and personal label store before exposing their owner. Rendering filters account data against that owner and the active signer. Only the account feature applies local relay changes. A typed request key identifies each foreground signing operation. Drafts remain with their producer. A late result must match both the active request and its signer session.

## Local EPUB imports and reading

My Books imports multiple documents through the Android picker or a public HTTPS EPUB link without an account. Link downloads are limited to 256 MiB, use public-address checks on every redirect, and cannot downgrade HTTPS. A link ending in a Blossom-style SHA-256 content address is verified against the downloaded bytes before the shared EPUB validation and installation path. For Gutenberg links, Mercury searches both the delimited publication slug and canonical source URL. My Books offers each distinct matching Nostr edition alongside the original EPUB. Only an explicit edition choice saves and opens a Nostr publication. With no matches, the EPUB downloads directly. See [ADR 0106](decisions/0106-gutenberg-source-lookup.md). The link is not retained and the installed copy is available offline. `EpubRepository` copies and hashes each original, deduplicates exact files, validates the ZIP and package, and stores metadata and an optional cover. My Books projects typed local hashes and Nostr coordinates into the same shelf while routing actions by source. Reopening derives the package index from the private original without picker access.

The package index retains ordered OPF spine occurrences, even when they refer to the same resource. Contents prefers EPUB 3 navigation, EPUB 2 NCX and then legacy HTML. Bounded samples and numbered sections fill coverage gaps. The Contents hierarchy carries optional occurrence and fragment targets independently of the reading stream.

The EPUB route uses the shared Compose reader surface, display settings, Contents, selection controls and chapter block renderer. Prose paragraphs remain whole reader blocks so internal size-based splits cannot interrupt their layout; EPUB input remains size-bounded. The selected reader paragraph alignment takes precedence over publisher alignment hints in text blocks; table and preformatted rendering retain their existing specialized settings. See [ADR 0103](decisions/0103-reader-alignment-precedence.md). A cancellable document source loads the requested or visible occurrence and up to two adjacent occurrences. Jsoup normalization strips active content and resolves bounded semantic CSS, archive-local links and typed raster images. EPUB images use a local decoder with byte and pixel limits. Explicit external HTTPS taps use the reader link policy and host confirmation. Fixed layout, unsupported required content and DRM report recoverable errors. Nostr uses its existing verified event loading, AsciiDoc conversion, legacy display projection, snapshots and relay flows.

A laid-out EPUB block anchors resume to an occurrence, UTF-16 offset, context and a layout-specific scroll hint. Changes of normalization or layout revalidate the anchor before reusing pixels. Auxiliary notes use return locations and do not update linear reading progress. Verified end requires available content for every linear occurrence and a laid-out endpoint in the final occurrence. Position writes are coalesced and flushed on reader disposal or lifecycle stop. Each import generation invalidates pending writes on removal.

EPUBs and Nostr books share the Highlights sheet, comment form, signer and delivery status. EPUBs retain their per-import anchors. New optional fields store creation time, heading, public context, comment and signed event ID. The package index reads ISBNs from the original OPF on each open, including earlier imports. The reader shows the public citation before signing. Only the local reader knows the import hash, generation and passage location. [ADR 0117](decisions/0117-epub-highlight-publication.md) describes the citation and delivery rules.

EPUB position and highlight files are independent of derivative caches, Nostr stores, cloud backup and device transfer. Settings lists EPUB formatting separately. Confirmed removal deletes the app-private EPUB copy and its associated metadata, cover, native state and derivatives. It leaves the original document and previously signed deliveries untouched. Bookshelf does not retain the picker URI for removal. See [ADR 0098](decisions/0098-local-epub-import.md), [ADR 0101](decisions/0101-native-epub-reader.md) and the [implementation record](plans/epub-local-publications.md).

## App navigation

The shell and reader menu share Home, My Books, Audiobooks and Settings. `Destination` distinguishes browsing, link resolution and a reader with an explicit origin. Back from a Nostr reader restores its community shelf or Audiobooks when applicable. Other Nostr readers return Home. An unsuccessful open restores the origin, including Search. A local EPUB closes to its underlying tab. The shell saves only the EPUB hash for route restoration. My Books saves the draft import link separately. Changing tabs cancels an outstanding open and leaves service playback running. Home's list position survives reader visits.

## Nostr Event Trust Boundary

Mercury, relay, profile-cache, and signer-returned events cross `NostrEventVerifier` before use. It bounds fields/timestamps, recomputes the canonical NIP-01 ID, and verifies the Schnorr signature through Quartz. Callers check requested kind, author, event ID, `d` coordinate, and subscription context where applicable. Replaceable-event selection uses deterministic timestamp/event-ID ordering. Signer responses must match the pending draft and active account. Private-key operations remain in the external signer. See ADRs [0005](decisions/0005-verified-nostr-event-boundary.md) and [0006](decisions/0006-bound-untrusted-content-resource-use.md).

## Publication Metadata

The shared kind-30040 mapper groups nonblank NIP-32 labels by namespace and keeps distinct values in publisher order. When the index has `L` tags, each label must match a declared namespace. Book details show `ISO-639-1` labels as languages, `license` labels as licenses, and a row for each other namespace. Cached summaries can retain the legacy single language until their metadata is refreshed. See [ADR 0070](decisions/0070-publication-labels-in-book-details.md).

## Mercury Search

`MercuryBookRepository` keeps the public repository API and implements `PublicationSearch`. `MercurySearch` shares query planning, ranking and the exact search cache across consumers. `PublicationMapper`, `PublicationReferenceResolver`, `PublicationLoader` and `SignedPublicationSource` separate verified metadata, reference lookup, content loading and explicit broadcast. Profiles, ratings and community shelves use narrow read interfaces on the existing relay client.

`BookSearchQuery` produces transient `BookSearchResult` values and complete, partial, or unavailable `BookSearchOutcome`s. Search has one field and two session-only toggles, **Search book contents** and **Prefer audiobooks**, both off by default. Changes apply on the next explicit Search/IME submission.

- Default `METADATA` sends a publication `q` request. Structured prefixes select their field, and `content:` selects chapter-only search.
- With the toggle on, `CHAPTER_CONTENT` requests only sections plus bounded parent resolution. Metadata prefixes become literal content text; an optional `content:` prefix is stripped.
- Exact IDs, coordinates, and kind-30040 `naddr` references keep dedicated routes. Coordinates use author plus `#d`, never a broad author window. Secure `naddr` relay hints join configured read relays, capped at eight, with parallel HTTP exact lookup.
- Text fields are bounded to 160 characters, language to 32, identifier to 512; section queries require 4–160 characters. Invalid input produces feedback rather than silently broadening a query.

**Prefer audiobooks** displays and appends `librivox` to ordinary metadata and chapter searches, including empty input, unless it is already present. Explicit field filters, quoted phrases, and exact references retain their existing query text. Language filters can accompany the keyword. Fresh and cached results place audiobooks first while preserving relevance order within both groups. See [ADR 0072](decisions/0072-prefer-audiobooks-search.md).

The preferred base is `https://decentnewsroom.com/books/api`. Transport failures and HTTP 5xx may use the legacy Mercury HTTPS fallback; empty success and 4xx are authoritative. The HTTP base is never converted into a relay URL. Sections use a derived OkHttp client with a 120-second read timeout; other requests retain the shared 20-second read timeout. This is per-read, not an overall search deadline.

Unquoted queries with multiple distinct terms can send one additional request per eligible endpoint using the longest eligible term. Metadata, title, author, and section text searches use this lookup. Additional candidates must contain every term, ignoring case and order, in the selected metadata fields or within one chapter. Primary results keep their rank ahead of added candidates within each channel. Quoted queries and exact references use their existing lookup paths. See [ADR 0071](decisions/0071-multi-word-search.md).

Only verified kind-30040 indexes and kind-30041 sections are mapped. Parents resolve through bounded reverse `#a` queries and must reference the matched section, including after newest-index reconciliation. Parent lookup failure is not successful empty search. Results retain provenance, chapter coordinate/title, and at most 320 excerpt characters from the returned verified section. An analyzed hit without a literal local match uses generic text-match wording. Content cards keep book and chapter context together; changing the toggle cannot relabel existing results.

Internal `ALL` combines channels with reciprocal-rank fusion (`k=60`), preserving channel rank, merging provenance, and keeping the newest index per coordinate. Search promises no analyzer/phrase semantics, pagination, exhaustive totals, or exact passage locations. Discovery never fetches/renders whole chapters.

Search resilience permits two active calls, retries HTTP 503 once with bounded backoff/jitter and `Retry-After`, and enters a five-second cooldown after repeated 503s. Non-503 failures are not retried. Successful branches survive peer failures with partial warnings. Only complete outcomes enter the process-memory cache: 30-second TTL, 20 entries. Queries, excerpts, and history are never persisted.

Validated connectivity gates HTTP and exact-reference relay discovery. Offline search retains visible or fresh memory-cached results without remote work. New submissions, dismissal, tab changes, and connectivity loss cancel pending work; coroutine cancellation reaches OkHttp through body reading and stops fallback.

**Open matching chapter** carries a transient coordinate through normal loading/rendering. An available target overrides resume at offset zero once per open-request token; rotation preserves the resulting position. Missing targets show a notice and use ordinary resume. Progress/recency are recorded after positioning. See ADRs [0009](decisions/0009-typed-explainable-mercury-search.md), [0010](decisions/0010-resilient-mercury-search.md), [0039](decisions/0039-full-text-and-seeded-discovery.md), [0040](decisions/0040-full-text-search-timeout.md), and [0043](decisions/0043-content-only-search-and-result-cards.md).

## Curated Discovery Shelves

`CuratedShelfCatalog` stores stable shelf IDs, titles, and ordered kind-30040 `naddr` coordinates. Displayed metadata comes from verified indexes resolved through batched author/`#d` HTTP filters. Shelves never request chapter bodies or chapter WebSockets.

`ShelfMetadataCache` displays cached summaries immediately, refreshes stale/missing coordinates, writes atomically, and retains stale data after failures. Its 24-hour cache contains no chapter bodies/HTML. While offline, Home reads the cache and waits for validated internet before refreshing stale summaries. See [ADR 0002](decisions/0002-cached-curated-discovery-shelves.md).

## Book Recommendations

Opening details loads **More like this** independently of profiles and ratings, using Home's carousel. Requests use the displayed index event ID with `POST /publications/recommendations` on the preferred API only; legacy capability is unverified. A raw array of verified kind-30040 events passes the shared publication mapper. Server rank survives coordinate/revision deduplication; search fusion and rating scores are not applied.

Seed and saved coordinates are filtered locally on every display, including other revisions; the saved library is not uploaded as exclusions. Short/empty responses are valid and never trigger fill loops. Seed-not-indexed 404, invalid input, and service failure have distinct states. Library cards open details rather than a reader.

The recommendation repository also excludes the displayed seed's direct kind-30040 child coordinates before applying the caller's result limit. Coordinate matching excludes every revision of a contained index. This applies to fresh results and every cached return, including stale, offline, and refresh-failure fallback. Chapter references do not exclude publications; unlisted deeper descendants remain eligible. The rule adds no descendant discovery, requests, or refill loops. See [ADR 0063](decisions/0063-exclude-contained-index-recommendations.md).

`BookRecommendationCache` stores complete verified ranked summaries, including empty successes, before per-caller contained-index filtering. Raw ranked summaries remain shared by coalesced requests; each caller filters against its own seed references when receiving fresh or cached results. Keys include endpoint, seed ID, limit, and canonical explicit exclusions; the cache schema is unchanged. Freshness is 24 hours; limits are 20 entries / 8 MiB total / 1 MiB each. Cached results display immediately; only missing/stale entries refresh online. Stale entries remain usable offline and after failure. Atomic writes, bounded decoding, and generation checks prevent corrupt or pre-clear work from restoring cleared data.

A separate one-request resilience controller provides bounded 503 retry/cooldown. Identical requests coalesce; the last departing subscriber cancels upstream work. Seed changes, dismissal, navigation, and connectivity loss cancel UI work with generation guards. Visible cards alone do not request recommendations. See [ADR 0042](decisions/0042-inline-book-details-recommendations.md), superseding ADR 0039's original presentation/cache policy.

## Book and Chapter Loading

My Books resolves kind-30040 coordinates through HTTP and known bookshelf relays, retaining the newest verified index. A resolved relay index need not be mirrored by Mercury before opening. An index without supported kind-30040 or kind-30041 child `a` tags is a library card: discoverable, saveable, and rateable, without reader access. Nested-only indexes are openable, and discovery does not expand them to determine chapter counts.

Online `openBook`:

1. Uses the resolved root's ordered typed child references. `PublicationOutlineResolver` expands kind-30040 children through verified publication-index relay/exact HTTP adapters, freezes one revision per coordinate, and preserves mixed sibling order in a preorder outline.
2. Detects cycles on the ancestor path and bounds expansion to depth 16 below root, 256 index coordinates including root, 5,000 outline nodes/queued references, an 8 MiB retained-index estimate, four active index requests, and a 60-second structure deadline. Shared subtrees retain distinct occurrence keys while retrieval is deduplicated.
3. Projects depth-first kind-30041 leaves. Text books initially fetch 50 bodies; other leaves remain deferred, with stable positions. Selecting a deferred chapter loads its 50-chapter batch through `PersistentNostrChapterSource` and exact Mercury fallback. After opening, text books fetch deferred bodies in background batches while the reader remains open and online. Loaded bodies remain in the current reader session beyond 500 sections. Reader actions take priority, and stale background results are discarded. Audiobook opening retains its 500-occurrence cap.
4. Retains explicit unavailable divisions/chapters. Structural completeness, body availability, and truncation are separate: an unresolved subtree cannot establish whole-book totals or tracking ordinals. Cancellation propagates upstream.
5. Renders/caches text books before exposing them to the reader. Audiobooks open as native playlists using their verified media tags.

Retained reader snapshots and downloaded audiobook playlists open from local storage before an online check for the latest root and initial chapter revisions. Matching cached bodies fill missing remote bodies and newer cached chapter revisions are retained. If the check finds a changed root or a changed previously available chapter revision, the user can keep the current copy or confirm an update. Confirmation fetches a complete non-regressing revision before saving a reader snapshot or staging replacement audiobook audio; existing audio remains available during its replacement download. A check with no publication revision change may improve the current session without writing a snapshot. Navigation cancels the check, and results are discarded if another reader operation has changed the displayed snapshot or is in progress. A failed check leaves the displayed snapshot intact. When no local copy is available, the opening screen shows summary, fitted trusted artwork, and full-title/author fallback while loading. Completion, failure, or navigation clears transient loading state.

Opened text books retain a version-2 reader snapshot containing the outline, occurrence identities, ordered chapter metadata, downloaded raw content and HTML, and deferred placeholders, but no original signed events. The reader can download remaining known sections in batches; each successful batch is saved atomically, and failures leave earlier downloads intact. Unresolved divisions can be retried online. Offline opens use the saved snapshot with no index/chapter relay or HTTP work; undownloaded sections require a connection. The offline reader cache has a user-configurable total allowance (default 1 GiB; zero disables the allowance), with least-recently-used eviction on a subsequent save. There is no separate per-book byte limit: the snapshot being saved is retained even if it exceeds the allowance. Storage failures are reported for explicit batch downloads. Legacy version-1 snapshots remain readable with their previous completeness safeguards. Complete fresh structure is authoritative; removed children stay removed. Online partial loads can reuse matching cached bodies and unresolved subtrees, marking subtree fallback stale without certifying current totals. Regressive partial saves preserve a more useful offline copy. Snapshots for books outside My Books expire after seven days without opening or saving them; expiry cleanup runs on cache reads, writes, and statistics. Saved books are exempt from time-based expiry, including when a temporary book is added to My Books. Removing a saved book leaves its snapshot subject to the temporary expiry. This cache remains independently clearable. See ADRs [0030](decisions/0030-offline-reader-content-cache.md), [0061](decisions/0061-nested-publication-indexes.md), and [0078](decisions/0078-batched-reader-content.md).

Saved-book actions expose **Refresh downloaded copy** while online. This explicit path resolves the current root and nested indexes by coordinate across HTTP, configured index relays, and secure reference hints, selecting the newest returned revision with the repository's timestamp/event-ID ordering. Chapter coordinate requests consult both the chapter relays and HTTP even when either already returned a body; historical event-ID hints do not pin refresh results. Text chapter bodies are fetched in batches without an aggregate content byte cap; refresh requires complete structure and bodies, rejects root/chapter regressions against the saved baseline, renders the result, and atomically replaces the offline snapshot before opening it. Incomplete loads and snapshot storage failures retain the previous download; refresh does not mix cached bodies into a successful result. Saved summary metadata updates without changing directory membership or requesting a signature. Normal reader bookmark normalization applies to the refreshed contents. See [ADR 0062](decisions/0062-refresh-downloaded-books.md), [ADR 0079](decisions/0079-batched-book-refresh.md), and [ADR 0096](decisions/0096-remove-refresh-content-cap.md).

Details use summary fields and the verified index publisher's kind-0 profile. Explicit local broadcast resolves the original signed root's actual outline, queues parent indexes before signed descendants in depth-first publisher order, deduplicates event IDs, and publishes only to the configured local relay. Missing/capped branches produce incomplete feedback; events are never synthesized from rendered snapshots. See ADRs [0022](decisions/0022-local-full-book-broadcast.md) and [0061](decisions/0061-nested-publication-indexes.md).

Contents is a hierarchy with collapsible division rows, bounded indentation, and current ancestor emphasis. Divisions start collapsed; opening Contents expands the active entry's ancestors. Expansion is scoped to the current reader session and keyed by occurrence, while the independent title action still jumps to that heading. Only the Contents projection is filtered; the reader's full entry order remains unchanged. Native Compose division headings form story breaks before nested descendants. A shared entry/leaf map handles Contents, search/highlight jumps, scroll observation, and resume; only chapter leaves count toward reading positions. Root publication identity remains unchanged for membership, ratings, sharing, reading lists, and highlight roots. See [ADR 0080](decisions/0080-collapsible-reader-contents.md).

## Relay Transport and Identity

Directory, profile, rating, and known-relay index traffic share the process-scoped Quartz `NostrClient` behind `NostrRelayClient`. Chapters use a separate Quartz client because settings, failures, and subscription lifecycles differ. Quartz owns sockets, protocol encoding, reconnects, subscriptions, and publish confirmations.

Chapter fetches multiplex subscription IDs, wait for selected relays' `EOSE` or timeout, then unsubscribe/send `CLOSE`. Peer failures preserve successful chapters. Each fetch reads current settings and appends normalized `wss://` publication hints within an eight-relay cap. Empty saved settings use defaults.

| Route | Built-in relays / scope |
| --- | --- |
| Directory/bootstrap | `wss://relay.decentnewsroom.com`, `wss://thecitadel.nostr1.com`, `wss://pipe.imwald.eu` |
| Chapters | `wss://mercury-relay.imwald.eu`, `wss://thecitadel.nostr1.com`, `wss://njump.me` |
| Profile-only addition | `wss://profiles.nostr1.com`, kind-0 lookup only |
| Optional local relay | Independently stored `ws://` or `wss://`; added to directory read/write routes, not chapter settings |

On login, verified active-user NIP-65 kind-10002 lists augment configured routes. Read/unmarked `r` tags serve directory/profile/index/rating reads; write/unmarked tags serve directory publication. Discovered `wss://` routes are bounded to twelve per role, session-only, and cleared on logout. Another author's profile/relay lookup never replaces active-user routing.

NIP-42 is lazy: unsolicited `AUTH` is stored without prompting. An `auth-required` response may request one validated kind-22242 signature and one protected-operation retry after accepted authentication. Relay/challenge, account, timestamp, empty content, ID, and signature must match. The signer bridge serializes requests, cancels on account change, and allows up to 90 seconds for approval. Directory publication waits up to 15 seconds per relay and reports bounded acceptance/rejection/auth/transport/protocol/timeout details to Settings and safe logs, without content or signer payloads. See ADRs [0012](decisions/0012-nip42-relay-authentication.md), [0017](decisions/0017-quartz-directory-relay-transport.md), [0018](decisions/0018-quartz-chapter-relay-transport.md), and [0019](decisions/0019-nip65-user-relay-routing.md).

## Saved Books and Reader Progress

`LocalBookshelfStore` atomically stores directory tags/summaries. Saving/removing commits locally before signer interaction; logout and relay failure preserve books. Directory sync publishes kind 30045 with one generated `client=Bookshelf` tag. **Sync to relays** retries the complete local directory; **Sync from relays** merges verified remote state without clearing local books on empty response.

My Books offers persisted device-wide search, sort, author/personal-label filters, hide-read, and optional label grouping. The projection uses shared reading presentation for progress and completion and local resume timestamps for recency. A book can appear in multiple label groups. `PersonalLabelStore` keeps coordinate-keyed personal assignments in guest/account partitions, separate from publisher metadata, completion labels, and disposable caches. An account-specific, default-off privacy control permits publication of existing and future labels. Signed kind-1985 `ugc` events and kind-5 deletion requests are retained in a durable independent outbox; local desired assignments reconcile after restart. Delivery checks account and privacy, uses local Citrine offline, and requires validated internet for other routes. Signed-in accounts import verified label events and deletions from responsive read/write relays when online, regardless of publication preference. Positive facts and relay provenance survive offline operation; failed or incomplete reads do not imply deletion. A durable import barrier recovers interrupted projection before publication resumes. My Books offers a manual sync action. See [ADR 0083](decisions/0083-local-my-books-labels.md), [ADR 0085](decisions/0085-personal-label-publication.md), and [ADR 0086](decisions/0086-cross-device-personal-labels.md).

My Books search also scans available chapter titles, summaries, and raw text in saved reader snapshots off the UI thread. It never fetches missing chapters, and incomplete, evicted, or cleared snapshots therefore produce incomplete content results. Searches do not update snapshot eviction timestamps. See [ADR 0088](decisions/0088-local-my-books-content-search.md).

My Books' Last opened sort combines text reader activity timestamps with locally persisted audiobook opening timestamps. Audiobook timestamps are recorded when a player opens or reopens, independently of playback checkpoints and reading progress; earlier openings are unknown. See [ADR 0089](decisions/0089-audiobook-opened-timestamps.md).

`ReaderSettingsStore` separately stores appearance and coordinate-keyed resume metadata: bounded chapter index, nonnegative pixel offset, stable chapter coordinate, optional reader-entry occurrence key/offset, started/endpoint/cycle evidence, full section count, fingerprints, and activity timestamps. Occurrence identity distinguishes repeated chapters and division bookmarks; coordinate/index recovery supports old records. Nested structure/revisions contribute to publication fingerprints. Legacy fields have defaults; index-only records resume at chapter top. Opening updates recency without starting a reading cycle.

One laid-out observation updates current chapter, physical resume, and explicit tracking projection. Chapter/started/endpoint changes persist immediately; pixel-only writes coalesce for 500 ms, with final actual location flushed on disposal. Footer cards retain the last real chapter's offset. Coordinate recovery handles reordered/missing chapters and invalidates stale endpoints after order/content changes.

Opening precedence: resolved explicit target; valid local reading location; active account's tracked section at offset zero; beginning. Merely opened zero-position records do not suppress tracked fallback. Remote snapshots never move an already-open reader or overwrite its bookmark.

A verified bottom requires known complete order, every body available, no truncation, positive laid-out viewport, and no forward scrolling. It displays 100% locally and may advance tracking only to `total - 1`; it never auto-finishes or sends `position = total`. Backward movement clears the local endpoint while tracking stays monotonic.

`BookReadingPresentation` resolves reader labels, Continue reading, and badges. Local evidence takes precedence over tracked fallback, including unknown fractions for incomplete content. Approximate chapter percentages cap below 100%. Finished history supplies completion until a new tracking cycle or genuine rereading; opening alone is not rereading. Finishing a reread clears cycle evidence while preserving bookmark/history. Stop tracking does not prevent local reread completion.

Eligible started covers, including unsaved books, receive a 26 dp bottom-right badge with 4 dp inset, opaque backing, 2 dp artwork margin, 3 dp round stroke, and neutral track. Zero uses an accent dot; partial an arc; unknown a muted dash; complete a filled circle, with a check for explicit history. Continue reading, opening artwork, and reader-header covers suppress badges. The composition root supplies resolved state; thumbnails perform no preference access, rendering, or relay work. Account handoffs suppress stale overlays while preserving device-wide resume. See ADRs [0032](decisions/0032-precise-reader-progress.md), [0046](decisions/0046-coordinated-reader-progress-and-thumbnail-indicators.md), and [0055](decisions/0055-cover-progress-badge-styling.md). Semantic anchors/text-weighted percentages remain [planned](plans/precise-reader-progress.md).

## Reading Lists and Finished History

`ReadingStateRepository` is independent of membership/local resume. Guest and signer accounts have separate partitions; login never silently transfers guest records. Cached summaries support unresolved offline entries. Tracking/history sharing are independent, default device-only, and require a signer for public mode. Settings previews selected existing entries; unselected entries stay private. Returning to device-only pauses undelivered events of that kind without retracting published data.

| Public event | Contract |
| --- | --- |
| Kind 16374 | One replaceable account snapshot; empty content, edition `a` tags, `client=Bookshelf`, `book` tuples `(edition, zero-based position, full total, optional section ID, updated timestamp)` |
| Kind 1985 | Explicit completion label; empty content, `L=ugc`, `l=read,ugc`, exact edition `a`, `client=Bookshelf` |

Choose the newest verified snapshot, never union older snapshots. Before publishing, refresh/rebase pending advances/resets/stops, preserving unrelated books and unfamiliar tags. Failed reads are not empty lists. Persist operations before signing and exact signed events before delivery. When both lists are public, each relay acknowledges the label before snapshot removal, including new destinations. Compaction retains the newest snapshot baseline, pending events, prerequisite labels, and latest label per edition. Disconnected concurrent writers still follow Nostr replacement ordering.

Full ordered metadata survives partial body loading; missing bodies retain ordinals. Unknown order disables tracking; truncated prefixes cannot expose end cards. Tracking advances immediately on genuine chapter transitions, publishes the latest pending position within a fixed three-second window from the first advance, and never decreases on backward scrolling. Reset sets zero, rejects stale advances, and waits for a new transition. Reset/Stop preserve bookmarks/local progress/history. Mutations are serialized and guarded by reader session, generation, and account. Reading-state/signing failures must not block local resume.

Remote reading work uses configured/active-user NIP-65 routes only online; explicitly public signed events may reach local Citrine offline. Device-only actions start no reading-event relay work. Foreground/account/connectivity recovery and manual Sync request refresh/retry. NIP-55 background signing requires permission; otherwise pending work waits for explicit Sync. Scrolling never launches foreground signer UI.

Explicit **Finish** after the actual final section confirms inline and removes tracking while preserving history. Signed-in readers get the shared inline review composer independently. Reading now includes every tracked book, with compact cover/title/menu cards and coordinate-specific Stop tracking. My Books is saved-only. Home ends with newest-first Finished covers in centered lazy rows of up to seven columns; unresolved entries offer resolution. Continue reading selects the most recently opened eligible saved book only when Reading now is empty; explicit rereading restores eligibility without erasing history. See ADRs [0044](decisions/0044-reading-lists-and-finished-history.md), [0051](decisions/0051-home-reading-history-and-saved-library.md), and [0053](decisions/0053-home-reading-now-actions.md).

Verified account `ugc/read` events obtained during personal-label refresh are durable imported finished evidence, even when new local finish marks are device-only. Same-author event-ID deletions remove only imported evidence; separate local completion survives. The shared reading projection supplies Home and My Books. See [ADR 0087](decisions/0087-imported-read-marks.md).

## Rendering and Cache Invariants

Nostr text chapters contain AsciiDoc. For newly prepared text, `ReaderContentCoordinator.prepareForDisplay` calls `ChapterHtmlCache.renderBook`. Despite its name, `AsciidoctorChapterRenderer` uses Android-compatible `asciidoc-kmp`, producing CSS-free body HTML without JRuby/AsciidoctorJ. The reader prefers `renderedHtml` and falls back to raw `content`. Sources above 2 MiB or fragments above 4 MiB are not cached/exposed as rendered HTML. Writes are atomic/serialized and pruned by access to 64 MiB / 1,000 entries.

The reader places native audio controls at rendered AsciiDoc audio blocks and keeps text highlights anchored to the chapter. Embedded clips stream on demand through the guarded public HTTPS audio transport. The reader owns one foreground player, pauses it when the app stops, and releases it on reader exit. See [ADR 0074](decisions/0074-inline-chapter-audio.md).

The reader renders AsciiDoc image blocks as figures with selectable captions below them and renders inline image macros within their text lines. Chapter images load through a dedicated Coil loader that shares the public HTTPS network checks used for audio. Cached chapter HTML can supply images and captions. See [ADR 0075](decisions/0075-chapter-images-and-captions.md).

The text reader and narration share `parseLegacyChapterContent`, which uses Jsoup for selected structural markup. Ordinary fragments and surrounding text pass through `parseLegacyChapterMedia` with a Compose `AnnotatedString.fromHtml` callback for display or compact Android HTML for narration. Native blocks preserve quote attribution, verse and verbatim whitespace, scene breaks, table headers and spans, admonition labels, and code callout numbers. Nested media uses the chapter's existing controls. The renderer normalizes source forms where `asciidoc-kmp` loses block structure. A versioned HTML cache key allows those fragments to regenerate from saved AsciiDoc on offline opens. See [ADR 0076](decisions/0076-structured-chapter-blocks.md).

The renderer removes leaked attribute-unset entries from parsed prose and keeps examples in verbatim blocks. Saved chapter fragments can regenerate locally from their source. See [ADR 0077](decisions/0077-hide-attribute-unset-entries.md).

Highlights persist the selected text and UTF-16 anchors privately. Readers can delete a highlight until it is signed and queued. Publishing retains the private record and sends the signed NIP-84 event through the shared outbox. A Nostr book requires verified chapter evidence to publish, with root tags `A`/`K`/`P` and parent tags `a`/`k`/`p`. EPUB highlights carry bibliographic tags and use external `I`/`K` and `i`/`k` tags when a recognized identifier is available. See [threading reference](HIGHLIGHT_THREADING.md) and [ADR 0033](decisions/0033-private-highlight-deletion.md).

Automatic highlight completion requires resolved remote routing, at least one destination, and acknowledgement of the highlight at every destination. A Nostr source also requires independent acknowledgement of the exact signed chapter at every destination. A chapterless entry must pass EPUB citation validation before delivery. EPUB delivery skips chapter publisher discovery. Duplicate acceptance counts as storage. Moving a resolved remote route to the local slot must not require a remaining remote slot; initial local-only delivery still waits for route discovery. Per-event failures persist independently. Durable writes emit revisions observed by Settings for live pending counts/details and retry. Explicit user completion is a separate terminal override described in [ADR 0060](decisions/0060-user-completion-of-pending-publications.md), extending [ADR 0045](decisions/0045-observable-highlight-delivery-status.md).

## Untrusted Content Navigation and Covers

`ChapterLinkPolicy` permits only absolute HTTPS destinations with host/no user-info, after explicit normalized-host confirmation. Cover `image` tags require HTTPS/host/no user-info and override inferred Gutenberg artwork; missing/rejected artwork uses fallback. See ADRs [0008](decisions/0008-untrusted-content-navigation-and-cover-privacy.md) and [0014](decisions/0014-publication-image-and-chapter-relay-hints.md).

## Book Ratings

`BookRatingsRepository` reads verified kind-34259 events through shared Quartz. Exact `a` or `A` kind-30040 coordinates associate all publications, including library cards. The app creates namespaced `d=<type>:<coordinate>`, matching `a`/`A`, `k=30040`, and author `p`; `d` is not a retrieval key. Typed targets must agree with the address/optional `m`; absent/blank publication type defaults to book. Normalized `rating` deliberately accepts `[0,1]` despite R1's strict interval; stars multiply by five, and nonstandard `s` never drives aggregates.

`BookRatingCache` keeps newest verified revisions per `(kind, pubkey, d)` with deterministic ordering. Startup compaction works offline; process-wide locking serializes cache/outbox merges. Visible reviews share revision identity; aggregates select newest per reviewer. Details/reviews show cache immediately, then refresh online without hiding data on failure. Offline reads/suggestions use only this cache and start no rating relay work.

Rating reads use configured plus active-user NIP-65 read routes, excluding the profile-only relay. Reviewer profiles load cached-first and refresh in batches of four with pubkey fallback. Profile reads never mutate active-user routes. Direct **Rate and review**, community ratings, and inline reader reviews share composer/signing/outbox behavior. Active-user cached prefill does not wait for remote work; dismissal/account changes cancel stale prefill.

Editing signs a new event for the same replaceable target, preserving exact score for opinion-only changes. Same-second edits wait for the clock; future-dated existing reviews produce a clock error. Cancellation preserves the existing review. Signed responses must match draft/account.

`ReviewOutbox` persists the immutable event before delivery, then merges it into the independent rating cache. Routes combine configured defaults, active-user NIP-65 write routes, and verified publication-author read routes. Local Citrine may receive the same event offline; remote work requires validated internet. Acknowledgements/retry metadata are per-route, with exponential delay capped at 15 minutes. Dispatch is process/ViewModel-driven on submission, online-state collection, and Settings retry, not an OS-scheduled worker. Recorded remote failures are not automatically removed on configuration changes. See [offline record](plans/airplane-mode-offline-review-sync.md) and ADRs [0026](decisions/0026-library-card-rating-address-tags.md), [0028](decisions/0028-offline-review-outbox.md), [0035](decisions/0035-cache-first-rating-revisions.md), [0036](decisions/0036-edit-own-book-reviews.md), and [0038](decisions/0038-active-user-relays-for-rating-reads.md).

## Audiobook Playback and Downloads

A verified kind-30040 index with `type=audiobook` opens a Compose playlist in publisher order, including nested leaf occurrences. The first valid HTTPS audio `imeta` on each kind-30041 event supplies its URL and MIME type. `reader` and `duration` supply optional narrator and time. The index duration is optional. Missing media remains visible as an unavailable row. Audio opens bypass the chapter HTML renderer and cache. Saved playlist metadata uses optional fields in the reader snapshot.

Book opening retains verified section events from successful HTTP batches when another batch fails. The Chapters header offers an online retry icon for missing section events and unresolved divisions, including on titles without downloads. Retry uses the open publication index, retains matching loaded sections, and checks for missing sections in the resolved outline. Recovered chapters join the open playlist in publisher order. Saved titles can retain the updated playlist in the reader snapshot. See [ADR 0073](decisions/0073-retry-missing-audiobook-chapters.md).

One Media3 service owns playback, audio focus, and Android media controls. Browsing the app and locking the screen can leave playback running. A separate listening bookmark records the occurrence, recording revision, and offset. A changed recording starts at its beginning. Audiobook cards show that position against the playlist they open, with a duration-weighted bar when the full chapter order and durations are known. Reaching the end of a playable edition records its revision so the card can display Finished and reopening can start from the beginning. Offline playback uses complete local chapters and pauses at the next chapter that requires internet. See [ADR 0066](decisions/0066-audiobook-listening-progress.md).

**Auto-play next chapter** is a device-wide preference that defaults to on. The playback coordinator applies it to the service player so it also governs background listening. When off, Media3 pauses at each chapter boundary and Play resumes into the next chapter. If the contiguous offline queue runs out before the publication does, Play checks whether the next chapter is now accessible. Only the end of the publication's playable sequence can trigger the existing completion rules. See [ADR 0067](decisions/0067-audiobook-autoplay-and-tutorial.md).

The audiobook header opens a Playback settings sheet. The sheet and **Settings > Playback** share the same controls and playback coordinator. Playback speed defaults to 1× and is stored alongside auto-play. Both preferences apply to the audiobook queue and are restored when the service attaches. See [ADR 0068](decisions/0068-shared-playback-settings.md).

Explicit **Download audiobook** queues progressive audio on any validated connection. The download service persists its queue and stores a separate, ordered playlist for reopening from **Audiobooks**. This tab opens complete or partial offline copies directly and shows download activity for titles still awaiting a playable chapter. The writer downloads one recording at a time and enforces a 2 GiB audio budget. Complete recordings are keyed by chapter event revision and normalized URL so shared recordings reuse bytes. Updates retain the current offline edition until the replacement finishes. A failed transfer can be retried, and canceling keeps completed tracks. Streaming and download requests use public HTTPS with validated connectivity and guarded redirects. See ADRs [0064](decisions/0064-audiobook-playback-and-downloads.md) and [0065](decisions/0065-audiobooks-navigation.md).

## Chapter Narration

The [narration UI switch](../app/src/main/java/eu/decentnewsroom/bookshelf/ui/narration/NarrationVisibility.kt) currently hides text-to-speech in both readers and Settings. Set `NARRATION_UI_ENABLED` to `true` to expose the controls described below. Recorded audiobooks and bundled license notices remain accessible.

The **Listen** sheet accepts loaded, rendered Nostr chapters and native EPUB sections. It shares a picker with **Settings → Narration**. A preview uses a fixed local sample in the selected language. Only an explicit start or resume sends book passages to the chosen provider, including passages prepared ahead of playback. The Android option explicitly discovers the default package and lists voices reporting offline support. Bookshelf cannot independently verify that claim.

AppGraph owns the voice catalogue. Both pickers open on individual Piper downloads with 18 voices for 16 languages. The two optional multilingual packs extend coverage to 32 languages overall. `VoicePackStore` uses the public HTTPS client only for an explicit download. It stages, verifies and atomically installs bounded archives in private storage. It rechecks file hashes on acquisition and prevents removal during use. `NarrationEngines` serializes access to native inference across playback sessions. Piper, Supertonic 3 and Kokoro run through Sherpa-ONNX on the CPU. Model failures never switch the reader to Android TTS. See [ADR 0113](decisions/0113-offline-neural-voices.md).

Piper and Kokoro share a pinned pronunciation directory. The store verifies that the expanded archive contains the exact expected eSpeak data before moving or discarding a duplicate. Acquisition rechecks the combined files, and removal preserves the shared directory until the last dependent pack is gone. Existing Kokoro installations migrate offline. See [ADR 0114](decisions/0114-individual-piper-voices.md).

`NarrationTextExtractor` reads the existing structured HTML projection or `ReaderChapterDocument`. `NarrationSegmenter` preserves block identity and UTF-16 source ranges and respects the voice input limit. `AndroidTtsEngine` implements `NarrationEngine` using asynchronous file synthesis. AppGraph creates the engine factory and temporary storage. The existing playback service supplies the lifetime of `NarrationCoordinator`. The reader observes its state through the existing playback owner.

The service owns one synthesis worker per session and a rolling Media3 playlist. It targets 30 seconds ahead, adjusted for speed and synthesis time, with limits of 12 future passages and 90 seconds of playable audio apart from a single oversized passage. One pending entry can wait for its own file while playback buffers. Prefetch loads one future chapter independently. The selected voice and sleep timer continue across chapter boundaries. The coordinator keeps the previous chapter for backward skips, invalidates stale requests on replacement and offers retry at a failed passage or unavailable boundary.

`NarrationChapterSources` follows a captured Nostr outline or the linear spine of a generation-checked local EPUB. Nostr uses the open edition, a matching cached snapshot, then a bounded batch through `ReaderContentCoordinator` while internet is validated. The service never writes the reader snapshot. A visible reader requests its ordinary chapter load when needed. Unresolved sections interrupt playback. Auxiliary EPUB notes can be played independently. These sources retain no UI callbacks.

Narration uses a dedicated local source with opaque media IDs. Published audiobook URLs still use the guarded network and download factory. A 64 MiB budget covers published WAVs under `cacheDir/narration`. Staging files are private, and retired files are removed after Media3 closes its last handle. Startup reclaims abandoned sessions. Explicit playback replaces the active source. Inline audio and the main player pause one another. Removing an imported EPUB stops its narration and removes its listening position.

The player publishes a UTF-16 passage anchor only once playback reaches the passage. The reader uses measured text layouts for starting near the top of the viewport, transient highlighting and automatic following. Manual browsing detaches following. **Follow** reattaches it. **Read here** pauses, resolves the passage and persists the normal reading checkpoint before stopping playback. Nostr uses an additional local anchor for reflow. EPUB uses its existing text anchor. Automatic motion does not write reading progress, advance account tracking, finish a book or mutate saved highlights. Listening and prerecorded audiobook positions stay independent. See [ADR 0112](decisions/0112-narration-foundation.md) and [ADR 0115](decisions/0115-continuous-narration.md).

## Incoming Nostr Book Links

Shared actions locally create stable `nostr:naddr` kind-30040 author/`d` links with an optional validated public `wss://` source hint. Private/local/HTTP hints are excluded. Android `ACTION_SEND` places only URI in `EXTRA_TEXT`, title in `EXTRA_TITLE`; Copy uses the same URI. Shell-owned effects report failures without changing book/reading data. See [ADR 0047](decisions/0047-book-link-sharing.md).

`MainActivity` registers exported `ACTION_VIEW` with `DEFAULT`/`BROWSABLE` for `nostr:`; Android owns chooser/default-app behavior. Strict parsing accepts opaque `nostr:naddr` kind-30040 coordinates within 4,096 characters, preserving exact `d` whitespace. Verified exact relay/HTTP resolution enters ordinary open/render/cache/resume; library cards open details. Invalid/not-found/unavailable outcomes have feedback.

The activity uses `singleTop` and an activity-scoped `ShellViewModel`. Initial intent is consumed once across rotation; every warm intent, including repeats, is new. Process recreation resolves the current intent afresh. New links, normal opens, navigation, and connectivity loss cancel/invalidate resolution. Offline resolution uses held/saved/curated/reading metadata or fresh exact-search cache, without remote discovery. Link handling does not auto-save, track, sign, or publish. HTTPS App Links, incoming `ACTION_SEND`, and NIP-89 announcements are not implemented. See [ADR 0054](decisions/0054-incoming-nostr-book-links.md).

## Settings, Appearance, and Help

Settings adapts the existing stores and delivery queues. `AccountViewModel` handles directory sync and the shell owns the Android signer launcher. Screens cover Reading & Display, Playback, Reading progress & privacy, Account & Sync, Discovery Sources, Nostr Relays, Storage & Offline, Tutorials, and About. Sources separate fixed HTTP APIs, ordered chapter relays, bootstrap/NIP-65 routes, and optional local relay.

Reading progress & privacy separates automatic device-local resume from explicit tracking. Each switch turns public sharing on for one category. The screen previews private reading entries and removals, confirms publication of all account labels, and links to the tracking, highlights and reviews guides. It shares a device-wide pending delivery section with Account & Sync and Storage & Offline. The section shows outstanding destinations and retries signed highlights and reviews. Only Storage & Offline offers **Clear pending**. See [ADR 0116](decisions/0116-reading-privacy-settings.md).

Paper/Sepia/Night apply app-wide, including Material colors and edge-to-edge system-bar contrast before the first frame/after changes. Reader and preview share font/paragraph mapping; existing preferences default to Serif/Left.

The reader header and tap-to-show menu share the same cards. Navigation keeps Back on the leading side, with Aa and Save/Remove plus the book actions menu on the trailing side. The next card groups Contents, Highlights and Listen, followed by progress and tracking with a larger gap and stacked full-width actions. The overlay's scrolling column is capped at the smaller of 75% of viewport and space above bottom navigation. Track/Reset/Stop/Sync retain state, feedback, and at least 48 dp targets. The audiobook player shares navigation and card styling and offers chapter selection in its inline Chapters list. See [menu record](plans/reader-menu-layout.md) and ADRs [0050](decisions/0050-unified-reader-progress-controls.md), [0056](decisions/0056-tutorial-paging-and-shared-navigation.md).

Opening the tap-to-show menu dims the reader, stops any active scroll, and disables user scrolling on the book. The menu controls remain interactive and can scroll independently. Tapping the dimmed area dismisses the menu at the current reading position. Explicit chapter jumps still use the same reader list state.

Tutorials contain ten offline topics with 28 steps. The [EPUB tutorial](decisions/0109-epub-tutorial.md) opens from Settings and from the My Books import form or edition chooser. The import sheet keeps the draft and in-memory matches while the viewer is open. Stable IDs and saveable pager/scroll state survive rotation. Swipes navigate and dots indicate the active step. Each final action is centered below the lesson text in the scrollable body, above the dots. Close/Back return to origin. Typed final actions open existing screens with normal lifecycle. The Account & Sync destination waits for the user's explicit signer action. Tutorials have no durable completion state and remain separate from contextual tips. [Tutorials and authoring](tutorials.md) owns resource details. See [ADR 0058](decisions/0058-tutorial-body-actions.md) for viewer presentation and [ADR 0067](decisions/0067-audiobook-autoplay-and-tutorial.md) for the audiobook topic.

Each step also selects a typed, bundled component illustration between title and body. `TutorialExampleFrame` dispatches to feature examples that reuse production presentation with fictional `TutorialSamples` only: no ViewModels, repositories, network images, cache operations, signer calls, or persisted state. The frame isolates cover-progress composition locals, replaces child semantics with a localized description, excludes pictured controls from keyboard focus, and shields pictured controls from pointer hits without consuming ancestor pager/scroll gestures. Forms are read-only and illustrations have no nested scrolling or modal sheets. Optional local drawables remain supported, exclusively with a description. Shared extracted controls retain production defaults and caller-owned actions. See [ADR 0059](decisions/0059-tutorial-component-illustrations.md).

Contextual tips use stable app-private `OnboardingTipStore` flags initialized synchronously before reader composition. The menu tip records impression; Save/Remove records dismissal on Got it/timeout and leaving composition. Seen tips render only anchors; gestures cannot reopen them. Flags survive books/accounts/restarts/cache clearing. See [ADR 0057](decisions/0057-durable-reader-tip-dismissal.md).

## Persistence, Cache Clearing, and Connectivity

| Store / location | Role |
| --- | --- |
| `filesDir/bookshelf/local-v1.json` | Durable saved membership, tags, summaries |
| `filesDir/bookshelf/epubs/<sha256>.epub`, `.json` and optional `.cover` | Original local import, metadata and cover, independent of cache clearing |
| `filesDir/bookshelf/epubs/<sha256>.position.json` and `.highlights.json` | Atomic device-local position and anchored highlights, including comments and links to signed events. Cache clearing preserves them. |
| `cacheDir/epub/` | Versioned, regenerable EPUB formatting. A 64 MiB disk cache evicts least recently used derivatives. |
| `filesDir/bookshelf/personal-labels-v1.json` | Durable guest/account personal label assignments |
| `filesDir/bookshelf/label-outbox-v1.json` | Durable signed personal-label events, deletion requests, and delivery state |
| `bookshelf_my_books_options` | Device-wide My Books search, sort, filter, and grouping preferences |
| Reader `SharedPreferences` | Appearance, local resume/presentation metadata |
| `filesDir/bookshelf/reading-state-v1.json` | Durable guest/account lists/history, privacy, operations, reading outbox |
| `filesDir/bookshelf/review-outbox-v1.json` | Durable signed review delivery |
| Highlight store/outbox | Private Nostr highlights and durable signed deliveries for both sources |
| `filesDir/bookshelf/reader-cache-v1` | Disposable bounded saved-book snapshots |
| `bookshelf_narration_positions` shared preferences | Local per-publication listening anchor and Nostr Read here anchor, excluded from backup and transfer |
| `cacheDir/narration` | Temporary session audio with startup cleanup |
| `noBackupFilesDir/narration-packs` | Verified offline voices, removable in Settings or Listen, independent of cache clearing |
| `filesDir/bookshelf/audiobook-downloads-v1` and Media3 download index | Disposable offline playlists, audio recordings, and transfer state |
| Audiobook progress `SharedPreferences` | Device-local listening bookmarks |
| `bookshelf_audiobook_preferences` | Shared playback speed and audiobook auto-play |
| `cacheDir/chapter-html` | Disposable rendered fragments |
| `cacheDir/shelf-metadata/v1.json` | Disposable curated summaries, 24-hour freshness |
| `cacheDir/book-ratings/v1/events.json` | Disposable verified rating revisions |
| `cacheDir/book-recommendations/v1` | Disposable ranked recommendations |
| `cacheDir/nostr-profiles/v1` | Disposable verified kind-0 events by pubkey |

Storage & Offline exposes independent HTML, reader-content, audiobook-download, rating, and recommendation statistics. **Clear selected caches** confirms selection, clears sequentially, reports individual failures, and refreshes once with controls disabled during the batch. Clearing audiobook downloads cancels affected transfers and removes offline playlists and audio. Saved books, reading and listening progress, highlights, and signed outboxes stay saved. Transient confirmations use the dismissible app snackbar, consumed after presentation.

**Clear pending**, beside **Retry now** in Storage & Offline, accepts the current distribution of pending highlights and reviews as delivered. Each outbox durably stores `completedByUserAtMillis`, removes entry/pair failure messages, and excludes those entries from all further retries even when routes were never resolved. Real per-route acknowledgement states, signed events/IDs, local highlight associations, and rating cache remain intact. Dispatcher mutexes serialize completion with in-flight delivery; outbox updates cannot overwrite the terminal user-completion marker. Each queue is written independently and failures are reported without claiming the failed queue cleared. Both queues emit durable-write revisions for live counts; the reader observes completion as well. Reading-list publications are outside this action. Unreadable review queues now report failure instead of being treated as empty. See [ADR 0060](decisions/0060-user-completion-of-pending-publications.md).

`ValidatedInternetConnectivity` is the shared online authority: transport without validated internet is offline. Default-network callbacks apply only to their emitting network, preventing late Wi-Fi/cellular/VPN events from overwriting newer status. Offline preserves local edits and permitted local delivery without authorizing remote reads. See [ADR 0034](decisions/0034-default-network-connectivity-state.md).

## Backup and Device Transfer

Android 11 and lower exclude shared preferences, databases, and durable `filesDir/bookshelf` from shared cloud/transfer rules. Android 12+ excludes these from cloud backup but permits explicit transfer of selected bookshelf/reader/chapter-source state. Signer session preferences are excluded from both paths; transfer requires reauthorization. See [ADR 0007](decisions/0007-private-cloud-backup-with-explicit-device-transfer.md).


### Community bookshelf discovery

Home queries configured read relays for recent verified kind 30045 directories while validated internet is available. Discovery excludes the personal `my-book-collection` identifier, selects the newest revision per author and `d` identifier, preserves publication-reference order, and resolves up to 24 kind 30040 books in each of up to eight shelves through the existing API and relay lookup paths (with relay fallback limited to eight unresolved references per shelf). Titles use the `title` tag or the identifier. Home restores public directories and resolved previews from `cacheDir/community-shelves-v1.json` even offline. Online loads, reconnect and Retry request up to 20 events per relay with `since` and reuse unchanged previews. A cache miss or seven days since the full refresh triggers a 100-event request per relay. The snapshot is scoped to configured relays and the hint preference and never modifies My Books. See [ADR 0107](decisions/0107-community-shelf-cache.md). Relay limits and unavailable publication metadata can leave shelves or books undiscovered. See [ADR 0090](decisions/0090-community-shelf-personal-directories.md).

Community shelf author names use the shared verified profile cache. New authors and full refreshes trigger lookups through the existing profile relay routes in batches of four while online. Shelves remain visible during lookup, and a shortened npub is shown when a name is unavailable. Profile results update both Home and the open shelf and are discarded when discovery is replaced or disabled. See [ADR 0091](decisions/0091-community-shelf-author-profiles.md).

Opening a community shelf displays its preview and restores expanded books from the shared snapshot even offline. Online, a verified author-and-identifier request (limit one per relay) revalidates membership in the background. Matching books remain visible, removed references drop out and missing books resolve in batches of twelve. Unresolved entries can be retried. Detail writes update the Home preview without advancing discovery timestamps. See [ADR 0108](decisions/0108-community-shelf-detail.md).

An unresolved entry with a secure relay hint offers a targeted lookup on that relay. This action requires validated internet and the Follow relay hints setting; it uses the same verified publication boundary and leaves failures visible for retry. Closing the shelf, losing connectivity, or changing discovery settings cancels the lookup. See [ADR 0092](decisions/0092-community-shelf-hinted-retry.md).

When a community book is resolved using a suggested relay, its summary retains that secure source hint. Chapter loads, later batches, downloads, retries, and refreshes can include it alongside chapter-specific hints. It occupies one slot in the existing bounded chapter relay set and is ignored when Follow relay hints is disabled. Saved reader snapshots may retain the hint; it never changes configured relay settings. Nested index resolution also uses it as a fallback. See [ADR 0093](decisions/0093-community-source-chapter-relay.md).


### Discovery and relay hint preferences

Device-local discovery preferences persist independently of account and caches. Default shelves can be hidden; disabling community shelves cancels discovery and removes its session results until re-enabled. Relay hints default on for compatibility. When disabled, new publication index and chapter requests omit externally supplied relay hints while continuing to use configured routes and the existing HTTP APIs. When enabled, unresolved community shelf publication coordinates may also be looked up through their secure relay hints. Community refresh and opened-shelf resolution restart when the hint preference changes. Existing in-flight non-discovery requests finish under the policy with which they started.

Background text loading is session-scoped, updates reader snapshots for opened text books after each successful batch, and stops on navigation, lost connectivity, or a pending publication update. Individual failed batches remain available for manual retry. See [ADR 0094](decisions/0094-background-reader-loading.md).

The offline reading allowance is stored in app preferences and applies only to reader snapshots, not chapter HTML or audiobook downloads. See [ADR 0095](decisions/0095-configurable-offline-storage.md).

Temporary reader snapshots share the configured offline reader storage allowance and open before network work, including while offline. See [ADR 0097](decisions/0097-temporary-reader-snapshots.md).
