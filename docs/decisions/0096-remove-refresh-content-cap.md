# ADR 0096: Remove refresh content cap

Status: Accepted; owner verification pending. Extends ADR 0079 and supersedes its aggregate refresh content budget.

## Decision

Continue fetching distinct chapter coordinates in bounded batches, but do not reject a complete text-book refresh based on aggregate retained chapter content or event metadata size. Preserve complete-structure and chapter checks, revision regression checks, and atomic replacement of the offline snapshot. Existing outline and transport constraints continue to apply.

## Consequences

Books with more than 8 MiB of chapter content can be refreshed. Large refreshes can require substantial memory, network traffic, and device storage; allocation or storage failures must leave the previous snapshot intact. Owner build and device verification remain pending.
