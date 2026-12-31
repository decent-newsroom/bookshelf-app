# ADR 0120: Exclude the selected passage from EPUB citations

Status: Implemented; owner verification pending. Extends ADR 0118.

EPUB chapter headings and other bibliographic fields can contain the selected passage. Remove the normalized passage from those fields for the citation shown before signing and the text source tag. Keep the passage in event content. Existing signed events and outbox retries retain their original bytes and event IDs. Source URLs and optional annotation tags retain their existing behavior.
