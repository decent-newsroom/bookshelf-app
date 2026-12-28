Libation is a particularly good candidate for integration into Bookshelf because it already handles the difficult part of retrieving Audible audiobooks and produces standard audio files with rich metadata and chapter information.

**I would integrate Libation as a private audiobook library source, rather than integrate Audible itself.** Bookshelf would not need Audible credentials, DRM handling or any dependency on Amazon's API.

There are three viable levels of integration:

- Local audiobook imports directly into the Android app.
- Remote library access through a self-hosted audiobook server.
- A dedicated Libation-to-Bookshelf bridge with private Nostr catalogue synchronization.

The first would provide the foundation for the other two.

## **1. What Libation already provides**

According to the [Libation documentation](https://getlibation.com/docs/?utm_source=chatgpt.com), the following functionality is available:

| Feature                    | Relevance to Bookshelf                 |
| -------------------------- | -------------------------------------- |
| M4B audio files            | Native audiobook playback              |
| MP3 output                 | Alternative audio format               |
| CUE files                  | Chapter boundaries                     |
| Embedded chapter markers   | Chapter navigation                     |
| Embedded cover art         | Bookshelf covers                       |
| Author metadata            | Library organization                   |
| Narrator metadata          | Audiobook edition identification       |
| ASIN                       | Stable external identifier             |
| JSON library export        | Bulk metadata import                   |
| CSV and Excel export       | Alternative catalogue import           |
| Custom naming templates    | Predictable file discovery             |
| CLI                        | Automated library management           |
| Audiobookshelf integration | Existing remote library infrastructure |

Libation also corrects audiobook metadata using information retrieved from Audible, including narrator names, genres, chapter markers and cover art. This means Bookshelf would have relatively little metadata processing to do.&#x20;

[image](https://www.google.com/s2/favicons?domain=https://getlibation.com\&sz=32)

Libation+3



## **2. Local import — no server required**

The simplest implementation requires no changes to Libation and no additional infrastructure.

The user transfers their Libation Books directory to their Android device and selects it from within Bookshelf.

**Libation**

Desktop audiobook library

Books directory

📁 Author / Book [ASIN]/\
&#x20;     ├── Book.m4b\
&#x20;     ├── Book.cue\
&#x20;     └── Cover.jpg

**Bookshelf importer**

File discovery, metadata and chapter extraction

**Personal library**

Offline playback, bookmarks and listening progress

On Android, this would use the Storage Access Framework (`ACTION_OPEN_DOCUMENT_TREE`), with persistent URI permissions. Bookshelf could reference the existing files rather than duplicate potentially gigabytes of audio.

The importer would:

1. Recursively discover M4B and MP3 files.
2. Group files into audiobook editions.
3. Extract embedded metadata and cover art.
4. Extract chapter markers, using CUE files as a fallback.
5. Associate ASINs where available.
6. Create local audiobook records.
7. Make the imported titles available in the normal Bookshelf library.

Libation relies on ASINs in file or directory names to identify its own output. Bookshelf could reuse this convention.&#x20;

[image](https://www.google.com/s2/favicons?domain=https://getlibation.com\&sz=32)

Libation+1



This implementation would also incidentally enable imports from other audiobook sources without introducing any general-purpose document import functionality.

## **3. Remote import — Audiobookshelf integration**

This is arguably the most interesting discovery in the current Libation documentation.

**Libation already supports automatically uploading audiobooks to Audiobookshelf servers**, including previously downloaded books. It sends audio files, available cover images and bibliographic metadata.&#x20;

[image](https://www.google.com/s2/favicons?domain=https://getlibation.com\&sz=32)

Libation



Bookshelf could simply implement an Audiobookshelf client adapter.

**Libation**

Desktop or automated CLI

Automatic upload

**Self-hosted Audiobookshelf**

Audio storage · catalogue · metadata · streaming

Authenticated API

**Bookshelf Android**

Browse · stream · download · listen

No Decent Newsroom dependency

The user would configure their personal server in Bookshelf using a server URL and API credentials.

Bookshelf would then support browsing the remote collection, streaming audio, fetching chapter information, downloading for offline playback and optionally synchronizing listening progress.

The [Audiobookshelf API reference](https://api.audiobookshelf.org/?utm_source=chatgpt.com) provides a starting point, although it explicitly warns that its documentation is no longer maintained. The implementation would therefore need to be verified against a current server version.

This would give Bookshelf access to an established self-hosted audiobook ecosystem without having to build or maintain the associated backend.

## **4. Unify the audiobook architecture**

Given the existing LibriVox integration and the planned narration functionality, I would introduce a generic audiobook source abstraction rather than implement separate players for each source.

```kotlin
interface AudiobookSource {
    suspend fun getLibrary(): List<Audiobook>
    suspend fun getBook(id: String): Audiobook
    suspend fun getTracks(id: String): List<AudioTrack>
    suspend fun getChapters(id: String): List<Chapter>
}
```

The implementations could be:

| Source adapter             | Content source                   | Discovery                    |
| -------------------------- | -------------------------------- | ---------------------------- |
| `NostrAudiobookSource`     | LibriVox, independent publishers | Nostr events                 |
| `LocalAudiobookSource`     | Libation and personal files      | Android storage              |
| `AudiobookshelfSource`     | Self-hosted collections          | Authenticated API            |
| `NarrationSource`          | Generated narration              | Local or configured service  |
| `EncryptedAudiobookSource` | Commercial publications          | Private publication manifest |

All five would resolve into the same internal playback model.

The player should not care whether it is playing an HTTP stream from LibriVox, a local M4B file, an authenticated server resource or an encrypted publication.

This also preserves your earlier decision not to automatically match audiobooks with text editions.&#x20;

## **5. Private Nostr catalogue synchronization**

This is where Bookshelf could differentiate itself from conventional audiobook players.

I would keep three things separate:

| Layer                         | Storage                                           |
| ----------------------------- | ------------------------------------------------- |
| Audio files                   | User's device or personal server                  |
| Audiobook catalogue           | Local database, optionally encrypted Nostr events |
| Listening state and bookmarks | Local database, optionally encrypted Nostr events |

A commercial audiobook imported from Libation should not become a publicly distributed kind 30040 or 30041 event.

Instead, Bookshelf could optionally synchronize encrypted personal library records containing metadata such as:

```json
{
  "source": "libation",
  "externalId": "ASIN_PLACEHOLDER",
  "title": "Example Book",
  "authors": ["Author"],
  "narrators": ["Narrator"],
  "durationMs": 28800000,
  "format": "m4b",
  "sha256": "<file-hash>"
}
```

A private NIP-51 collection could reference these encrypted records, allowing another Bookshelf installation to reconstruct the personal catalogue and resolve audio availability locally or through a configured server.

The audio files themselves would never travel through Nostr or Decent Newsroom. This also keeps Bookshelf out of the business of redistributing copyrighted recordings.

## **6. Bookshelf user interface**

I would put this under an optional **Personal Library** feature.

**Library sources**

PUBLIC CATALOGUES

**Nostr publications**

Independent authors and publishers

**LibriVox**

Public domain audiobooks

PERSONAL LIBRARY

**Local audiobooks**

Import Libation, M4B and MP3 collections

**Audiobookshelf**

Connect your personal audiobook server

**Private library synchronization**

Encrypted catalogue and listening progress

Optional

Imported books would appear alongside Nostr and LibriVox publications, with discreet source indicators. There is no need to have a separate Libation section in the reading interface.

## **7. Implementation order**

| Phase | Scope                                        | Relative effort |
| ----- | -------------------------------------------- | --------------- |
| 1     | Unified audiobook domain model               | Medium          |
| 2     | M4B playback and chapter navigation          | Medium          |
| 3     | Local folder imports and metadata extraction | Low–medium      |
| 4     | Libation JSON export support                 | Low             |
| 5     | Audiobookshelf connector                     | Medium          |
| 6     | Private Nostr library synchronization        | Medium          |
| 7     | Dedicated Libation bridge, if needed         | Medium          |

For the Android implementation, one technical point needs particular attention: Media3 playback support does not necessarily mean all M4B chapter and narrator metadata will be exposed conveniently. I would test representative Libation files and implement a dedicated metadata parser where necessary.

I have verified the Libation documentation, but not tested its JSON export schema or inspected the current Bookshelf codebase for this proposal. The interfaces above are architectural suggestions rather than drop-in code.

## **8. Would I build a dedicated Libation integration?**

Not initially.

Between generic local audiobook imports and an Audiobookshelf connector, Bookshelf could cover both offline and self-hosted Libation users with no Libation-specific backend.

There would be:

- No Audible credentials handled by Bookshelf.
- No new storage infrastructure for Decent Newsroom.
- No mandatory server for the user.
- No need to modify or fork Libation.
- No need to introduce public Nostr events for private commercial recordings.

More importantly, this would evolve Bookshelf from a Nostr publication reader into a **unified personal literary library with Nostr-native discovery and optional sovereign synchronization**.

Nostr would remain a central capability without having to be the transport mechanism for every book a user owns.