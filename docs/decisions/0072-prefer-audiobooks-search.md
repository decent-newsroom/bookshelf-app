# ADR 0072: Prefer audiobooks in search

- Status: Accepted
- Date: 2026-12-10
- Extends: ADRs 0043 and 0071

## Context

The Books API accepts text queries, and the LibriVox catalog uses publication identifiers beginning with `librivox-`. Verified publication metadata already identifies audiobooks through the `type` tag.

## Decision

Add **Prefer audiobooks** as a session-only search option, off by default. Show `librivox` alongside the editable input when the app adds it. Apply the keyword to an ordinary metadata or chapter query on explicit submission, including an empty field. Keep an existing occurrence, retain language filters, and preserve explicit field queries, quoted phrases, and exact references. The chapter toggle still controls which endpoint receives the search.

At presentation time, order the returned results by `BookSummary.isAudiobook` and preserve the original order within each group. Apply the same ordering to cached results using the preference captured on submission. The expanded query uses the existing validation, repository, and cache paths.

## Consequences

The keyword improves discovery of LibriVox titles within the API's search results. Other audiobooks can also appear first when returned by the query, and other matching books remain visible.
