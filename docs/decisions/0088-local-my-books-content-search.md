# ADR 0088: Search cached My Books chapter content

Status: Accepted; owner-run build and device checks pending.

My Books search includes available chapter titles, summaries, and raw content from its existing offline reader snapshots, alongside title and author matches. It searches only saved book coordinates, on a background dispatcher, with a short input debounce and cancellation when the query changes. The UI identifies the offline-content scope.

Snapshots are bounded and may be partial, missing, evicted, or cleared, so content results are not exhaustive. Search does not fetch remote content, create a separate index, or refresh cache eviction timestamps. Existing filters and ordering apply to content matches.
