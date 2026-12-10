# Reader menu layout

Status: Implemented, 2026-10-10. Source/static verification only; owner builds, tests, and device acceptance remain pending. This is Compose presentation work, preserving [ADR 0050](../decisions/0050-unified-reader-progress-controls.md)'s unified progress behavior and [ADR 0056](../decisions/0056-tutorial-paging-and-shared-navigation.md)'s shared navigation.

## Layout and ownership

| Card | Contents |
| --- | --- |
| Navigation | Leading Back. Aa and Save/Remove with the book actions menu immediately to its right |
| Chapter actions | Full-width Contents followed by Highlights, both with trailing chevrons |
| Reading progress | Single bar, current/furthest position, tracking/sharing feedback, stacked full-width actions |

The gap below navigation is 12 dp and the gap above progress is 24 dp. Cards retain reader theme, 14 dp internal padding, and 16 dp corners. The top-of-book header uses the same three cards as the tap-to-open menu and preserves the Save/Remove onboarding anchor. The three-dot button opens the existing book actions sheet used by book cards and the audiobook view.

`ReaderControls.kt` shares navigation/card wrappers; `ReaderProgressControls.kt` owns progress contents and stacked actions. `ReaderScreen.kt` supplies existing callbacks/progress slot and measures bottom navigation. One scrolling column is capped at the smaller of 75% of viewport or available space above navigation, without duplicate system insets.

Back uses accessible `BackCloseButton`; other actions have theme-aware filled treatment. Labels may wrap, with at least 48 dp targets. Track/Reset/Stop/Sync keep existing state rules, disabled backgrounds, unavailable-order guidance, and delivery feedback. Reset/Stop preserve bookmarks/history; reaching the end still requires explicit Finish. Comments/Labels and other social entries remain deferred.

## Owner acceptance checklist

- Normal phone: leading Back, end-aligned navigation with the three-dot button immediately after Save/Remove, a shared Contents and Highlights card, and a larger gap above progress. Check both the top of the book and the tap-to-open controls.
- 320 dp width, 200% font scale, increased display size, and short landscape: all labels, tracking actions, and errors remain reachable. Check Save and longer Remove states.
- Paper/Sepia/Night: card contrast, progress, filled/disabled actions. TalkBack order matches visual order and reaches individual controls.
- Untracked/tracked, guest/signed-in, device/public, unknown order, syncing/pending/error: visibility and callbacks retain behavior.
- Contents/Aa/Save/Highlights, the shared book actions sheet, highlight jumps, Reset/Stop, footer position, explicit Finish, and durable onboarding all work without resetting chapter scroll.
- Opening the menu dims the book in each reader theme and stops any active fling. Swiping the dimmed area leaves the reading position fixed. Menu cards remain independently scrollable, and bottom navigation stays interactive.
- Tapping the dimmed area closes the menu without activating the book beneath it. Book scrolling resumes at the same position, and TalkBack can dismiss the menu using the dimmed area.

No Gradle or device verification was performed during implementation. Follow [owner-run verification](../DEVELOPMENT.md#build-and-test-ownership); do not add implementation-mirroring spacing tests or dependencies for this layout.
