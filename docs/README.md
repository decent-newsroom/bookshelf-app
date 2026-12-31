# Engineering documentation

Start with the current guides; use ADRs for rationale and implementation records for acceptance checks and deferred work.

| Guide | Purpose |
| --- | --- |
| [Architecture](ARCHITECTURE.md) | Current boundaries, data flows, persistence, and invariants |
| [Development](DEVELOPMENT.md) | Setup, owner-run verification, and releases |
| [Decision index](decisions/README.md) | All ADRs, including superseded decisions |
| [Tutorials and authoring](tutorials.md) | Approved lesson copy, resources, and release checks |
| [Highlight threading](HIGHLIGHT_THREADING.md) | NIP-22 book-root and chapter-parent tags |

## Implementation records and remaining work

These records summarize implemented slices; they do not establish that builds or device acceptance checks passed.

| Record | Status / remaining work |
| --- | --- |
| [Bookshelf architecture refactor](plans/bookshelf-architecture-refactor.md) | Owner reported a passing build and tests for `426d705`. [Follow-up cleanup](decisions/0111-route-scoped-reading-and-settings.md) and device checks await verification. |
| [Mercury search](SEARCH_IMPROVEMENT_PROPOSAL.md) | Implemented; global language selection and analyzer guarantees deferred |
| [Quartz migration](QUARTZ_RELAY_CLIENT_MIGRATION.md) | Directory/profile and chapter transports implemented |
| [Ratings and suggestions](plans/book-ratings-and-suggestions.md) | Ratings implemented; suggestion policy exists without a production discovery UI |
| [Offline review synchronization](plans/airplane-mode-offline-review-sync.md) | Durable delivery implemented; scheduling and route reconciliation limits recorded |
| [Precise reader progress](plans/precise-reader-progress.md) | Physical resume and chapter recovery implemented; semantic anchors and text-weighted progress planned |
| [Reader menu](plans/reader-menu-layout.md) | Implemented; owner build/device verification pending |
| [Nested publication indexes](plans/nested-publication-indexes.md) | Implemented; owner build/device verification pending; reverse-parent search deferred |
| [Cover progress](plans/book-thumbnail-reading-progress.md) | Implemented; approximate intermediate percentages remain |
| [Reading lists and finished history](plans/reading-lists-and-finished-history.md) | Implemented; deferred extensions listed |
| [My Books filters and labels](plans/my-books-filters-and-labels.md) | Implemented; owner build/device verification pending |
| [Full-text search and recommendations](plans/full-text-search-and-recommendations.md) | Implemented, including persistent recommendation cache |
| [Tutorial component illustrations](plans/tutorial-component-illustrations.md) | All 28 steps in the [current catalog](tutorials.md) have illustrations. Owner build/device verification pending |
| [Native book narration](plans/native-book-narration.md) | Temporarily hidden by `NARRATION_UI_ENABLED`. When enabled, download [individual Piper voices](decisions/0114-individual-piper-voices.md) or choose multilingual packs or Android voices. [Continuous playback and reader synchronization](decisions/0115-continuous-narration.md) are implemented in source. Owner verification and reusable audio caching remain open. |
| [Narration foundation, Phase 1](plans/native-book-narration-phase-1.md) | Implemented under [ADR 0112](decisions/0112-narration-foundation.md). Owner build, tests and device validation pending. |
| [Local EPUB publications and native reader](plans/epub-local-publications.md) | Native EPUB route implemented under [ADR 0101](decisions/0101-native-epub-reader.md). Owner build and device verification pending |
| [Libation audiobook library](plans/libation-audiobook-library.md) | Proposed private audiobook import and library integration |

## References and historical evidence

- [R1 rating format](references/R1-ratings.md): supplied protocol text; the app's inclusive score policy is documented separately.
- [Decent Newsroom Books API](references/decent-newsroom-books-api.json): supplied preferred-API contract.
- [Mercury API](Mercury/swagger.json): historical fallback contract.
- [Security audit, 2026-08-27](SECURITY_AUDIT_2026-08-27.md): dated baseline and remediation evidence, not a current security assessment.
- [Changelog](../CHANGELOG.md): release history. [Tickets](../TICKETS.md): owner-maintained backlog, which may include ideas or older behavior.

## Maintenance

Describe implemented behavior in `ARCHITECTURE.md`. Update it and add or supersede an ADR when changing boundaries, persistence, networking, lifecycle, or important invariants. Label proposals explicitly and record implemented features/fixes under `CHANGELOG.md`'s Unreleased section.

Keep operational commands in `DEVELOPMENT.md`, rationale in ADRs, and approved copy under `tutorials/`. Link instead of repeating them. Retain historical ADRs and audit evidence with clear status/supersession notes. Documentation-only consolidation does not require a new architectural decision.

