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

Readium provides the publication model, parser and navigator. Bookshelf remains responsible for the application interface, storage and annotation management.


### **Faithful rendering**

I would make the publisher's design the default, rather than automatically applying Bookshelf's typography.

Expose two reading modes:

**Original edition**

Publisher typography, spacing, ornamentation and layout.

**Personal reading mode**

User-selected fonts, margins, line heights and colors.

Readium supports toggling publisher styles and overriding reading preferences for reflowable publications. Fixed-layout books necessarily have fewer customization options.


This is particularly valuable for poetry, illustrated editions, textbooks and visually elaborate publications.

## **3. Import pipeline**

The import process should be entirely device-local and available even to users who are not logged into Nostr.

Support Android's system file picker, opening EPUB attachments from other applications, and importing multiple files at once.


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

NIP-73 already supports ISBN identifiers. Bookshelf can reference an external book directly, without requiring anyone to publish the book to Nostr first.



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

For external publications with ISBNs, NIP-22 already provides a mechanism for discussions scoped to external identifiers.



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

NIP-84 explicitly accommodates highlights from non-Nostr publications through NIP-73 external identifiers. There is no need to invent a separate highlight kind for EPUBs.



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

Readium provides serializable `Locator` objects that can identify locations within publications and retain surrounding textual context.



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