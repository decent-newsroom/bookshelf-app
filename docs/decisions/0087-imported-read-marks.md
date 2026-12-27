# ADR 0087: Imported read marks

Status: Accepted; owner build and device verification pending. Extends [ADR 0086](0086-cross-device-personal-labels.md).

The signed-in account's verified kind-1985 `L=ugc`, `l=read,ugc` events are imported as finished-book evidence during the personal-label relay refresh. They are not editable personal labels. Import happens independently of the setting that keeps new local finish marks private; that setting still controls local publication. The settings text explains the distinction.

Imported events and same-author kind-5 event-ID tombstones are persisted in the account's reading state. Tombstones may arrive before the referenced read event. Absence, offline operation, and failed or partial relay reads never remove evidence. A deletion removes only the referenced imported evidence; a separate local finished record remains. Existing independently retained reading history is not retroactively erased. Guest and other account state remain isolated.

The normal finished-history projection combines imported evidence with local finished records and feeds Home, reading presentation, and My Books filtering. Imported read evidence supersedes an older public tracking entry in the presentation; newer tracking or local rereading remains visible. Imported-only entries remain available offline, with unresolved metadata loadable through existing book resolution.
