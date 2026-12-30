# ADR 0108: Revalidate opened community shelves

Accepted, owner verification pending. Revises the detail lifetime in ADRs 0083 and 0107.

Opening a shelf signals interest in its current membership even during the seven-day preview window. Show the Home preview, then restore expanded summaries from the same disposable snapshot. While online, request kind 30045 for that author and exact directory identifier with limit one per read relay. Verify responses without changing the active user's routes. Compare revisions using the discovery ordering, including equal-time ID ties. A timeout or absent response leaves known membership intact. A newer verified empty directory clears it.

Keep matching summaries in reference order, resolve missing entries in batches of twelve, and persist the revised membership and completed expansion. Home still displays only the first 24 references. Home and detail writes reconcile against the current snapshot so a late response cannot replace a newer revision of the same shelf. Detail refreshes leave the discovery cursor and full-refresh time unchanged. Expanded results expire with their shelf's presence in the cached previews or cache eviction. Opening revalidates membership, without repeating metadata requests for every known book.
