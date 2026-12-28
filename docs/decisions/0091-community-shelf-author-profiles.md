# ADR 0091: Resolve community shelf author profiles

Status: Accepted; owner verification pending

## Context

Community shelf authors need recognizable names while profile metadata can be unavailable or slow to load.

## Decision

After shelves load, resolve distinct authors through the existing verified profile cache and refresh them through the shared profile relay routes in batches of four while online. Show shelves immediately and update both the Home list and open shelf as names arrive. Use a shortened npub when no profile name is available. Discovery cancellation and generation checks prevent obsolete results from changing current shelves. Profiles retain the existing disposable cache and do not alter relay routing.

## Consequences

Discovery adds bounded kind-0 lookups for shelf authors. Missing or failed profiles do not block shelves, and cached names remain usable when a refresh fails.
