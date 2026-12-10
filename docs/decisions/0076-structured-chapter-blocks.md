# ADR 0076 — Render structured chapter blocks

- Status: Accepted
- Date: 2026-12-10
- Extends: ADRs 0074 and 0075

## Context

The chapter reader converts HTML to Compose text for selection and highlighting. That conversion flattens structures such as table cells and quote styling, and collapses whitespace in preformatted blocks. The AsciiDoc parser also represents some styled paragraphs and delimited verse using more general block types.

## Decision

- Parse rendered chapter fragments locally with Jsoup into native Compose blocks. Use a left rule for quotes and show attribution beneath the quote. Preserve whitespace in verse, code, and literal blocks and render scene breaks as dividers.
- Lay out table cells by row and column, including spans and header cells. Allow horizontal scrolling for wide tables and preformatted lines. Show admonition labels and the numbers on code callout explanations.
- Use the chapter's selectable text and highlight anchors within structural blocks. Keep nested images and audio in document order with their existing media loading and playback policies.
- Normalize affected AsciiDoc source forms before rendering. Version the fragment cache key so existing HTML can regenerate. An offline open can regenerate the affected fragments from saved chapter sources through the same bounded cache.

## Device checks

- Open a chapter containing a quote with attribution, indented verse, a scene break, and code with long lines and numbered callouts. Check placement, whitespace, scrolling, and selection.
- Check a table with headers and both kinds of span on a narrow screen. Verify that scrolling keeps cells aligned and that links in cells work.
- Check an admonition or quote containing nested media. Reopen a previously saved chapter offline and verify that block formatting can regenerate from its saved source.
