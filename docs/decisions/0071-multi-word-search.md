# ADR 0071: Multi-word book and chapter search

- Status: Accepted
- Date: 2026-12-10
- Extends: ADRs 0009 and 0043

## Context

A full-query search can miss books whose title and author contain different terms, or chapters whose terms occur far apart. The Books API accepts a query string and leaves its matching and ranking to the backend.

## Decision

Keep the full query as the primary request. For unquoted queries with at least two distinct whitespace-separated terms, also search for the longest eligible term once per enabled text endpoint. Metadata queries retain their language filter, and title and author queries retain their field. Section lookups need a term of at least four characters. Exact references, subject and identifier filters, and wholly quoted phrases keep their existing lookup behavior.

Include additional verified candidates only when every term appears as a case-insensitive substring in the selected metadata or within one chapter. Preserve primary rank within each channel and use the existing coordinate merge and parent lookup. Keyword requests share the existing concurrency, cancellation, retry, and partial-result handling.

## Consequences

Separated and reordered terms can match within the candidate limits of the existing API. An eligible text channel can make one additional search request. The API still determines which candidates it returns and how the primary query handles phrases.
