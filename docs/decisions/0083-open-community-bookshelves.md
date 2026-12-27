# ADR 0083: Open complete community bookshelves

Status: Accepted; extends ADR 0082.

Keep the bounded Home preview, but retain all parsed shelf references in memory. Opening a shelf resolves the complete ordered list incrementally in batches through the existing API and relay paths. Show unresolved references in place and allow retry; retain resolved results while the screen remains open offline. Opening or browsing does not modify My Books.

Owner build and device verification remain pending.
