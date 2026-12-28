# ADR 0093: Carry community source relays into chapter loading

Status: Accepted; owner verification pending

## Context

A community directory's suggested relay may host both a publication index and its chapters, even when chapter references omit relay hints.

## Decision

Retain the secure source hint on book summaries resolved via a community relay hint. Pass it to chapter lookups alongside chapter-specific hints, including deferred batches, retries, downloads and refreshes. Reserve a slot within the existing relay limit when necessary. Use the source as a fallback for nested index resolution. Saved reader snapshots may retain the hint; verified event checks and the Follow relay hints setting still apply.

## Consequences

An enabled hint can cause chapter requests to contact the suggested relay without changing configured chapter sources. A full relay list drops its final configured member for that request to stay within the connection limit. Disabling relay hints excludes the source from chapter requests.
