# Changelog

All notable user-facing changes to Bookshelf are documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/)
and versions follow [Semantic Versioning](https://semver.org/).

## [Unreleased]

### Changed

- Find **Third-party licenses** at the end of **Settings → About**, below the source code link. Open each project to see what it does, read the bundled license offline, and follow links to its source and credits.
- Published EPUB highlights now include a readable source reference and a separate, searchable ISBN when available. The file type and language use labels. Already signed highlights keep their original signatures when retried.

### Fixed

- Keep publishing other events while a relay is silent. Bookshelf saves late confirmations without a 15-second deadline and skips in-flight deliveries on retry. Reviews also recognize replies that the relay already has the event.

## [v0.3.1]

- Use the same Highlights list and publishing form for EPUBs and Nostr books. Preview the passage and its EPUB citation, including a valid ISBN when available, before signing. Existing highlights stay private until you publish them. Retry pending deliveries from Settings.
- Open the Highlights and Reviews guides from Reading progress & privacy, see what becomes public, and retry pending deliveries. Settings now shows which relays are still waiting for a review.
- All three reading privacy switches now turn public sharing on. Existing choices stay the same. Bookshelf asks before publishing existing labels.
- Temporarily hide text-to-speech controls, voice downloads and previews. Recorded audiobooks and their playback settings remain available.
- Split navigation, discovery, library, reader and account work into separate feature owners. Canceled book opens and late signer responses are checked against the current request.
- Keep cached shelves available offline and refresh stale curated shelves when validated internet returns.
- Keep confirmed EPUB imports and removals running when the activity rotates.
- Calculate progress for the displayed edition and reuse the open book’s reading information while scrolling.
- Avoid duplicate storage scans when opening Settings.
- Clear the offline Search notice when connectivity returns. Search waits for an explicit retry.
- Keep an interrupted account switch from exposing the previous account’s reading data or personal labels.

## [v0.3.0]

- Open the Import EPUBs tutorial from Settings, the EPUB import form or the Gutenberg edition chooser.
- “View all” shows previously loaded community books immediately and checks the selected shelf for changes in the background.
- Community bookshelves now open from cache, including offline. Home checks for recent changes with a smaller relay request and refreshes the full list weekly.
- Choose a publisher’s Nostr edition or import the original Gutenberg EPUB for offline reading, even when only one edition matches.
- Save matched Nostr books to My Books when importing Gutenberg links.
- Import EPUBs from public HTTPS links and open an unambiguous matching Nostr publication for recognized Project Gutenberg links.
- Keep long EPUB prose paragraphs together so internal reader blocks do not force a line break.
- Space EPUB paragraphs without adding large gaps between internal chunks of the same paragraph.
- Apply the selected text alignment to imported EPUBs even when publisher styles specify alignment.
- Import EPUBs from public HTTPS Blossom links into My Books for offline reading, verifying the blob hash.
- Use the standard reader header for EPUB cover art, metadata and controls. Render image-only covers that wrap local raster images in SVG.
- Clarify that removing an EPUB deletes its Bookshelf copy and associated data while keeping the imported source file.
- Import reflowable EPUB 2 and 3 files from My Books and read them offline in the native Compose reader with shared appearance settings, nested Contents, illustrations, and footnote navigation.
- Save EPUB reading positions and private highlights on this device. Settings can clear EPUB formatting files without removing imports or reading history.
- Reject unsupported fixed-layout and encrypted EPUBs, and require confirmation before opening an external link.
- Report excessively nested EPUB metadata as exceeding the XML limit.
- Use the native reader’s block rules when rendering EPUB text, including verse.
- Open Filter & sort, Search and Import EPUB from a bottom sheet in My Books. Show Clear filters at the top of the filter sheet and give it the same background in empty search results.
- Import EPUBs from files or a link in a bottom sheet with filled buttons.
- Mark a book as read from its book menu.
- Show the book title above Contents and Highlights in the reader controls.
- Combine duplicate missing-section notices in the reader.

## [v0.2.9]

- Cache opened books outside My Books for fast reopening, expiring unused copies after one week.
- Allow full book refreshes with more than 8 MiB of chapter content.
- Make offline reading storage configurable and remove the per-book snapshot size limit.
- Load remaining book sections in the background, retain more than 500 sections in the reader, and save batches for offline reading with larger cache limits.
- Use a community book's suggested source relay when loading its chapters.
- Offer to retry unavailable community books on their suggested secure relay.
- Show unavailable community shelf books as cards with blank covers and their identifiers.
- Show community bookshelf authors' profile names, with shortened npub fallback.
- Title-case community bookshelf names and their section heading.
- Add screenshots to the Zapstore listing.

## [v0.2.8]

- Exclude personal My Books directories from community bookshelf discovery.
- Include audiobook openings in My Books' Last opened sort.
- Sort My Books by most recent activity when selecting Last opened.
- Require a longer swipe to trigger book removal in My Books.
- Ask for confirmation before removing a book with a swipe in My Books.
- Search locally cached chapter contents from My Books.
- Collapse the My Books author filter list until requested.
- Default My Books to the saved bookshelf order, with an option to restore it after sorting.
- Fix event signing requests being rejected by Amber because their payload was URL-encoded.
- Arrange label choices in wrapping rows in the label editor.
- Save a typed personal label directly from the keyboard or Add label action.
- Show personal labels inside My Books cards.
- Use a filter icon for the My Books filter and sort button.
- Remove the redundant label editing button beneath My Books cards.

## [v0.2.7]

- Enlarge the existing launcher book within the adaptive icon foreground.
- Mention that a book’s naddr can be pasted into the search bar in the Search tutorial.
- Add a link to the Bookshelf chat room on the About page.
- Import public read marks from the signed-in account into finished history and My Books, even when new local finish marks remain private.
- Import personal labels and deletion requests published by the signed-in account on other devices, retaining offline edits when relay reads are incomplete.
- Choose whether Home shows default shelves or loads community shelves, and control whether book and chapter relay hints are followed.
- Publish personal book labels through an account-specific privacy setting, with signed Nostr events and durable relay retries.
- Search and sort My Books, filter by author or personal labels, hide read books, and group saved books into label booklists.
- Open community bookshelves to browse their complete book lists, with incremental loading and retry for unavailable books.
- Discover recent community bookshelves on Home, with links to their books.
- Replace audiobook download trash buttons with a swipe-left removal gesture and confirmation.
- Swipe left on a My Books card to remove it, revealing a trash icon on a red background.
- Keep division information from overlapping the reading progress heading, and allow it to wrap within the card.
- Keep audiobook download status and actions inside book cards and give the actions the standard secondary button background.
- Open saved books and cached audiobook playlists immediately while checking for updates in the background.
- Ask before updating a downloaded book or audiobook when a newer publication revision is found.

## [v0.2.6]

- Fix GitHub release verification by pinning the Gradle 9.9.4 distribution checksum.
- Make nested sections in the reader's Contents menu collapsible.
- Refresh large downloaded text books in chapter batches while preserving the previous copy if the refresh fails.
- Load large text books in chapter batches, let readers retry unavailable contents, and download remaining sections for offline reading.
- Update the GitHub release workflow to use Node.js 24 versions of the checkout and Java setup actions.

## [v0.2.5]

- Keep AsciiDoc attribute-unset entries such as `:figure-caption!:` out of chapter text.
- Add matching space above and below inline audio controls in the chapter reader.
- Keep blockquote borders from extending into trailing blank lines.

## [v0.2.4]

- Remove compiler warnings from audiobook download actions and offline playlist selection.
- Declare the Media3 opt-in for audiobook download-state checks.
- Show AsciiDoc blockquotes, verse, scene breaks, code and literal blocks, tables, admonitions, and numbered code callouts in the chapter reader. Preserve inline formatting while restoring verse whitespace, and use row numbers for legacy callouts without labels.
- Show AsciiDoc images in their original chapter positions, including block captions and images within paragraphs.
- Play embedded AsciiDoc audio in regular book chapters, with play, pause, and seeking on supported recordings.
- Keep audiobook chapters from successful fetch batches and retry missing chapters from the playlist, including for audiobooks without downloads.

## [v0.2.3]

- Add Prefer audiobooks to search. It adds librivox to the query even when the field is empty and puts audiobook results first.
- Find books and chapters by multiple search words even when the words appear apart or in a different order.
- Add an Audiobooks shelf to Home with seven LibriVox recordings.
- Remove the Relay field from book details.
- Show all NIP-32 language labels, separate licenses, and other labels by namespace in book details.
- Use a playback speed slider with 0.25× increments from 0.75× to 2×.

## [v0.2.2]

- Update the Zapstore listing.
- Make versioned changelog headings readable by Zapstore so publications include release notes.
- Use the same controls at the top of a book and in the reading menu. Contents appears above Highlights in one card, and the three-dot menu beside Save or Remove opens the existing book actions.
- Bring reader-style Back, Save or Remove, and book actions to audiobooks. Keep chapter selection in the inline chapter list and remove the Audiobook label beside Back.
- Move audiobook speed and auto-play into the Playback settings panel, opened with the speedometer icon, and add a Playback page in Settings. Bookshelf remembers both choices across titles and app restarts.
- Add an offline audiobook tutorial for finding titles, playing chapters, and listening to downloads.

## [v0.2.1]

- Keep audiobook playback controls visible while scrolling and use icons for offline actions, with a themed button for downloading.
- Show the saved listening position, progress bar, and finished status on audiobook download cards.
- Show download counts inside audiobook cards and move removal to a trash icon on each card.

## [v0.2.0]

- Add an Audiobooks tab for offline listening and download management, and use icons for Home, My Books, Audiobooks, and Settings.
- Dim the book and pause reader scrolling while the tap-to-show menu is open. Tap the dimmed area to close the menu and resume reading.
- Add audiobook playlists from Nostr media tags, with chapter narrators and durations, background playback, listening bookmarks, and on-demand downloads for offline listening.
- Exclude directly contained publication indexes from More like this, including other revisions of those indexes and previously cached recommendations.

## [v0.1.28]

- Add Refresh downloaded copy to saved-book actions. Fetch current book, nested-index, and chapter revisions by coordinate, update saved metadata and rendered offline content, and recover the existing bookmark. Keep the previous download when a refresh is incomplete, fails, or would replace it with older content; require an internet connection.
- Load nested kind-30040 publication indexes with mixed chapter/index children in publisher order.
- Show hierarchical Contents and titled Books/Parts/Acts story breaks, preserve occurrence-aware bookmarks and offline structure, and recursively broadcast original signed descendants. Bound cycles and expansion, retain readable partial branches, and prevent incomplete structure or bodies from claiming complete reading progress.


## [v0.1.27]

- Add Clear pending beside Retry now in Settings > Storage & Offline to mark pending highlights and reviews as delivered, clear their delivery errors/counts, and stop retries while retaining signed events. Preserve unreadable review queues instead of treating them as empty.
- Make the reader's highlight action jump immediately to the chapter containing the saved passage instead of animating through the book, and label it "Jump to passage".
- Illustrate all 22 tutorial steps with the app's reader controls, highlighted passage, search results, review forms, progress, and Settings components using offline fictional examples. Examples follow the app theme, have accessible descriptions, and preserve tutorial scrolling and navigation without changing user data.
- Give the reader's floating highlight controls 48 dp of clearance from the selection handles, and move them above the selection when space below is limited.
- Add the app description below the Bookshelf title and above the version in Settings > About.
- Organize the reader menu into separate navigation, Highlights, and reading-progress cards. Keep Back at the left, wrap the other navigation actions at the right, and give tracking extra space above with full-width stacked actions; use the same navigation and progress styling in the book header.
- Permanently remember dismissed reader Save/Remove and tap-to-show-menu hints across books and app restarts, including when leaving the reader before the timeout.
- Use consistent icon-only back and close controls across Settings, Tutorials, and the reader.
- Show Continue reading on Home only when the Reading now shelf is empty, avoiding competing reading sections.
- Register Bookshelf for incoming Android `nostr:naddr` book links. Open verified kind-30040 publications through the normal reader and resume flow, show library-card details, and report malformed, unsupported, unavailable, or offline links without automatically saving the book.
- Add Discard changes as a secondary button with a visible background in the end-of-book editor and review sheet, keeping the original rating and review intact; new drafts can also be discarded.
- Populate Tutorials with eight friendly lessons covering reading comfort, book and chapter search, saving and resuming, offline reading, highlights, reviews, tracking, and account connection. Each works offline with two or three steps; the existing tracking-help link opens Track a book.
- Simplify My Books to saved books without sub-tabs. Keep Reading now on Home and show Finished at the bottom as a centered grid of compact covers, with up to seven per row and the most recent completions first.
- Merge reader tracking controls with the position indicator in the book header and tap-to-show menu, with one progress bar, concise tracking and sync status, and theme-aware filled actions. Remove the separate tracking sheet and Aa shortcut while preserving reading-position, reset/stop, and completion behavior.
- Keep reader menu actions reachable with scrolling at large text sizes, wrap the Aa theme/alignment controls, and give those controls and the inline Write/Edit review action visible backgrounds. Preserve a visible background for disabled secondary actions, including Sync during synchronization.
- Document a Getting started tutorial draft and its integration plan for review, covering discovery, reader controls, saved books, resume, offline reading, and optional account connection.
- Add the offline Tutorials catalog and reusable viewer infrastructure, with Getting started and Tracking progress topics ready for user-authored content. Contextual tracking entry points reuse the same topic viewer without changing reading state or contacting relays.
- Make cover reading indicators easier to see with a larger badge, thicker progress ring, opaque backing, and contrasting outer border; hide them on Continue reading thumbnails, book-opening artwork, and reader-header covers.
- Add Track progress to the reader menu and reader settings, with a scrollable sheet for Track, Reset, Stop, and Sync plus current status and bookmark guidance.
- Add a dedicated Reading progress & privacy Settings screen with automatic-resume guidance, current sharing modes, and accessible privacy controls.
- Add Share book and Copy book link actions that create a stable NIP-19 address from the publication's exact author and `d` coordinate, with an optional public source-relay hint.
- Show reading progress in the corner of book covers throughout the app, including unsaved books: a highlighted ring for partial progress and a filled circle at 100% read.
- Report 100% at the bottom of a complete book, preserve chapter offsets through Finish/review cards, and keep incomplete publications from appearing fully read.
- Coordinate local chapter display, scroll resume, and explicit Nostr section tracking; preserve bookmarks through Reset/Stop, prevent stale advances after tracking actions or account changes, and keep rereading independent from finished history.
- Fix the My Books tab-row compilation error by using the Material 3 secondary tab indicator API.
- Refresh pending-highlight counts when background delivery changes, show outstanding relay/chapter acknowledgements and their errors in Settings, and add Retry now to Storage & Offline.
- Complete highlight delivery when a resolved remote destination moves to the configured local relay, and preserve per-event relay failures so successful chapter delivery cannot hide a failed highlight.
- Add explicit reading tracking and finished-book history that work locally without an account, with independent privacy preferences and selected-entry public sharing.
- Show tracked books in Home's Reading now and add Saved, Reading, and Finished views to My Books, independent of saved-library membership.
- Add Track, Reset, Stop, section progress, and delivery feedback in the reader; show explicit Finish and a signed-in inline review card after the book's final section.
- Synchronize public reading lists as kind 16374 snapshots and completed-book labels as kind 1985 events, with durable account-scoped pending work, immutable signed retries, and label-before-removal delivery.
- Keep scrolling publication windows fixed at three seconds, request signer interaction only through explicit actions when background permission is unavailable, and preserve reading state when caches are cleared.


## [v0.1.26]

- Hide the More like this Retry button when the book edition is not indexed for recommendations.
- Fit the opening cover card to the artwork's proportions and fill it edge to edge, preventing the fallback background from peeking around the image.
- Show a large, generously padded cover while opening a book, with a full-title-and-author fallback when artwork is missing, loading, or unavailable.
- Jump directly to the selected chapter from the table of contents instead of animating through intervening chapters.
- Replace Include book contents with Search book contents: enabled searches chapter text only, validates 4–160 characters, and shows the full-text hint beside the toggle.
- Keep content search matches together in one result card containing the book header, matching chapter, excerpt, and Open matching chapter action.
- Replace separate cache-clear buttons in Settings with selection toggles and one Clear selected caches action, including a combined confirmation and per-cache failure reporting.
- Add Rate and review directly after See details in the book menu, opening the review form with the active reader's cached review ready to edit.
- Add a publication type, chapter count, and Read card above community ratings in book details, while retaining type and chapter count in the metadata.
- Embed More like this below community ratings as a carousel shared with Home, with cached results shown immediately and independent loading, offline, and retry feedback.
- Persist recommendations in a separate bounded 24-hour cache, retain stale results offline or on refresh failure, and expose independent storage statistics and clearing in Settings.
- Simplify Search to all publication metadata by default, with an optional Include book contents toggle instead of scope buttons. Keep the toggle for the current app session and support `content:` for chapter-only searches.
- Give full-text chapter searches a two-minute read timeout instead of 20 seconds so expensive queries have more time to return results.
- Make the stalled-response cancellation regression test observe body-source reads directly instead of relying on HTTP event-listener timing.
- Add All, Title, Author, Subject, and Inside books search controls, visible partial-result notices, and an explicit action to open a matching chapter after normal reader loading.
- Align search validation with the extended Books API, reject unrelated parent-book matches, reconcile chapter hits with current publication revisions, and stop discovery requests while offline.
- Add More like this in book details with verified, server-ranked recommendations, local saved-book filtering, a bounded session cache, and independent offline/error/retry states.
- Cancel discovery HTTP work when dismissed or superseded, including response reads and fallback attempts, and preserve reader resume when a matching chapter is unavailable.
- Search the active user's verified NIP-65 read relays alongside configured relays for community ratings and recent-rating suggestions.
- Show cached community-rating summaries immediately in book details, while publisher and relay refreshes continue independently.
- Include profile aggregator alongside the current read relays, to improve publisher and reviewer profile lookup.


## [v0.1.25]

- Let signed-in readers edit their own book rating and written review from Community ratings. Prefill the composer from their current review, save the signed revision to the durable review outbox, and show the updated rating from the local cache.
- Show cached community ratings immediately, refresh them in the background when online, and replace older revisions by the newest `kind:pubkey:d` event in both the list and rating cache. Compact old cached revisions locally in the background at app startup, including offline.
- Normalize pasted `nostr:naddr` references before Search resolves their exact publication coordinates.
- Add a **Delete** action for saved private highlights. Queued or published highlights remain protected because their immutable signed events may still be delivering.
- Keep validated online/offline status stable while Android hands the default network between Wi-Fi, cellular, and VPN transports.


## [v0.1.24]

- Improve reader resume precision by persisting the in-chapter pixel offset, and make fresh reading progress start at 0% instead of counting the first chapter as complete.
- Move the Reading & Display preview beneath its controls, give it a theme-aware border, and add text alignment to the in-reader controls.
- Give secondary actions a theme-aware filled background so their padded touch targets align visually with adjacent controls.
- Present the Settings About source-code destination as a text link with the repository name.
- Cap the reader's tap-to-reveal-menus hint at one lifetime impression, persist it when shown, and add a **Got it** dismissal control.
- Split the Compose UI into bounded feature, reader, shared-component, and signer-effect packages while keeping BookshelfApp as the composition root.
- Restore the Home feed's scroll position after opening a book and returning to Home.
- Cache successfully opened saved books for offline reading, use cached chapters before remote fallbacks, and present source-neutral offline availability notices in the reader.
- Publish highlights with NIP-22 root tags for their kind `30040` book index and parent tags for the kind `30041` chapter containing the quote.


## [v0.1.23]

- Treat relay duplicate acknowledgements as successful immutable-highlight delivery so retries can complete.
- Change Settings behavior, so Back gesture from details navigates to main settings list.


## [v0.1.22]

- Align Settings headers with the main app content and use the edge Back gesture to return Home.
- Improve highlights context menu.


## [v0.1.21]

- Reorganize Settings into dedicated Reading, Account, Sources, Relays, Storage, and About screens.
- Add persistent reader font and paragraph alignment controls with a live preview.
- Show pending publications, offline state, and safe cache actions alongside the existing account and relay configuration.


## [v0.1.20]

- Highlights
- Add validated-offline rating reads, durable locally saved review delivery, optional local Citrine publication, and automatic deferred relay synchronization.
- Resolve cached and refreshed Nostr author profiles in community review details, displaying reviewer names when available.
- Look up verified reviews for library cards and full books exclusively through interoperable `a`/`A` publication-address tags; publication emits its namespaced `d` convention plus companion `k=30040` and publication-author `p` tags.


## [v0.1.19]

- Clarify Mercury book-opening APIs by naming the resolved-index operation `openBook`.
- Keep zero-chapter kind `30040` publication indexes discoverable as library cards, label them as full text unavailable, and prevent them from opening the reader.
- Publish and read rating events using each publication index's declared type for the namespaced d target and m tag, defaulting to `book` when unset.


## [v0.1.18]

- Accept pasted NIP-19 publication `naddr` references in Search, resolve their exact coordinates through secure relay hints and configured read relays, and retain the API fallback.


## [v0.1.17]

- Expose transient community-rating summaries on book summaries, hydrated through the dedicated ratings repository.
- Add verified R1 book-rating parsing, aggregation, Quartz relay reads, and the Community ratings details flow.
- Route rating publication to configured defaults, the active user's write relays, and the publication author's NIP-65 read relays.
- Accept inclusive normalized rating endpoints `[0, 1]` as an explicit compatibility policy pending R1 clarification.
- Show rating-cache size, event count, and last successful sync in Settings, with an independent safe clear action.


## [v0.1.16]

- Display the current app version beneath the Settings sections.
- Open books by tapping the card and show My Books, publication details, and configured local-relay actions on long press.
- Show publisher profile information and parsed publication/event metadata in a book details modal.
- Queue and broadcast the original signed book index and all available signed chapters to the configured local relay.
- Replace the deprecated plain-tooltip position provider with the positioned Material 3 tooltip API.


## [v0.1.15]

- Move bookshelf synchronization actions from Account to the Relays Settings section.
- Confirm when the optional local relay is saved or disabled from Settings.
- Add persistent contextual tooltips for saving books to My Books and revealing reader navigation and settings menus by tapping the reading view.


## [v0.1.14]

- Make the system Back gesture return every non-Home page to Home, including cancelling a pending book open.
- Reorganize Settings into collapsible Appearance, Account, Relays, and Cache sections, including read-only NIP-65 relay visibility and an optional local Citrine relay.
- Add Compose Material Icons Extended for app iconography.
- Make Sepia the default theme for new reader preferences.


## [v0.1.13]

- Discover verified NIP-65 user relay lists and route reads and directory publishing to the account's read and write relays.
- Migrate directory, profile, and known-relay publication-index traffic to Quartz's shared Nostr relay client.
- Show relay-specific directory sync outcomes and bounded rejection reasons instead of a generic no-acceptance error.
- Move persistent chapter retrieval to Quartz relay subscriptions, preserving relay hints and Mercury fallback.

## [v0.1.12]

- Add a Home **Continue reading** card for the most recently opened saved book, including durable chapter progress and resume behavior.
- Fix signed local bookshelf directories being rejected before publication because their required publish-only metadata was compared as an editable collection tag.
- Add an explicit, retryable **Sync to relays** action for publishing the current local My Books directory after signer or relay failures, while retaining a separate pull action.

## [v0.1.11]

- Open saved independently published books from their resolved kind `30040` index, including its chapter relay hints, when Mercury does not mirror that index event.
- Show book-opening errors on the My Books screen instead of silently returning to the saved-books list.
