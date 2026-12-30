# ADR 0107: Cache public community shelf previews

Status: Accepted, owner verification pending. Revises the session lifetime in ADR 0082 and profile refresh cadence in ADR 0091.

Resolving Home previews repeats many publication lookups even when directories have not changed. Keep a single disposable, atomic snapshot in `cacheDir/community-shelves-v1.json`. Store up to 100 verified public directory revisions and up to eight previews keyed by event ID. The snapshot is device-wide, scoped to configured relay URLs and the hint preference. Active-user relay discovery can finish after startup, so changes to those additional read routes do not invalidate public previews. Disabling discovery hides the snapshot and stops work.

Show cached results before relay work, including offline. A missing, incompatible or week-old snapshot calls for a full request (100 per relay) on the next online load. Between rebuilds use a limit of 20 per relay and an inclusive `since` one minute before the last request that returned usable public directory events. Use local request start times to avoid trusting author clocks. Empty responses leave the snapshot and cursor alone. An expired snapshot remains available during outages.

Merge top-ups by author and identifier before selecting previews so empty revisions can remove old shelves. Reuse unchanged previews and cached author profiles, refreshing profiles for new authors and on full rebuilds. Bounded queries may miss late or high-volume updates until a rebuild. Full shelf detail beyond the preview remains session-only. My Books and signed events are independent.
