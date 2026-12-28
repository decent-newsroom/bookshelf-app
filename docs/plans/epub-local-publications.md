I would implement EPUB support in Bookshelf as a **local publication format with a Nostr-native social layer**, rather than as another Nostr publication format.

The distinction is important: Bookshelf should become capable of reading books that do not exist on Nostr, without making those books second-class citizens in the rest of the application.

The EPUB remains the canonical publication. Nostr carries the reader's relationship with the publication.

## **1. Architectural model**

The publication stays local. Selected metadata and reader-generated content can be distributed.

This also establishes a useful architectural precedent for locally imported audiobooks. Bookshelf becomes format-agnostic at the library and social layers while retaining format-specific reading and playback engines.

## **2. EPUB rendering engine**

I would use [**Readium Kotlin Toolkit**](https://github.com/readium/kotlin-toolkit?utm_source=chatgpt.com) rather than implement EPUB parsing and rendering internally.

It is specifically designed for native Android reading applications and provides the underlying rendering and navigation infrastructure without imposing its own library or reader UI.

| Capability                   | Readium support                             |
| ---------------------------- | ------------------------------------------- |
| EPUB 2 and EPUB 3            | Yes                                         |
| Reflowable layout            | Yes                                         |
| Fixed layout                 | Yes                                         |
| Publisher stylesheets        | Yes                                         |
| Embedded fonts               | Yes                                         |
| Illustrations and SVG        | Supported, subject to rendering limitations |
| Table of contents            | Yes                                         |
| Pagination and scrolling     | Yes                                         |
| Internal navigation          | Yes                                         |
| Text selection               | Yes                                         |
| Highlight decorations        | Yes                                         |
| Persistent reading positions | Locator API                                 |
| Full-text search             | Yes                                         |
| Text-to-speech               | Yes                                         |
| Readium LCP DRM              | Optional                                    |

Readium provides the publication model, parser and navigator. Bookshelf remains responsible for the application interface, storage and annotation management.&#x20;

[image](https://www.google.com/s2/favicons?domain=https://github.com\&sz=32)

GitHub+2



### **Faithful rendering**

I would make the publisher's design the default, rather than automatically applying Bookshelf's typography.

Expose two reading modes:

**Original edition**

Publisher typography, spacing, ornamentation and layout.

**Personal reading mode**

User-selected fonts, margins, line heights and colors.

Readium supports toggling publisher styles and overriding reading preferences for reflowable publications. Fixed-layout books necessarily have fewer customization options.&#x20;

[image](https://www.google.com/s2/favicons?domain=https://readium.org\&sz=32)

Readium Kotlin+1



This is particularly valuable for poetry, illustrated editions, textbooks and visually elaborate publications.

## **3. Import pipeline**

The import process should be entirely device-local and available even to users who are not logged into Nostr.

Support Android's system file picker, opening EPUB attachments from other applications, and importing multiple files at once.

\#chatgpt-mermaid-\_r_5kd\_{font-family:-apple-system-body,ui-sans-serif,-apple-system,system-ui,"Segoe UI",Helvetica,"Apple Color Emoji",Arial,sans-serif,"Segoe UI Emoji","Segoe UI Symbol";font-size:16px;fill:rgb(237, 237, 237);}@keyframes edge-animation-frame{from{stroke-dashoffset:0;}}@keyframes dash{to{stroke-dashoffset:0;}}#chatgpt-mermaid-\_r_5kd\_ .edge-animation-slow{stroke-dasharray:9,5!important;stroke-dashoffset:900;animation:dash 50s linear infinite;stroke-linecap:round;}#chatgpt-mermaid-\_r_5kd\_ .edge-animation-fast{stroke-dasharray:9,5!important;stroke-dashoffset:900;animation:dash 20s linear infinite;stroke-linecap:round;}#chatgpt-mermaid-\_r_5kd\_ .error-icon{fill:rgb(48, 48, 48);}#chatgpt-mermaid-\_r_5kd\_ .error-text{fill:rgb(237, 237, 237);stroke:rgb(237, 237, 237);}#chatgpt-mermaid-\_r_5kd\_ .edge-thickness-normal{stroke-width:1px;}#chatgpt-mermaid-\_r_5kd\_ .edge-thickness-thick{stroke-width:3.5px;}#chatgpt-mermaid-\_r_5kd\_ .edge-pattern-solid{stroke-dasharray:0;}#chatgpt-mermaid-\_r_5kd\_ .edge-thickness-invisible{stroke-width:0;fill:none;}#chatgpt-mermaid-\_r_5kd\_ .edge-pattern-dashed{stroke-dasharray:3;}#chatgpt-mermaid-\_r_5kd\_ .edge-pattern-dotted{stroke-dasharray:2;}#chatgpt-mermaid-\_r_5kd\_ .marker{fill:rgb(175, 175, 175);stroke:rgb(175, 175, 175);}#chatgpt-mermaid-\_r_5kd\_ .marker.cross{stroke:rgb(175, 175, 175);}#chatgpt-mermaid-\_r_5kd\_ svg{font-family:-apple-system-body,ui-sans-serif,-apple-system,system-ui,"Segoe UI",Helvetica,"Apple Color Emoji",Arial,sans-serif,"Segoe UI Emoji","Segoe UI Symbol";font-size:16px;}#chatgpt-mermaid-\_r_5kd\_ p{margin:0;}#chatgpt-mermaid-\_r_5kd\_ .label{font-family:-apple-system-body,ui-sans-serif,-apple-system,system-ui,"Segoe UI",Helvetica,"Apple Color Emoji",Arial,sans-serif,"Segoe UI Emoji","Segoe UI Symbol";color:rgb(237, 237, 237);}#chatgpt-mermaid-\_r_5kd\_ .cluster-label text{fill:rgb(237, 237, 237);}#chatgpt-mermaid-\_r_5kd\_ .cluster-label span{color:rgb(237, 237, 237);}#chatgpt-mermaid-\_r_5kd\_ .cluster-label span p{background-color:transparent;}#chatgpt-mermaid-\_r_5kd\_ .label text,#chatgpt-mermaid-\_r_5kd\_ span{fill:rgb(237, 237, 237);color:rgb(237, 237, 237);}#chatgpt-mermaid-\_r_5kd\_ .node rect,#chatgpt-mermaid-\_r_5kd\_ .node circle,#chatgpt-mermaid-\_r_5kd\_ .node ellipse,#chatgpt-mermaid-\_r_5kd\_ .node polygon,#chatgpt-mermaid-\_r_5kd\_ .node path{fill:rgb(9, 23, 44);stroke:rgb(31, 78, 148);stroke-width:1px;}#chatgpt-mermaid-\_r_5kd\_ .rough-node .label text,#chatgpt-mermaid-\_r_5kd\_ .node .label text,#chatgpt-mermaid-\_r_5kd\_ .image-shape .label,#chatgpt-mermaid-\_r_5kd\_ .icon-shape .label{text-anchor:middle;}#chatgpt-mermaid-\_r_5kd\_ .node .katex path{fill:#000;stroke:#000;stroke-width:1px;}#chatgpt-mermaid-\_r_5kd\_ .rough-node .label,#chatgpt-mermaid-\_r_5kd\_ .node .label,#chatgpt-mermaid-\_r_5kd\_ .image-shape .label,#chatgpt-mermaid-\_r_5kd\_ .icon-shape .label{text-align:center;}#chatgpt-mermaid-\_r_5kd\_ .node.clickable{cursor:pointer;}#chatgpt-mermaid-\_r_5kd\_ .root .anchor path{fill:rgb(175, 175, 175)!important;stroke-width:0;stroke:rgb(175, 175, 175);}#chatgpt-mermaid-\_r_5kd\_ .arrowheadPath{fill:rgb(175, 175, 175);}#chatgpt-mermaid-\_r_5kd\_ .edgePath .path{stroke:rgb(175, 175, 175);stroke-width:1px;}#chatgpt-mermaid-\_r_5kd\_ .flowchart-link{stroke:rgb(175, 175, 175);fill:none;}#chatgpt-mermaid-\_r_5kd\_ .edgeLabel{background-color:rgb(0, 0, 0);text-align:center;}#chatgpt-mermaid-\_r_5kd\_ .edgeLabel p{background-color:rgb(0, 0, 0);}#chatgpt-mermaid-\_r_5kd\_ .edgeLabel rect{opacity:0.5;background-color:rgb(0, 0, 0);fill:rgb(0, 0, 0);}#chatgpt-mermaid-\_r_5kd\_ .labelBkg{background-color:rgba(0, 0, 0, 0.5);}#chatgpt-mermaid-\_r_5kd\_ .cluster rect{fill:rgb(48, 48, 48);stroke:rgba(255, 255, 255, 0.15);stroke-width:1px;}#chatgpt-mermaid-\_r_5kd\_ .cluster text{fill:rgb(237, 237, 237);}#chatgpt-mermaid-\_r_5kd\_ .cluster span{color:rgb(237, 237, 237);}#chatgpt-mermaid-\_r_5kd\_ div.mermaidTooltip{position:absolute;text-align:center;max-width:200px;padding:2px;font-family:-apple-system-body,ui-sans-serif,-apple-system,system-ui,"Segoe UI",Helvetica,"Apple Color Emoji",Arial,sans-serif,"Segoe UI Emoji","Segoe UI Symbol";font-size:12px;background:rgb(48, 48, 48);border:1px solid rgba(255, 255, 255, 0.15);border-radius:2px;pointer-events:none;z-index:100;}#chatgpt-mermaid-\_r_5kd\_ .flowchartTitleText{text-anchor:middle;font-size:18px;fill:rgb(237, 237, 237);}#chatgpt-mermaid-\_r_5kd\_ rect.text{fill:none;stroke-width:0;}#chatgpt-mermaid-\_r_5kd\_ .icon-shape,#chatgpt-mermaid-\_r_5kd\_ .image-shape{background-color:rgb(0, 0, 0);text-align:center;}#chatgpt-mermaid-\_r_5kd\_ .icon-shape p,#chatgpt-mermaid-\_r_5kd\_ .image-shape p{background-color:rgb(0, 0, 0);padding:2px;}#chatgpt-mermaid-\_r_5kd\_ .icon-shape .label rect,#chatgpt-mermaid-\_r_5kd\_ .image-shape .label rect{opacity:0.5;background-color:rgb(0, 0, 0);fill:rgb(0, 0, 0);}#chatgpt-mermaid-\_r_5kd\_ .label-icon{display:inline-block;height:1em;overflow:visible;vertical-align:-0.125em;}#chatgpt-mermaid-\_r_5kd\_ .node .label-icon path{fill:currentColor;stroke:revert;stroke-width:revert;}#chatgpt-mermaid-\_r_5kd\_ .node .neo-node{stroke:rgb(31, 78, 148);}#chatgpt-mermaid-\_r_5kd\_ [data-look="neo"].node rect,#chatgpt-mermaid-\_r_5kd\_ [data-look="neo"].cluster rect,#chatgpt-mermaid-\_r_5kd\_ [data-look="neo"].node polygon{stroke:url(#chatgpt-mermaid-\_r_5kd\_-gradient);filter:drop-shadow( 1px 2px 2px rgba(185,185,185,1));}#chatgpt-mermaid-\_r_5kd\_ [data-look="neo"].swimlane.cluster rect{filter:none;}#chatgpt-mermaid-\_r_5kd\_ [data-look="neo"].node path{stroke:url(#chatgpt-mermaid-\_r_5kd\_-gradient);stroke-width:1px;}#chatgpt-mermaid-\_r_5kd\_ [data-look="neo"].node .outer-path{filter:drop-shadow( 1px 2px 2px rgba(185,185,185,1));}#chatgpt-mermaid-\_r_5kd\_ [data-look="neo"].node .neo-line path{stroke:rgb(31, 78, 148);filter:none;}#chatgpt-mermaid-\_r_5kd\_ [data-look="neo"].node circle{stroke:url(#chatgpt-mermaid-\_r_5kd\_-gradient);filter:drop-shadow( 1px 2px 2px rgba(185,185,185,1));}#chatgpt-mermaid-\_r_5kd\_ [data-look="neo"].node circle .state-start{fill:#000000;}#chatgpt-mermaid-\_r_5kd\_ [data-look="neo"].icon-shape .icon{fill:url(#chatgpt-mermaid-\_r_5kd\_-gradient);filter:drop-shadow( 1px 2px 2px rgba(185,185,185,1));}#chatgpt-mermaid-\_r_5kd\_ [data-look="neo"].icon-shape .icon-neo path{stroke:url(#chatgpt-mermaid-\_r_5kd\_-gradient);filter:drop-shadow( 1px 2px 2px rgba(185,185,185,1));}#chatgpt-mermaid-\_r_5kd\_ .node text{font-size:14px;font-weight:600;letter-spacing:normal;fill:rgb(153, 206, 255);}#chatgpt-mermaid-\_r_5kd\_ .edgeLabels text{font-size:13px;font-weight:600;letter-spacing:-0.08px;fill:rgb(153, 206, 255);}#chatgpt-mermaid-\_r_5kd\_ .node tspan[font-weight="normal"],#chatgpt-mermaid-\_r_5kd\_ .edgeLabels tspan[font-weight="normal"]{font-weight:600;}#chatgpt-mermaid-\_r_5kd\_ .edgeLabel .label rect{opacity:1;rx:13px;ry:13px;fill:rgb(0, 14, 26);stroke:rgb(26, 62, 95);stroke-width:1px;}#chatgpt-mermaid-\_r_5kd\_ .node rect,#chatgpt-mermaid-\_r_5kd\_ .node circle,#chatgpt-mermaid-\_r_5kd\_ .node ellipse,#chatgpt-mermaid-\_r_5kd\_ .node polygon,#chatgpt-mermaid-\_r_5kd\_ .node path{fill:rgb(0, 40, 77);stroke:rgba(255, 255, 255, 0.1);stroke-width:1px;}#chatgpt-mermaid-\_r_5kd\_ .node rect{rx:16px;ry:16px;}#chatgpt-mermaid-\_r_5kd\_ .mermaid-decision .label-container{fill:rgb(0, 14, 26);stroke:rgb(26, 62, 95);stroke-dasharray:2,2;}#chatgpt-mermaid-\_r_5kd\_ .edgePaths .flowchart-link{stroke:rgb(175, 175, 175);stroke-width:1px;stroke-linecap:round;stroke-linejoin:round;}#chatgpt-mermaid-\_r_5kd\_ .marker{fill:rgb(175, 175, 175);stroke:rgb(175, 175, 175);}#chatgpt-mermaid-\_r_5kd\_ :root{--mermaid-font-family:-apple-system-body,ui-sans-serif,-apple-system,system-ui,"Segoe UI",Helvetica,"Apple Color Emoji",Arial,sans-serif,"Segoe UI Emoji","Segoe UI Symbol";}Select EPUB fileValidate EPUBCalculate fingerprintAlready imported?Open existing copyCopy to local storageParse publication metadataExtract cover and navigationCreate local library entryReady to readYesNo

Extract the following information from the EPUB package:

| Metadata                 | Purpose                   |
| ------------------------ | ------------------------- |
| Title and subtitle       | Library display           |
| Authors and contributors | Attribution               |
| Language                 | Filtering and narration   |
| ISBN                     | Social interoperability   |
| Publication identifier   | Edition identification    |
| Publisher                | Edition metadata          |
| Publication date         | Bibliographic information |
| Description              | Book detail screen        |
| Subjects                 | Categories                |
| Cover                    | Library presentation      |
| Spine                    | Reading order             |
| Navigation document      | Table of contents         |
| Layout properties        | Rendering configuration   |

The original EPUB should remain unchanged. Extracted covers, cached metadata and reading state should be stored separately.

Metadata corrections by the user should not modify the EPUB itself.

## **4. Book identity — independent of storage format**

This is arguably the most important architectural addition.

Currently, a Nostr-native book can be identified by its publication event address. An imported EPUB has no such address, and it should not need one.

I would distinguish three levels of identity.

| Level   | Identifies                     | Example                 |
| ------- | ------------------------------ | ----------------------- |
| Work    | The abstract literary work     | Pride and Prejudice     |
| Edition | A particular published edition | ISBN, Gutenberg edition |
| File    | The exact imported artifact    | SHA-256 of EPUB bytes   |

### **External identifiers**

NIP-73 already supports ISBN identifiers. Bookshelf can reference an external book directly, without requiring anyone to publish the book to Nostr first.&#x20;

[image](https://www.google.com/s2/favicons?domain=https://github.com\&sz=32)

GitHub



```json
["i", "isbn:9780141439518"]
["k", "isbn"]
```

I would implement the following identification hierarchy:

| Identifier              | Use                                         |
| ----------------------- | ------------------------------------------- |
| ISBN-13                 | Preferred edition identifier                |
| Project Gutenberg URL   | Public-domain edition                       |
| Open Library work URL   | Work-level identification                   |
| Canonical publisher URL | Edition without ISBN                        |
| EPUB package identifier | Local identification or supporting evidence |
| SHA-256                 | Exact-file identification and deduplication |

The EPUB package identifier is not necessarily globally reliable. Nor is the file hash a reliable identifier of a literary work: two EPUBs may contain identical text but differ in compression, stylesheets or metadata.

Books without recognized external identifiers should still be importable and shareable. Bookshelf could use the user's published library card as a Nostr reference in these cases.

I would not introduce automatic fuzzy matching of books at this stage. Allow users to manually associate identifiers if necessary.

## **5. Library cards**

Library cards should become the bridge between locally held publications and the Nostr ecosystem.

A library card represents **a reader's relationship with a book**, not a claim to have published or authored it.

LIBRARY CARD

## **Pride and Prejudice**

Jane Austen

English · EPUB

Currently reading

ISBN 9780141439518

&#x20;12 highlights 1 review Local copy

Illustrative Bookshelf library card.

The card could contain:

- Bibliographic metadata and external identifiers.
- Optional cover image URL.
- Reading status: want to read, reading, completed, abandoned.
- Optional rating and reading dates.
- References to the reader's review.
- Optional public acquisition or publisher link.

Reuse the existing Bookshelf library card event format, extending it to accommodate external identifiers instead of requiring a Nostr publication address.

If the current format cannot accommodate that distinction, an addressable reader-owned event would be appropriate. Its `d` tag should identify the reader's library entry, rather than a particular file hash.

**The library card must not contain the EPUB, its extracted chapters or its local filesystem path.**

Publishing the card also must not imply that the book is available for download.

## **6. Reviews**

Reviews should work uniformly across imported and Nostr-native books.

For external publications with ISBNs, NIP-22 already provides a mechanism for discussions scoped to external identifiers.&#x20;

[image](https://www.google.com/s2/favicons?domain=https://github.com\&sz=32)

GitHub



An example of a short review:

```json
{
  "kind": 1111,
  "content": "An exceptionally precise study of social conventions and self-deception.",
  "tags": [
    ["I", "isbn:9780141439518"],
    ["K", "isbn"],
    ["i", "isbn:9780141439518"],
    ["k", "isbn"],
    ["t", "book-review"]
  ]
}
```

The `book-review` classification is a proposed Bookshelf convention, not a standardized NIP-22 review field.

For reviews that are longer literary essays, Bookshelf could additionally support publishing kind `30023` long-form articles with the corresponding external identifiers.

That would make these reviews available to Decent Newsroom as ordinary literary content — potentially collected into literary magazines or review publications.

Bookshelf could display reviews from other readers of the same edition without either reader possessing the same physical EPUB file.

## **7. Highlights and annotations**

NIP-84 explicitly accommodates highlights from non-Nostr publications through NIP-73 external identifiers. There is no need to invent a separate highlight kind for EPUBs.&#x20;

[image](https://www.google.com/s2/favicons?domain=https://github.com\&sz=32)

GitHub



### **Reader interaction**

CHAPTER XI

**Highlight**

Save privately on the device.

**Annotate**

Attach a personal note to the passage.

**Publish**

Sign and distribute a NIP-84 highlight.

Private highlighting should not require signing a Nostr event. Publishing is a separate, deliberate action.

### **Highlight anchoring**

Page numbers are unsuitable for reflowable EPUBs. Changing font size, margins or screen orientation changes pagination.

Readium provides serializable `Locator` objects that can identify locations within publications and retain surrounding textual context.&#x20;

[image](https://www.google.com/s2/favicons?domain=https://readium.org\&sz=32)

Readium Kotlin+1



Store the complete locator locally:

```json
{
  "href": "Text/chapter11.xhtml",
  "type": "application/xhtml+xml",
  "locations": {
    "progression": 0.42
  },
  "text": {
    "before": "...",
    "highlight": "I declare after all there is no enjoyment like reading!",
    "after": "..."
  }
}
```

Where available, retain more precise selectors or DOM ranges from the rendering engine.

When restoring a highlight, use the following order:

1. Exact resource and structural locator.
2. Quoted text with surrounding context.
3. Text search within the identified chapter.
4. Full-publication text search.
5. Display as an unanchored quotation if no unambiguous match exists.

This provides a foundation for eventually displaying other readers' public highlights inside one's own copy of a book, even when the EPUB files are not identical.

### **Published highlight**

```json
{
  "kind": 9802,
  "content": "I declare after all there is no enjoyment like reading!",
  "tags": [
    ["i", "isbn:9780141439518"],
    ["k", "isbn"],
    ["title", "Pride and Prejudice"],
    ["author", "Jane Austen"],
    ["chapter", "Chapter XI"]
  ]
}
```

The bibliographic and chapter tags are proposed extensions. The highlight itself and its external source reference follow NIP-84.

An optional serialized locator could also be published, but the quotation should remain useful independently of it.

For books without recognized identifiers, use a bibliographic `r` reference and optionally reference the reader's library card.

## **8. Internal Bookshelf architecture**

Rather than implementing EPUB support as an isolated feature, I would introduce a shared publication abstraction.

```kotlin
interface PublicationSource {
    val identity: PublicationIdentity
    val metadata: PublicationMetadata
    val capabilities: Set<PublicationCapability>
}
```

```kotlin
enum class PublicationCapability {
    READ,
    LISTEN,
    SEARCH,
    HIGHLIGHT,
    ANNOTATE
}
```

Implementations would include:

| Source                       | Content access        | Presentation                  |
| ---------------------------- | --------------------- | ----------------------------- |
| `NostrPublicationSource`     | Nostr events          | Existing reader               |
| `EpubPublicationSource`      | Local EPUB            | Readium                       |
| `EncryptedPublicationSource` | Authorized decryption | Existing or compatible reader |
| `LibrivoxPublicationSource`  | Remote audio          | Audio player                  |
| `LocalAudiobookSource`       | Imported audio        | Audio player                  |

All these implementations feed into the same library, review, annotation and social systems.

\#chatgpt-mermaid-\_r_5nc\_{font-family:-apple-system-body,ui-sans-serif,-apple-system,system-ui,"Segoe UI",Helvetica,"Apple Color Emoji",Arial,sans-serif,"Segoe UI Emoji","Segoe UI Symbol";font-size:16px;fill:rgb(237, 237, 237);}@keyframes edge-animation-frame{from{stroke-dashoffset:0;}}@keyframes dash{to{stroke-dashoffset:0;}}#chatgpt-mermaid-\_r_5nc\_ .edge-animation-slow{stroke-dasharray:9,5!important;stroke-dashoffset:900;animation:dash 50s linear infinite;stroke-linecap:round;}#chatgpt-mermaid-\_r_5nc\_ .edge-animation-fast{stroke-dasharray:9,5!important;stroke-dashoffset:900;animation:dash 20s linear infinite;stroke-linecap:round;}#chatgpt-mermaid-\_r_5nc\_ .error-icon{fill:rgb(48, 48, 48);}#chatgpt-mermaid-\_r_5nc\_ .error-text{fill:rgb(237, 237, 237);stroke:rgb(237, 237, 237);}#chatgpt-mermaid-\_r_5nc\_ .edge-thickness-normal{stroke-width:1px;}#chatgpt-mermaid-\_r_5nc\_ .edge-thickness-thick{stroke-width:3.5px;}#chatgpt-mermaid-\_r_5nc\_ .edge-pattern-solid{stroke-dasharray:0;}#chatgpt-mermaid-\_r_5nc\_ .edge-thickness-invisible{stroke-width:0;fill:none;}#chatgpt-mermaid-\_r_5nc\_ .edge-pattern-dashed{stroke-dasharray:3;}#chatgpt-mermaid-\_r_5nc\_ .edge-pattern-dotted{stroke-dasharray:2;}#chatgpt-mermaid-\_r_5nc\_ .marker{fill:rgb(175, 175, 175);stroke:rgb(175, 175, 175);}#chatgpt-mermaid-\_r_5nc\_ .marker.cross{stroke:rgb(175, 175, 175);}#chatgpt-mermaid-\_r_5nc\_ svg{font-family:-apple-system-body,ui-sans-serif,-apple-system,system-ui,"Segoe UI",Helvetica,"Apple Color Emoji",Arial,sans-serif,"Segoe UI Emoji","Segoe UI Symbol";font-size:16px;}#chatgpt-mermaid-\_r_5nc\_ p{margin:0;}#chatgpt-mermaid-\_r_5nc\_ .label{font-family:-apple-system-body,ui-sans-serif,-apple-system,system-ui,"Segoe UI",Helvetica,"Apple Color Emoji",Arial,sans-serif,"Segoe UI Emoji","Segoe UI Symbol";color:rgb(237, 237, 237);}#chatgpt-mermaid-\_r_5nc\_ .cluster-label text{fill:rgb(237, 237, 237);}#chatgpt-mermaid-\_r_5nc\_ .cluster-label span{color:rgb(237, 237, 237);}#chatgpt-mermaid-\_r_5nc\_ .cluster-label span p{background-color:transparent;}#chatgpt-mermaid-\_r_5nc\_ .label text,#chatgpt-mermaid-\_r_5nc\_ span{fill:rgb(237, 237, 237);color:rgb(237, 237, 237);}#chatgpt-mermaid-\_r_5nc\_ .node rect,#chatgpt-mermaid-\_r_5nc\_ .node circle,#chatgpt-mermaid-\_r_5nc\_ .node ellipse,#chatgpt-mermaid-\_r_5nc\_ .node polygon,#chatgpt-mermaid-\_r_5nc\_ .node path{fill:rgb(9, 23, 44);stroke:rgb(31, 78, 148);stroke-width:1px;}#chatgpt-mermaid-\_r_5nc\_ .rough-node .label text,#chatgpt-mermaid-\_r_5nc\_ .node .label text,#chatgpt-mermaid-\_r_5nc\_ .image-shape .label,#chatgpt-mermaid-\_r_5nc\_ .icon-shape .label{text-anchor:middle;}#chatgpt-mermaid-\_r_5nc\_ .node .katex path{fill:#000;stroke:#000;stroke-width:1px;}#chatgpt-mermaid-\_r_5nc\_ .rough-node .label,#chatgpt-mermaid-\_r_5nc\_ .node .label,#chatgpt-mermaid-\_r_5nc\_ .image-shape .label,#chatgpt-mermaid-\_r_5nc\_ .icon-shape .label{text-align:center;}#chatgpt-mermaid-\_r_5nc\_ .node.clickable{cursor:pointer;}#chatgpt-mermaid-\_r_5nc\_ .root .anchor path{fill:rgb(175, 175, 175)!important;stroke-width:0;stroke:rgb(175, 175, 175);}#chatgpt-mermaid-\_r_5nc\_ .arrowheadPath{fill:rgb(175, 175, 175);}#chatgpt-mermaid-\_r_5nc\_ .edgePath .path{stroke:rgb(175, 175, 175);stroke-width:1px;}#chatgpt-mermaid-\_r_5nc\_ .flowchart-link{stroke:rgb(175, 175, 175);fill:none;}#chatgpt-mermaid-\_r_5nc\_ .edgeLabel{background-color:rgb(0, 0, 0);text-align:center;}#chatgpt-mermaid-\_r_5nc\_ .edgeLabel p{background-color:rgb(0, 0, 0);}#chatgpt-mermaid-\_r_5nc\_ .edgeLabel rect{opacity:0.5;background-color:rgb(0, 0, 0);fill:rgb(0, 0, 0);}#chatgpt-mermaid-\_r_5nc\_ .labelBkg{background-color:rgba(0, 0, 0, 0.5);}#chatgpt-mermaid-\_r_5nc\_ .cluster rect{fill:rgb(48, 48, 48);stroke:rgba(255, 255, 255, 0.15);stroke-width:1px;}#chatgpt-mermaid-\_r_5nc\_ .cluster text{fill:rgb(237, 237, 237);}#chatgpt-mermaid-\_r_5nc\_ .cluster span{color:rgb(237, 237, 237);}#chatgpt-mermaid-\_r_5nc\_ div.mermaidTooltip{position:absolute;text-align:center;max-width:200px;padding:2px;font-family:-apple-system-body,ui-sans-serif,-apple-system,system-ui,"Segoe UI",Helvetica,"Apple Color Emoji",Arial,sans-serif,"Segoe UI Emoji","Segoe UI Symbol";font-size:12px;background:rgb(48, 48, 48);border:1px solid rgba(255, 255, 255, 0.15);border-radius:2px;pointer-events:none;z-index:100;}#chatgpt-mermaid-\_r_5nc\_ .flowchartTitleText{text-anchor:middle;font-size:18px;fill:rgb(237, 237, 237);}#chatgpt-mermaid-\_r_5nc\_ rect.text{fill:none;stroke-width:0;}#chatgpt-mermaid-\_r_5nc\_ .icon-shape,#chatgpt-mermaid-\_r_5nc\_ .image-shape{background-color:rgb(0, 0, 0);text-align:center;}#chatgpt-mermaid-\_r_5nc\_ .icon-shape p,#chatgpt-mermaid-\_r_5nc\_ .image-shape p{background-color:rgb(0, 0, 0);padding:2px;}#chatgpt-mermaid-\_r_5nc\_ .icon-shape .label rect,#chatgpt-mermaid-\_r_5nc\_ .image-shape .label rect{opacity:0.5;background-color:rgb(0, 0, 0);fill:rgb(0, 0, 0);}#chatgpt-mermaid-\_r_5nc\_ .label-icon{display:inline-block;height:1em;overflow:visible;vertical-align:-0.125em;}#chatgpt-mermaid-\_r_5nc\_ .node .label-icon path{fill:currentColor;stroke:revert;stroke-width:revert;}#chatgpt-mermaid-\_r_5nc\_ .node .neo-node{stroke:rgb(31, 78, 148);}#chatgpt-mermaid-\_r_5nc\_ [data-look="neo"].node rect,#chatgpt-mermaid-\_r_5nc\_ [data-look="neo"].cluster rect,#chatgpt-mermaid-\_r_5nc\_ [data-look="neo"].node polygon{stroke:url(#chatgpt-mermaid-\_r_5nc\_-gradient);filter:drop-shadow( 1px 2px 2px rgba(185,185,185,1));}#chatgpt-mermaid-\_r_5nc\_ [data-look="neo"].swimlane.cluster rect{filter:none;}#chatgpt-mermaid-\_r_5nc\_ [data-look="neo"].node path{stroke:url(#chatgpt-mermaid-\_r_5nc\_-gradient);stroke-width:1px;}#chatgpt-mermaid-\_r_5nc\_ [data-look="neo"].node .outer-path{filter:drop-shadow( 1px 2px 2px rgba(185,185,185,1));}#chatgpt-mermaid-\_r_5nc\_ [data-look="neo"].node .neo-line path{stroke:rgb(31, 78, 148);filter:none;}#chatgpt-mermaid-\_r_5nc\_ [data-look="neo"].node circle{stroke:url(#chatgpt-mermaid-\_r_5nc\_-gradient);filter:drop-shadow( 1px 2px 2px rgba(185,185,185,1));}#chatgpt-mermaid-\_r_5nc\_ [data-look="neo"].node circle .state-start{fill:#000000;}#chatgpt-mermaid-\_r_5nc\_ [data-look="neo"].icon-shape .icon{fill:url(#chatgpt-mermaid-\_r_5nc\_-gradient);filter:drop-shadow( 1px 2px 2px rgba(185,185,185,1));}#chatgpt-mermaid-\_r_5nc\_ [data-look="neo"].icon-shape .icon-neo path{stroke:url(#chatgpt-mermaid-\_r_5nc\_-gradient);filter:drop-shadow( 1px 2px 2px rgba(185,185,185,1));}#chatgpt-mermaid-\_r_5nc\_ .node text{font-size:14px;font-weight:600;letter-spacing:normal;fill:rgb(153, 206, 255);}#chatgpt-mermaid-\_r_5nc\_ .edgeLabels text{font-size:13px;font-weight:600;letter-spacing:-0.08px;fill:rgb(153, 206, 255);}#chatgpt-mermaid-\_r_5nc\_ .node tspan[font-weight="normal"],#chatgpt-mermaid-\_r_5nc\_ .edgeLabels tspan[font-weight="normal"]{font-weight:600;}#chatgpt-mermaid-\_r_5nc\_ .edgeLabel .label rect{opacity:1;rx:13px;ry:13px;fill:rgb(0, 14, 26);stroke:rgb(26, 62, 95);stroke-width:1px;}#chatgpt-mermaid-\_r_5nc\_ .node rect,#chatgpt-mermaid-\_r_5nc\_ .node circle,#chatgpt-mermaid-\_r_5nc\_ .node ellipse,#chatgpt-mermaid-\_r_5nc\_ .node polygon,#chatgpt-mermaid-\_r_5nc\_ .node path{fill:rgb(0, 40, 77);stroke:rgba(255, 255, 255, 0.1);stroke-width:1px;}#chatgpt-mermaid-\_r_5nc\_ .node rect{rx:16px;ry:16px;}#chatgpt-mermaid-\_r_5nc\_ .mermaid-decision .label-container{fill:rgb(0, 14, 26);stroke:rgb(26, 62, 95);stroke-dasharray:2,2;}#chatgpt-mermaid-\_r_5nc\_ .edgePaths .flowchart-link{stroke:rgb(175, 175, 175);stroke-width:1px;stroke-linecap:round;stroke-linejoin:round;}#chatgpt-mermaid-\_r_5nc\_ .marker{fill:rgb(175, 175, 175);stroke:rgb(175, 175, 175);}#chatgpt-mermaid-\_r_5nc\_ :root{--mermaid-font-family:-apple-system-body,ui-sans-serif,-apple-system,system-ui,"Segoe UI",Helvetica,"Apple Color Emoji",Arial,sans-serif,"Segoe UI Emoji","Segoe UI Symbol";}Nostr bookPublication abstractionLocal EPUBEncrypted bookAudiobookUnified libraryCapability-specific readerSocial layerExisting readerReadiumAudio playerLibrary cardsReviewsHighlights

This also prepares Bookshelf for the Libation import and narration features without requiring those features to share a rendering engine.

## **9. Local persistence**

Assuming Room or an equivalent local database, I would introduce or extend the following entities.

| Entity                  | Responsibility                                     |
| ----------------------- | -------------------------------------------------- |
| `Publication`           | Common bibliographic metadata                      |
| `PublicationIdentifier` | ISBN, Nostr address, external identifiers          |
| `LocalAsset`            | File location, MIME type, checksum, size           |
| `LibraryEntry`          | Reading status and personal metadata               |
| `ReadingState`          | Last locator, progress, reader preferences         |
| `Annotation`            | Highlight, locator, note and color                 |
| `Review`                | Local review draft                                 |
| `PublishedEvent`        | Association between local objects and Nostr events |

Keep `LocalAsset` distinct from `Publication`. This allows multiple representations of the same publication to coexist.

Deleting an EPUB should not necessarily delete its library card, reviews or highlights. A user may remove the book from their device but retain their reading history.

Conversely, a user should be able to receive someone else's library card without having access to the actual book.

## **10. Unified user interface**

I would not create a separate EPUB library tab.

# **My library**

All books

ReadingCompletedDownloaded

Persuasion

EPUB

The Time Machine

Nostr

Middlemarch

Audiobook

The Secret Garden

EPUB

The Republic

Nostr

Jane Eyre

EPUB

Conceptual unified library. The source format is secondary metadata rather than a separate collection.

The book detail screen should be shared across all formats:

| Section            | Contents                                           |
| ------------------ | -------------------------------------------------- |
| Publication        | Cover, title, author, edition                      |
| Primary action     | Read, listen, acquire or request access            |
| Reading activity   | Progress, dates, status                            |
| Notebook           | Highlights and annotations                         |
| Community          | Public reviews and highlights                      |
| Sharing            | Publish or update library card                     |
| Source information | Local file, Nostr publication or external provider |

The only substantial visual difference should be what happens when the user presses **Read**.

## **11. Privacy, security and copyright**

EPUB files are ZIP archives containing web documents and associated resources. Treat imported files as untrusted content.

The import and rendering infrastructure should enforce:

- Archive size and decompression limits, including protection against ZIP bombs and path traversal.
- No execution of arbitrary publisher-supplied JavaScript in the MVP.
- No unrestricted access to Android files, application interfaces or Nostr signing functionality.
- Remote resources blocked by default to prevent tracking.
- DRM-protected publications detected and reported when unsupported.
- Explicit consent before publishing metadata, quotations or cover images.

The last point matters because imported commercial EPUBs may contain copyrighted cover art, illustrations and text. Uploading an extracted cover to a Blossom server, for example, is a separate act of distribution. Local cover rendering requires no such upload.

Neither Decent Newsroom nor a relay should receive the original EPUB as part of this implementation.

## **12. Implementation phases**

### **01**

**EPUB reader foundation**

Readium integration, Android file picker, local assets, metadata, covers, navigation and reading position.

Users can import and read EPUBs entirely offline.

### **02**

**Publication abstraction**

Unify local and Nostr publication models, external identifiers and library persistence.

Imported books become first-class library entries.

### **03**

**Social integration**

Extend library cards, reviews, ISBN-scoped queries and existing signing workflows.

Users can participate socially without publishing the book.

### **04**

**Highlights and notebook**

Text selection, persistent locators, decorations, annotation management and NIP-84 publishing.

Private and public highlights work end to end.

### **05**

**Community interoperability**

Discover other readers' highlights and reviews, match quotations, associate editions manually.

Different copies of a book can participate in a shared literary discussion.

### **MVP scope**

| Feature                               | MVP                 |
| ------------------------------------- | ------------------- |
| DRM-free EPUB 2/3 imports             | Yes                 |
| Reflowable and fixed-layout rendering | Yes                 |
| Publisher styles and embedded fonts   | Yes                 |
| Offline reading                       | Yes                 |
| Unified library                       | Yes                 |
| Reading position and bookmarks        | Yes                 |
| Private highlights                    | Yes                 |
| Nostr library cards                   | Yes                 |
| Nostr reviews                         | Yes                 |
| NIP-84 highlights                     | Yes                 |
| Cross-edition highlight matching      | Later               |
| Encrypted annotation synchronization  | Later               |
| EPUB media overlays                   | Later               |
| EPUB editing or conversion            | No                  |
| EPUB distribution                     | No                  |
| PDF and arbitrary document imports    | No                  |
| Commercial DRM integration            | Later, if warranted |

## **13. Testing requirements**

I would build a small EPUB regression corpus covering:

- Conventional novels.
- Poetry with deliberate line breaks and indentation.
- Illustrated children's books.
- Fixed-layout publications.
- Footnotes and internal hyperlinks.
- Tables, SVG and mathematical content.
- Embedded fonts and elaborate typography.
- Right-to-left and multilingual publications.
- Malformed archives and unsupported DRM.

Particularly important is verifying that highlights survive changes in font size, reading mode, application restarts and screen orientation.

Readium's format support is a strong starting point, but it does not guarantee perfect rendering of every EPUB. Scripted content, advanced typography and unusual fixed-layout publications need individual testing.

## **14. Implications for the wider ecosystem**

This changes what Bookshelf is, in a useful way.

| Component       | Responsibility                                                  |
| --------------- | --------------------------------------------------------------- |
| Bookshelf       | Reading, listening, personal libraries and literary interaction |
| Decent Newsroom | Publication, distribution, literary reviews and editorial tools |
| Cordn           | Reader communities and private literary discussion              |
| Nostr           | Identity, discovery, social activity and interoperability       |
| EPUB            | Portable, independently distributed book format                 |

It also means that Bookshelf no longer depends on having a sufficiently large catalogue of Nostr-native books to be useful. Anyone with an existing EPUB collection can adopt it immediately, and their literary activity can gradually populate the Nostr ecosystem without duplicating copyrighted publications.

The same applies to locally imported audiobooks.

**Bookshelf would become a general-purpose book reader with a decentralized literary social layer, rather than merely a reader for decentralized publications.**

### **Outstanding implementation decisions**

I have not inspected the current Bookshelf codebase or its existing library card event schema, so the proposed interfaces and database entities are architectural rather than drop-in code. I would verify those before introducing any new event kinds.

My deliberate defaults are local-first storage, publisher-first rendering, manual edition association, explicit public sharing and no commercial DRM support in the initial release. None of the core functionality requires a new Decent Newsroom API or additional server infrastructure.