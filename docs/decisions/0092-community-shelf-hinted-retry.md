# ADR 0092: Retry community books on their hinted relay

Status: Accepted; owner verification pending

## Context

An unavailable community shelf entry may include a relay hint. General discovery uses bounded relay sets, so an individual hint may not be contacted or may need another attempt.

## Decision

Offer a targeted lookup for unresolved entries with valid secure hints. Show the suggested relay and respect validated connectivity and the Follow relay hints preference. Query that relay directly through the existing verified publication transport, match the result to the original reference, and update the open shelf. Leave failures retryable. Cancel the request with other shelf work when the shelf, connectivity, or discovery settings change.

## Consequences

An explicit retry can contact a relay outside configured sources when the user has enabled relay hints. Insecure hints are not offered, and the action does not change relay configuration or the user's bookshelf.
