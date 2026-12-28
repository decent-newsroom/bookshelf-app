# ADR 0095: Configurable offline reading storage

Status: Accepted; owner verification pending. Extends ADR 0094 and supersedes its reader snapshot byte limits and the reader cache entry limit in ADR 0078.

## Decision

Users can set the total offline reader snapshot allowance in MiB under Storage & Offline. The default is 1 GiB and zero disables the total byte allowance. The preference persists across launches. A changed allowance takes effect on the next snapshot save; older snapshots are evicted least-recently-used while the snapshot being saved is protected, including when that one snapshot exceeds the allowance. There is no separate per-book snapshot byte limit or production entry count limit. Existing outline validation and practical device memory and filesystem limits remain. Other caches and audiobook downloads have independent policies.

## Consequences

Users control the space devoted to offline reading, while an individual large book can be saved intact. A protected oversized book can put the cache over the selected allowance. Reducing the allowance does not immediately delete books. Owner build and device verification are pending.
