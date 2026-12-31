# **Bookshelf — Native book narration**

**Implementation roadmap | Continuous narration, reader synchronization and neural voice packs implemented in source, owner verification pending**

The [foundation decision](../decisions/0112-narration-foundation.md) covers Android system TTS for rendered chapters and native EPUB sections, including a sleep timer and mini-player. [ADR 0113](../decisions/0113-offline-neural-voices.md) adds downloadable Supertonic 3 and Kokoro packs, language selection and localized previews. [ADR 0114](../decisions/0114-individual-piper-voices.md) makes smaller individual Piper voices the default and retains both multilingual packs as options. All providers use the same Media3 player.

[ADR 0115](../decisions/0115-continuous-narration.md) implements Phases 2 and 3 in source. It covers bounded lookahead, chapter advancement, recovery, selected and visible passage starts, highlighting, Follow, Read here and manual resume from a device-local listening position. See its owner checks for verification. The original roadmap follows. Neural integration was brought forward for multilingual use. Physical device benchmarks, packaging and distribution review, persistent audio caching, automatic session recovery and encrypted publications remain open.

## **1. Objective**

Introduce natural-sounding, on-device text-to-speech narration as an extension of the existing Bookshelf reader.

Every supported textual publication should become listenable without requiring authors to produce audio recordings, publish additional Nostr events or use a third-party synthesis service.

Reading and synthesized narration are two modes of consuming the same textual publication. Prerecorded audiobooks remain a separate publication type.

### **Scope**

| Included                          | Excluded                        |
| --------------------------------- | ------------------------------- |
| Local neural TTS                  | Cloud synthesis                 |
| Downloadable voice packs          | External document imports       |
| Reading–narration synchronization | RSS and arbitrary URL imports   |
| Background playback               | Audiobook-to-text matching      |
| Progressive audio synthesis       | LibriVox–Gutenberg alignment    |
| Offline listening                 | New publishing protocols        |
| Local narration bookmarks         | Server-side audio generation    |
| Generated-audio caching           | Publishing generated audiobooks |

No changes to Decent Newsroom, Mercury or the Nostr publication format are required.

## **2. Existing infrastructure**

The implementation should build on the current [Bookshelf architecture](https://github.com/decent-newsroom/bookshelf-app/blob/main/docs/ARCHITECTURE.md?utm_source=chatgpt.com).

| Existing component        | Reuse                                    |
| ------------------------- | ---------------------------------------- |
| Publication resolver      | Chapter ordering and nested indexes      |
| AsciiDoc renderer         | Extraction of narratable text            |
| Structured Compose blocks | Passage highlighting and navigation      |
| Media3 playback service   | Playback, audio focus and media controls |
| Playback settings         | Speed and chapter auto-advance           |
| Offline reader snapshots  | Source text for offline synthesis        |
| Highlight anchors         | Precedent for semantic text positioning  |
| ReaderSettingsStore       | Extension for semantic bookmarks         |

The existing [precise reader progress plan](https://github.com/decent-newsroom/bookshelf-app/blob/main/docs/plans/precise-reader-progress.md?utm_source=chatgpt.com) already anticipates semantic text anchors. Narration provides a concrete reason to implement that outstanding work.

## **3. Architecture**

The narration subsystem should operate independently of the Compose reader lifecycle. Closing the reader, navigating elsewhere in Bookshelf or locking the device must not interrupt active narration.

There should be one primary media session, with recorded audiobook playback and generated narration represented as different playback sources.

### **Proposed package structure**

```plaintext
narration/
    NarrationEngine.kt
    NarrationCoordinator.kt
    NarrationSession.kt
    NarrationState.kt
    NarrationSegment.kt
    NarrationTextExtractor.kt
    NarrationSegmenter.kt

    engine/
        AndroidTtsEngine.kt
        SherpaOnnxEngine.kt

    model/
        VoicePack.kt
        VoicePackCatalog.kt
        VoicePackManager.kt

    cache/
        NarrationAudioCache.kt
        NarrationCacheKey.kt

    position/
        SemanticTextAnchor.kt
        TextAnchorResolver.kt

playback/
    ... existing infrastructure

ui/
    narration/
        NarrationControls.kt
        NarrationSettings.kt
        VoicePackScreen.kt
```

The package and class names are proposed rather than mandatory. Integrate with existing conventions wherever equivalent components already exist.

## **4. Narration engine abstraction**

The application must not depend directly on a particular synthesis model.

```kotlin
interface NarrationEngine {

    val id: String

    suspend fun initialize(
        voice: NarrationVoice
    )

    suspend fun synthesize(
        request: SynthesisRequest
    ): SynthesizedAudio

    suspend fun getAvailableVoices():
        List<NarrationVoice>

    suspend fun cancel()

    suspend fun release()
}
```

```kotlin
data class SynthesisRequest(
    val text: String,
    val voiceId: String,
    val language: String
)

data class SynthesizedAudio(
    val file: File,
    val durationMs: Long,
    val sampleRate: Int
)
```

### **4.1 Android TTS provider**

Implement Android's native TTS interface first to validate the complete narration pipeline without introducing neural inference dependencies.

Use `TextToSpeech.synthesizeToFile()` rather than `speak()`, allowing synthesized segments to be played through Media3. The file-based API is supported by Bookshelf's minimum Android SDK.&#x20;

[image](https://www.google.com/s2/favicons?domain=https://developer.android.com\&sz=32)

developer.android.com



This provider also serves as a lightweight fallback for languages or devices unsupported by the neural engine.

Only explicitly selected offline-capable voices should be offered. Third-party system TTS engines must not be assumed trustworthy merely because they advertise offline support.

### **4.2 Neural TTS provider**

The preferred initial implementation is **Kokoro through Sherpa-ONNX**.

Sherpa-ONNX already provides Android and Kotlin APIs, Kokoro configuration, native speech generation and audio file output. It avoids the need to implement phonemization and inference orchestration from scratch.&#x20;

[image](https://www.google.com/s2/favicons?domain=https://github.com\&sz=32)

GitHub+2



| Component          | Proposed technology         |
| ------------------ | --------------------------- |
| Model              | Kokoro-82M                  |
| Inference          | Sherpa-ONNX                 |
| Runtime            | ONNX Runtime                |
| Execution          | Local CPU initially         |
| Language           | English initially           |
| Audio output       | PCM WAV initially           |
| Model distribution | Optional downloadable packs |

Before committing to the dependency, benchmark inference on physical devices and audit the licenses of the complete distribution, including phonemization dependencies, native libraries and model assets.

Do not introduce custom GPU inference in the MVP.

## **5. Text extraction and segmentation**

### **5.1 Text extraction**

Use the existing structured chapter representation rather than sending raw AsciiDoc or HTML to the synthesis engine.

The extraction layer produces a sequence of narratable passages while retaining their correspondence to rendered text.

| Chapter element   | Narration behaviour             |
| ----------------- | ------------------------------- |
| Headings          | Read with appropriate pauses    |
| Paragraphs        | Read normally                   |
| Quotations        | Read including attribution      |
| Poetry            | Preserve line and stanza pauses |
| Lists             | Read sequentially               |
| Scene breaks      | Insert a pause                  |
| Images            | Read captions, if present       |
| Hyperlinks        | Read visible text               |
| Embedded audio    | Skip                            |
| Code blocks       | Skip initially                  |
| Tables            | Skip initially                  |
| Formatting markup | Never read                      |

Normalization must preserve a mapping to the original displayed-text offsets. This is necessary because spoken text may differ from displayed text, for example when expanding abbreviations or normalizing numbers.

### **5.2 Segmentation**

Do not synthesize entire chapters as single inference requests.

Split text into sentence-aware segments, preferably respecting paragraph boundaries.

```kotlin
data class NarrationSegment(
    val id: String,
    val chapterOccurrence: String,
    val chapterRevision: String,
    val sourceStart: Int,
    val sourceEnd: Int,
    val spokenText: String
)
```

Initial configuration:

| Parameter                 | Proposed default                 |
| ------------------------- | -------------------------------- |
| First segment             | One or two sentences             |
| Subsequent segments       | Approximately 150–500 characters |
| Target lookahead          | 30 seconds of generated audio    |
| Maximum lookahead         | 90 seconds                       |
| Concurrent synthesis jobs | One                              |
| Boundary                  | Sentence where possible          |

These are tunable starting values, not fixed protocol requirements.

The segmenter must handle unusually long sentences, dialogue, abbreviations, poetry and multilingual Unicode text without breaking source anchors.

## **6. Progressive audio generation**

Narration should begin as soon as the first segment is available. While that segment plays, the coordinator generates subsequent segments.

Conceptual synthesis and playback timeline. Generation runs ahead of consumption rather than blocking on an entire chapter.

The narration coordinator is responsible for:

- Maintaining a bounded generation queue.
- Appending completed audio segments to the Media3 playlist.
- Prefetching the next chapter through the existing chapter repository.
- Cancelling obsolete generation jobs after seeking or changing voices.
- Preventing stale asynchronous results from entering a replacement session.
- Pausing cleanly when synthesis cannot keep up.
- Releasing model resources when the narration session ends.

Media3 supports dynamic playlist modification, so completed segments can be appended without introducing a separate audio player.&#x20;

[image](https://www.google.com/s2/favicons?domain=https://developer.android.com\&sz=32)

developer.android.com+1



Internal audio-segment boundaries must not appear as individual audiobook chapters in system controls. Reaching the end of the currently generated buffer must not be mistaken for reaching the end of the publication.

### **Session states**

```plaintext
Idle
  → Initializing
  → Buffering
  → Playing
  ↔ Paused
  → Completed

Playing
  → Seeking
  → Buffering
  → Playing

Any active state
  → Error / Stopped
```

Keep a session generation identifier to invalidate obsolete synthesis operations.

## **7. Semantic reading position**

The existing physical chapter-and-pixel bookmark is insufficient for reliable reading–narration transitions.

Extend the planned semantic anchor infrastructure.

```kotlin
data class SemanticTextAnchor(
    val publicationAddress: String,
    val chapterOccurrence: String,
    val chapterRevision: String,
    val blockId: String?,
    val textOffset: Int,
    val contextBefore: String?,
    val contextAfter: String?
)
```

Offsets should follow the existing UTF-16 displayed-text anchor convention.

### **Position resolution**

When starting narration, resolve the leading visible text or explicitly selected paragraph into a semantic anchor.

When returning to reading, resolve the current narrated segment into the corresponding Compose reader position.

When a publication changes:

1. Resolve the original chapter occurrence.
2. Check the chapter revision.
3. Recover the position using contextual text matching.
4. Fall back to the existing physical bookmark or chapter start.

### **Position ownership**

While narration is active, playback owns the current listening position. Casual scrolling through the reader must not interrupt narration.

An explicit **Listen from here** action repositions the narration session.

When the user switches back to ordinary reading, the narrated position becomes the reader's resume position.

The MVP should provide paragraph- or segment-level precision. Exact word-level synchronization is not required.

Existing prerecorded audiobook bookmarks remain completely separate.

## **8. User interface**

Narration should be integrated into the existing reader rather than introduced as a new primary navigation destination.

CHAPTER I

Aa

# **Pride and Prejudice**

*It is a truth universally acknowledged, that a single man in possession of a good fortune, must be in want of a wife.*

However little known the feelings or views of such a man may be on his first entering a neighbourhood...

*“My dear Mr. Bennet,” said his lady to him one day, “have you heard that Netherfield Park is let at last?”*

**Narration**

English · Local voice

1.2×

Chapter 1 · Narrating current passage

Proposed expanded narration controls within the text reader.

### **Reader integration**

Add a **Listen** action to the existing reader menu. During narration, provide a collapsible bottom control strip with playback controls, speed, voice settings and a sleep timer.

Add **Listen from here** to the text-selection or paragraph interaction menu.

The active passage receives transient highlighting, visually distinct from saved literary highlights. Automatic scrolling follows narration unless the user manually browses elsewhere.

### **Global playback controls**

The existing playback infrastructure should support returning to an active narration session from elsewhere in the app.

Opening another book or audiobook must not replace the current session until the user explicitly initiates playback.

### **Settings**

Introduce a Narration section under Settings.

## **Narration**

**Narration engine**

Local neural voice

**Voice packs**

Manage installed voices

**Preferred language**

Use publication language

**Generated audio storage**

Manage local cache

Playback speed and chapter auto-advance should reuse existing playback settings where appropriate.

## **9. Voice pack management**

Neural models must not be bundled into the base APK.

Define a small, versioned catalogue of supported voice packs.

```kotlin
data class VoicePack(
    val id: String,
    val engineId: String,
    val version: String,
    val languages: List<String>,
    val downloadUrl: String,
    val sha256: String,
    val downloadSizeBytes: Long,
    val installedSizeBytes: Long,
    val license: String
)
```

The voice pack manager handles download, integrity verification, safe extraction, installation, deletion and version management.

Use an app-bundled catalogue with pinned checksums initially. This avoids introducing a Bookshelf-hosted catalogue API.

Downloads must be explicit, cancellable and recoverable. Validate archive paths, extracted sizes and required assets before activating a pack.

Users should be able to preview available voices using a short sample passage.

If no suitable voice exists for a publication's language, offer an appropriate installed fallback or display an unsupported-language notice.

## **10. Generated audio cache**

Generated narration is disposable derived data, not a publication asset.

Use a content-addressed cache with a deterministic key derived from a canonical serialization of:

```plaintext
engine identifier and version
model asset fingerprint
voice identifier
language
normalization version
normalized spoken text
synthesis parameters
audio format version
```

Identical synthesis inputs can reuse audio across sessions. Unchanged passages can also reuse audio following publication revisions.

Playback speed should normally be applied through Media3 rather than through synthesis. Changing listening speed then requires no regeneration.

### **Storage policy**

| Data                    | Policy                              |
| ----------------------- | ----------------------------------- |
| Voice models            | Persistent until explicitly removed |
| Generated audio         | Bounded LRU cache                   |
| Current playback buffer | Protected against eviction          |
| Narration bookmarks     | Persistent metadata                 |
| Partial synthesis files | Temporary, cleaned after failure    |

Proposed default audio cache budget: 256 MiB.

At 24 kHz, mono, 16-bit PCM, one hour of narration occupies approximately 165 MiB. A bounded WAV cache is sufficient for initial implementation; compressed caching can be introduced later if warranted.

The cache must remain independently clearable from text downloads and prerecorded audiobook downloads.

## **11. Performance requirements**

The principal technical constraint is synthesis throughput relative to playback speed.

Define the real-time factor:

\\[ \mathrm{RTF} = \frac{t\_{\mathrm{synthesis}}} {t\_{\mathrm{generated\ audio}}} \\]

An RTF below 1 means audio is generated faster than it is consumed at normal playback speed.

### **Continuous playback feasibility**

Real-time factor

**0.35**

Playback speed

**1.25×**

Audio produced per second

# **2.86 s**

Effective real-time factor

# **0.44**

Synthesis capacity relative to consumption

Synthesis keeps ahead of playback

Theoretical steady-state model, excluding initialization, I/O and thermal throttling.

Provisional performance targets:

| Metric                  | Target                                |
| ----------------------- | ------------------------------------- |
| Real-time factor        | Below 0.5 on the reference device     |
| Warm playback startup   | Below 2 seconds                       |
| Cold playback startup   | Below 5 seconds                       |
| Uninterrupted listening | At least 60 minutes in device testing |
| UI responsiveness       | No inference on the main thread       |
| Memory consumption      | Bounded across chapter transitions    |
| Battery consumption     | Measured during screen-off listening  |

These are acceptance targets, not measured Kokoro performance.

Benchmark on a representative Pixel running GrapheneOS, including without Google Play services.

## **12. Privacy and encrypted publications**

Narration must preserve Bookshelf's existing privacy and sovereignty principles.

The subsystem does not publish generated audio, voice preferences, text positions or narration activity to Nostr. It must not introduce new automatic reading-progress publication behaviour.

For the future encrypted publication implementation:

- Decrypt text locally before synthesis.
- Permit only trusted in-process offline synthesis.
- Never send decrypted text to external system TTS engines.
- Disable persistent generated-audio caching initially.
- Protect temporary audio and plaintext using the encrypted publication's local security policy.
- Remove temporary plaintext on session termination and recover abandoned temporary files after crashes.
- Exclude private narration data from backups and diagnostic logs.

Encrypted publication support should be implemented when the underlying encrypted reader becomes available, not as a prerequisite for ordinary narration.

## **13. Implementation phases**

**0**

**Technical feasibility spike**

Run Kokoro through Sherpa-ONNX on a physical Android device. Validate model loading, native dependencies, synthesis throughput, memory, licensing and APK overhead.

Exit criterion: a viable offline neural engine is identified.

**1**

**Narration foundation**

Detailed ticket breakdown: [Phase 1 — Narration foundation](native-book-narration-phase-1.md).


Implement the engine interface, Android TTS adapter, text extractor, segmenter and basic reader Listen action. Feed generated audio into the existing Media3 service.

Exit criterion: a complete text chapter can be narrated with the screen locked.

**2**

**Progressive playback**

Implement synthesis lookahead, dynamic playlists, chapter advancement, cancellation, buffering, error recovery and playback-source arbitration.

Exit criterion: continuous narration across multiple chapters without UI involvement.

**3**

**Semantic synchronization**

Extend reader bookmarks, implement source-range mapping, active-passage highlighting, Listen from here and return-to-reading behaviour.

Exit criterion: reading and narration can be interchanged without losing the current passage.

**4**

**Neural voice integration**

Integrate the validated neural engine, downloadable model packs, voice selection, language handling and voice previews.

Exit criterion: natural-sounding narration operates in airplane mode.

**5**

**Persistence and production readiness**

Implement the generated-audio cache, storage management, sleep timer, process-restart recovery, performance tuning and regression testing.

Exit criterion: the complete narration feature is release-ready.

**6**

**Encrypted publication compatibility**

Integrate narration with locally decrypted publications and their associated storage and access policies.

Deferred until encrypted publication support exists.

## **14. Acceptance checklist**

## **Release acceptance**

0 / 27

Reader integration

Start narration from the current reading position

Start from an explicitly selected paragraph

Highlight the active narrated passage

Return to reading at the narrated position

Restore position after changing typography

Recover safely after a publication revision

Playback

Continue with the screen locked

Continue when navigating outside the reader

Handle headset controls and audio focus

Advance across chapter and nested index boundaries

Change playback speed without regeneration

Switch between audiobook and narration sessions

Recover from synthesis buffer exhaustion

Stop correctly when the sleep timer expires

Offline operation

Install and verify a neural voice pack

Narrate downloaded text in airplane mode

Resume after application restart

Handle missing chapter content gracefully

Clear generated audio independently

Operate without Google Play services

Robustness and privacy

Cancel obsolete synthesis after seeking

Enforce cache and model storage limits

Reject corrupted model archives

Handle unsupported languages and engine failures

Avoid unrequested external transmission of text

Preserve existing audiobook behaviour

Preserve existing Nostr publication behaviour

## **15. Repository documentation**

Proposed additions and updates:

```plaintext
docs/
    plans/
        native-book-narration.md
    decisions/
        XXXX-local-narration-engine.md
        XXXX-semantic-reader-anchors.md
        XXXX-narration-playback-source.md
    ARCHITECTURE.md
    README.md

CHANGELOG.md
```

Follow the existing repository convention of recording architectural decisions separately from implementation status. Build execution and device verification remain owner-run, as specified in the project's development documentation.

## **16. Future extensions**

The engine abstraction permits subsequent improvements without modifying the publication architecture:

- Additional languages and smaller neural models.
- Improved literary prosody.
- Word-level highlighting.
- Pronunciation dictionaries.
- Optional generation of complete offline narration.
- Author-suggested pronunciation and narration preferences.

Explicit Gutenberg–LibriVox associations and prerecorded audio alignment would constitute a separate future feature, not an extension required by this implementation.

**Architectural invariant:** Narration is a local presentation capability of a textual publication, analogous to rendering it with a particular font. It is not a new publication format, catalogue, distribution mechanism or backend service.

