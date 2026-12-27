# ADR 0085: Personal label publication

Status: Accepted; owner build and device verification pending. Extends [ADR 0083](0083-local-my-books-labels.md).

The account-specific **Publish labels** preference defaults to off. Enabling it authorizes publishing the account's existing and future personal assignments. Guest assignments remain separate. Disabling pauses signing and delivery; it cannot retract events already distributed. Account changes invalidate pending signer work and prevent delivery for another account.

Each assignment is a signed kind-1985 event with empty content and tags `L=ugc`, `l=<label>,ugc`, and `a=<kind-30040 coordinate>`. A removal signs a kind-5 event referencing the original event ID and kind 1985. Deletion is a request to relays, not a guarantee of erasure. The signer response must match the draft and verify before the immutable event is durably queued. Local assignments provide the durable desired state from which unsigned work can be reconstructed after restart; signed events and per-destination delivery information remain independent of cache clearing. Cross-device import is specified by [ADR 0086](0086-cross-device-personal-labels.md).

Delivery is process-driven, checks current account and privacy, allows the configured local relay offline, and requires validated internet for remote routes. It retries the original signed IDs with per-destination status and backoff. Removing an unsent label prevents new attempts; deletion targets destinations where the original may have been delivered, including uncertain in-flight attempts. A request already transmitted when privacy or account changes cannot be recalled. Signer rejection leaves the local desired labels intact for a subsequent attempt.
