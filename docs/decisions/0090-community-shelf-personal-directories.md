# ADR 0090: Exclude personal directories from community shelves

Status: Accepted; owner-run build and device checks pending. Extends [ADR 0082](0082-community-bookshelves.md).

Community shelf discovery excludes kind 30045 directories whose `d` tag is exactly `my-book-collection`, the identifier used for personal My Books lists. Apply this before the shelf limit and book resolution, without excluding other directories by the same author. Personal directory synchronization remains unchanged.

Discovery still uses bounded recent relay results, so excluding personal directories does not guarantee discovery of every other shelf on a relay.
