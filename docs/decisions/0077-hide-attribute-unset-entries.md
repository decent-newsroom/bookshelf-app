# ADR 0077 — Hide attribute-unset entries in chapters

- Status: Accepted
- Date: 2026-12-10
- Extends: ADR 0076

The pinned AsciiDoc parser treats standalone attribute-unset entries as prose and can stop reading header attributes when it encounters one. Use the parsed block locations to remove both unset spellings from prose before rendering. Keep verbatim examples and verse intact. For header attributes, discard assignments superseded by a later unset and parse the remaining entries in order. The body cleanup addresses displayed syntax. The renderer's existing attribute substitution model is header-based.

Version the HTML fragment cache key so online openings regenerate older fragments. When a saved book is opened offline, chapters with unset entries can regenerate from their saved source through the bounded HTML cache.
