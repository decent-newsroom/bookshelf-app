# ADR 0082: Community bookshelves on Home

Status: Accepted

Discover recent public kind 30045 directory events through the existing read relays, verifying signatures and selecting the newest revision for each author and identifier. Reuse directory reference parsing and publication resolution, preserving item order. Bound discovery to eight shelves and 24 books per shelf, with relay fallback for at most eight unresolved books per shelf, and identify the author with a shortened public key. Results remain in memory and do not change the signed or local My Books directory. Refresh when connectivity returns or the user retries. Availability depends on configured relays and publication metadata.

Owner build and device verification remain pending.
