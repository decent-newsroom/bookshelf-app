# ADR 0118 — EPUB highlight references and labels

Implemented for Android. Owner verification pending. Supersedes the citation format in [ADR 0117](0117-epub-highlight-publication.md).

## Context

The first EPUB publishing implementation spread the source across individual bibliographic tags and external thread identifiers. Readers using clients that display highlight references need a single readable citation.

## Decision

Use a text `r` source for the citation shown before signing. Keep the ISBN out of the citation text. When the package supplies a valid ISBN, show it separately in the preview and add the [NIP-73](https://github.com/nostr-protocol/nips/blob/master/73.md) pair `["i", "isbn:<normalized ISBN>"]` and `["k", "isbn"]`. A recognized Project Gutenberg link may follow as a separate `r` source. Keep comment URLs marked as mentions.

Use paired [NIP-32 labels](https://github.com/nostr-protocol/nips/blob/master/32.md). Bookshelf uses the `MIME` namespace for `application/epub+zip` and its existing `ISO-639-1` namespace for recognized languages. Omit the language pair when no two-letter code is available. See the [event example](../HIGHLIGHT_THREADING.md#imported-epubs).

Validate the new layout before signing and when accepting new deliveries. The outbox can retry previously signed events in their original format. Rewriting their tags would invalidate the signature. Nostr book highlights retain their existing book and chapter references.

## Verification

Check the preview against signed tags with and without ISBNs, languages, Gutenberg links and comment URLs. Check malformed labels, long Unicode fields, mixed references and retries of both signed formats.
