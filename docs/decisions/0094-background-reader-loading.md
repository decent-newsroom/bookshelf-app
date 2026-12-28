# ADR 0094: Background reader loading

Status: Accepted; owner verification pending. Extends ADR 0078. Storage limits are superseded by [ADR 0095](0095-configurable-offline-storage.md).

## Context

A reader that only fetches sections on demand presents deferred contents and identifier-derived titles until the reader reaches them. The 500-body retention limit also evicted earlier sections in long books.

## Decision

Open text books promptly with the initial batch, then fetch deferred sections in bounded batches while the reader session remains online. Retain all loaded section bodies in the current session. Apply results only to the same unchanged reader detail, yield to explicit reader operations, and stop on navigation or a pending publication update. Failed sections remain manually retryable. For saved books, each successful background batch is merged into the offline snapshot. Increase the snapshot limit to 64 MiB per book and 1 GiB in total; bounded least-recently-used eviction still applies. Explicit downloads retain their existing persistence behavior. Audiobook loading is unchanged.

## Consequences

Contents acquire event titles and bodies progressively without reader interaction, including beyond 500 sections. Large books can use more session memory and network traffic. Background loading stops when connectivity is lost and resumes on a subsequent opening. Owner build and device verification are pending.
