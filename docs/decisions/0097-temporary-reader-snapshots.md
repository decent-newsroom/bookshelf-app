# ADR 0097: Temporary reader snapshots

Status: Accepted; owner verification pending. Extends ADRs 0094 and 0095.

## Decision

Cache reader snapshots for opened text books whether or not they are in My Books. Open retained snapshots immediately before an online revision check, and persist successful background batches. Snapshots outside My Books expire seven days after their last access or write. Remove expired entries opportunistically during cache reads, writes and statistics; no background timer is required. The current My Books directory exempts saved books from time-based expiry, so adding a temporary book to My Books preserves the snapshot. Removing a book from My Books makes its existing snapshot subject to expiry.

Temporary and saved snapshots share the configurable reader storage allowance and existing least-recently-used eviction, and can be cleared together in Settings. Expiry and eviction never remove saved-book directory membership, progress, highlights or signed outboxes. Incomplete or failed background fetches may leave partial snapshots. Existing revision-update confirmation and non-regression rules remain in force for temporary books.

## Consequences

Recently opened books can reopen quickly and use available cached sections offline. Peeks eventually leave the cache without a scheduled cleanup job. A cache entry can be evicted before its expiry when storage is constrained. Owner build, tests and device verification are pending.
