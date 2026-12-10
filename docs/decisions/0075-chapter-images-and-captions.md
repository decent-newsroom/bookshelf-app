# ADR 0075 — Render chapter images and captions

- Status: Accepted
- Date: 2026-12-10
- Extends: ADR 0074

## Context

The native reader's HTML-to-text conversion preserves text formatting and links but drops the drawable for image tags. AsciiDoc block titles already appear in the rendered HTML below their images.

## Decision

- Render images in document order from the existing chapter HTML, including saved fragments. Block macros produce a figure with a selectable caption beneath it. Inline macros occupy a text-sized slot within their paragraph. Alt text supplies the image description and remains available when a figure fails to load.
- Keep captions in the chapter-wide text used for highlight anchors. Retain the single replacement character used by the text converter for each image.
- Use a dedicated Coil loader for author-hosted images in the reader with the same validated-internet, public HTTPS address, and redirect checks used for audio. Image requests go directly to the host when the image enters composition and can use Coil's regular caches.

## Device checks

- Open a chapter with captioned and uncaptioned figures, an in-paragraph icon, and an audio clip. Verify order, image fit, caption formatting and selection, and links around the media.
- Reopen a saved chapter and check a broken or unavailable image. Verify its caption and alt text remain readable.
