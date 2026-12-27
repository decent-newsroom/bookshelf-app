# My Books sorting, filters, and labels

Status: Local controls and label publication implemented; owner build/device verification pending. See [ADR 0083](../decisions/0083-local-my-books-labels.md) and [ADR 0085](../decisions/0085-personal-label-publication.md). This plan extends the saved-only My Books view described in the [architecture](../ARCHITECTURE.md) and the [reading lists record](reading-lists-and-finished-history.md).

## Goals and presentation

Start with a floating menu button on My Books. Position it above the content and bottom navigation, and open a scrollable Material-styled sheet containing search, sorting, filters, a hide-read toggle, grouping, and **Clear filters**. Indicate active filters and provide accessible names, touch targets, and keyboard and screen-reader support. Follow existing Compose styling and work across screen sizes and themes. Preserve existing opening, long-press actions, and swipe-to-remove behavior.

Search title and author. Offer sorting by percentage read, last opened, title, or author, with a direction control and stable tie-breaking. Keep books with unknown progress or no opening date visible and place unknown values after known values in either direction. Filter by one or more personal labels and authors; define multi-selection as matching any selected value within a filter and all active filter categories together. A **Hide read books** toggle uses existing reading presentation and finished-history rules, including rereading, rather than introducing a separate completion definition. Show a distinct no-results message with a clear-filters action when the saved library is nonempty but the current selection matches nothing.

Persist search, sort and direction, selected labels and authors, grouping, and the hide-read toggle across navigation and app restarts. **Clear filters** resets search, selected labels and authors, and hide-read; retain sort and grouping. Keep these preferences independent of disposable caches.

## Personal labels and booklists

Allow any number of personal labels per saved book. Add a searchable label picker to the existing book-actions menu, with creation, assignment, and removal. Show labels as attractive, accessible chips consistent with the app theme, with wrapping or sensible overflow for long names and many labels. Keep personal labels distinct from publisher-provided kind-30040 metadata and the kind-1985 completion label.

Offer optional **Group by label** to create booklist-style sections. A book with multiple labels appears in each applicable group; books without labels appear under **Unlabeled**. Apply the current search and filters before grouping, then apply the selected sort within each group. Use stable group-and-book keys for repeated books. Removing a book from My Books must not accidentally remove other books or their labels.

## Privacy and publication

Add a **Publish labels** toggle under **Settings > Reading progress & privacy**, off by default. Label creation and editing remain available offline and without an account. Clearly explain that enabling publication makes labels public and that disabling it stops future publication but cannot guarantee removal of events already distributed to relays.

When publication is enabled for a signed-in account, retain local changes durably and queue them for delivery using the chosen Nostr label format. Handle offline operation, signer refusal, account changes, and retries without losing edits; preserve signed event IDs on retries. Do not silently migrate guest labels into an account or publish private labels without an explicit user choice. Specify the behavior of existing labels when publication is enabled, pending events when disabled, edits and removals, and account transitions before implementation. Remote work must respect validated connectivity and existing local-relay policy.

Personal labels use the supplied kind-1985 `ugc` format; removal uses a kind-5 deletion referencing the signed label event. Cross-device imports, conflict behavior, offline recovery, and protocol limitations are described in [ADR 0086](../decisions/0086-cross-device-personal-labels.md). Durable labels and publication state remain independent of cache clearing.

## Implementation sequence

1. Add the floating button and filtering/sorting sheet, with accessible controls and existing visual conventions.
2. Introduce a testable library projection for search, filters, read visibility, and sorting, using existing saved membership, reading progress, and finished-history data.
3. Persist view preferences and connect controls, clear behavior, and empty states.
4. Define the label protocol, privacy and durable storage decisions; update `docs/ARCHITECTURE.md` and add or supersede an ADR as behavior is implemented.
5. Add personal label editing and chips, then grouped booklists.
6. Add the privacy toggle and the explicitly defined account, offline, signer, and publication workflow.
7. Update `CHANGELOG.md` under Unreleased and document delivered behavior and any remaining limitations.

## Verification

Cover all sort modes and directions, unknown values and tie-breaking; search and combined filters; empty and no-results states; finished and rereading behavior; persistence across navigation, restart, and cache clearing; unlimited assignments, long labels, and repeated books in groups. Cover default-private behavior, guest/account isolation, enable/disable transitions, offline changes, signer rejection, retries with unchanged signed IDs, removals, relay read failure, and concurrent updates according to the final protocol decision. Check narrow layouts, themes, touch targets, screen readers, and existing book actions on a device.

[The owner runs builds, tests, and device checks](../DEVELOPMENT.md#build-and-test-ownership); agents must not run Gradle verification on this machine.
