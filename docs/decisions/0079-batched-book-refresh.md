# ADR 0079: Batched book refresh

- Status: Accepted; refresh and snapshot byte limits superseded by [ADR 0096](0096-remove-refresh-content-cap.md) and [ADR 0095](0095-configurable-offline-storage.md)
- Date: 2026-12-25
- Extends: 0062, 0078

## Context

Reader batches make later chapters accessible, but the explicit refresh path still stopped at 500 bodies and therefore could not replace a large text book's offline copy.

## Decision

Fetch text chapter bodies in batches of 50 distinct coordinates across the known resolved outline. Keep the existing coordinate-based source reconciliation, revision consistency and complete-refresh rules. Bound aggregate retained chapter content and event metadata to 8 MiB, accounting for repeated chapter occurrences, and retain the independent 16 MiB per-snapshot storage limit. A missing chapter, incomplete structure, regression, cancellation, exceeded content budget or failed snapshot write must not replace the previous offline copy. Audiobook refresh retains its existing bound.

## Consequences

Large text books can refresh past 500 chapters within the existing outline and offline storage limits. Refresh remains a full operation and can take time; failure preserves the previous snapshot. Owner-run build, tests and device verification remain necessary.
