# ADR 0070 — Publication labels in book details

Status: Accepted. Supersedes [ADR 0069](0069-publication-language-labels.md).

Date: 2026-12-10

Book details display the distinct nonblank publication labels for each namespace in publisher order. The `ISO-639-1` namespace supplies the language row and `license` supplies the license row. Other namespaces display their own label rows.

If a publication declares any uppercase `L` tags, each lowercase `l` label must explicitly mark a matching namespace. With no declarations, marked labels use their mark and unmarked labels belong to `ugc`. [NIP-32](https://github.com/nostr-protocol/nips/blob/master/32.md)

Store labels by namespace in the existing serialized book summary. Keep its scalar language as the first language for compatibility. Older summaries still decode and use their scalar language until their publication metadata is refreshed.
