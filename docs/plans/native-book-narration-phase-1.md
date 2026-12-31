# **Phase 1 — Narration foundation**

**Implementation status** — NAR-01 through NAR-09 are implemented in source under [ADR 0112](../decisions/0112-narration-foundation.md). Owner build, unit tests and device checks remain pending. The tickets below describe the original scope.

- Both text readers offer Listen for loaded chapter bodies or EPUB spine sections. The picker opens on [individual Piper voices](../decisions/0114-individual-piper-voices.md) and offers [multilingual packs](../decisions/0113-offline-neural-voices.md). Selecting Android searches installed offline voices and names the default engine. The reader controls include a sleep timer and the app has a mini-player.
- Playback uses a rolling Media3 window with a waiting local data source for the next passage. Only a completed private file can be opened. The transport remains paused if synthesis finishes after Pause.
- Added unit coverage for block projection, sentence and Unicode boundaries, voice selection, chapter targeting, storage limits and cleanup, stale callbacks, pause intent, lookahead and source replacement. The checklist below is reserved for owner verification.
- The [Phase 2 and 3 follow-up](../decisions/0115-continuous-narration.md) adds continuous playback, passage-level synchronization and local listening bookmarks. Reusable audio caching remains deferred.

The objective of this phase is to establish a complete, working path from a textual publication to spoken audio using Bookshelf's existing reader and playback service.

**At the end of Phase 1, a user should be able to open a book, press Listen, lock their phone and listen to the entire current chapter.**

The emphasis is on establishing the architecture, not on voice quality or playback optimization.

| Feature                        | Phase 1 |
| ------------------------------ | ------- |
| Android system TTS             | Yes     |
| Structured text extraction     | Yes     |
| Sentence-aware segmentation    | Yes     |
| Existing Media3 integration    | Yes     |
| Background narration           | Yes     |
| Basic playback controls        | Yes     |
| Local temporary audio files    | Yes     |
| Automatic chapter advancement  | Later   |
| Neural model integration       | Later   |
| Downloadable voice packs       | Later   |
| Synchronized text highlighting | Later   |
| Persistent semantic bookmarks  | Later   |
| Persistent audio cache         | Later   |

## **1. Component boundaries**

New

Existing

Extended

The implementation must use the existing `AppGraph` dependency ownership and avoid tying synthesis to `BookshelfViewModel` or a Compose screen's lifecycle. Otherwise, background narration would become unreliable as soon as the reader is closed.

## **2. Implementation tickets**

### **NAR-01 — Define narration domain models**

Create the core data structures independently of Android TTS and Media3.

Suggested location:

```plaintext
narration/
    NarrationEngine.kt
    NarrationVoice.kt
    NarrationSegment.kt
    NarrationRequest.kt
    NarrationState.kt
    SynthesizedAudio.kt
```

The engine interface should be sufficiently generic to accommodate Kokoro later.

```kotlin
interface NarrationEngine {

    suspend fun initialize()

    suspend fun availableVoices(): List<NarrationVoice>

    suspend fun synthesize(
        request: NarrationRequest
    ): SynthesizedAudio

    suspend fun cancel()

    suspend fun release()
}
```

```kotlin
data class NarrationSegment(
    val index: Int,
    val chapterOccurrence: String,
    val chapterRevision: String,
    val sourceStart: Int,
    val sourceEnd: Int,
    val spokenText: String
)
```

Retain source offsets from the beginning, even though synchronized highlighting will not be implemented in this phase.

**Acceptance:** The domain models have no dependency on Android TTS, Sherpa-ONNX or Compose.

### **NAR-02 — Implement Android TTS adapter**

Create `AndroidTtsEngine` implementing `NarrationEngine`.

Use Android's `TextToSpeech.synthesizeToFile()` API, which allows Bookshelf to handle the resulting audio through Media3 instead of letting the TTS engine control playback directly.

The API is asynchronous; use `UtteranceProgressListener` to bridge completion and error callbacks into Kotlin coroutines.&#x20;

[image](https://www.google.com/s2/favicons?domain=https://developer.android.com\&sz=32)

developer.android.com+1



Implementation requirements:

- Asynchronous engine initialization.
- Discovery of installed voices.
- Language and voice selection.
- Unique utterance identifiers.
- Coroutine-compatible synthesis.
- Cancellation and timeout handling.
- Temporary audio file output.
- Resource cleanup through `shutdown()`.

Add the TTS service discovery declaration to `AndroidManifest.xml`:

```xml
<queries>
    <intent>
        <action android:name="android.intent.action.TTS_SERVICE" />
    </intent>
</queries>
```

Extend the existing `queries` element rather than replacing it.

Only offer installed voices that report no network requirement. Explicitly identify the selected system engine to the user; its offline capability flag is not an independent privacy guarantee.

**Acceptance:** A supplied paragraph produces a valid, playable local audio file. Missing engines and unsupported languages produce recoverable errors rather than crashes.

### **NAR-03 — Implement text extraction**

Create `NarrationTextExtractor`.

Bookshelf already converts rendered chapter HTML into structured native blocks. Extract narration text from that representation instead of implementing another AsciiDoc parser.

```kotlin
data class NarratableBlock(
    val blockId: String,
    val text: String,
    val sourceStart: Int,
    val sourceEnd: Int,
    val type: NarratableBlockType
)
```

| Block type  | Initial treatment               |
| ----------- | ------------------------------- |
| Paragraph   | Include                         |
| Heading     | Include                         |
| Quote       | Include attribution             |
| Verse       | Preserve meaningful line breaks |
| List        | Include sequentially            |
| Image       | Include visible caption         |
| Scene break | Preserve as boundary            |
| Link        | Include visible text only       |
| Audio       | Exclude                         |
| Code        | Exclude                         |
| Table       | Exclude                         |

The extractor must be callable without an active Compose composition. If structured-block parsing currently lives inside the reader UI, extract its reusable non-UI portion.

Do not change the visual renderer's behaviour.

**Acceptance:** Ordinary prose, dialogue, poetry and structured literary content produce clean narratable text without markup, URLs or media metadata leaking into the spoken output.

### **NAR-04 — Implement text segmentation**

Create `NarrationSegmenter` as a pure Kotlin component.

The segmenter converts narratable blocks into manageable synthesis requests, preserving their source locations.

Initial strategy:

- Prefer complete sentences.
- Combine short adjacent sentences within a paragraph.
- Target approximately 150–500 characters.
- Respect `TextToSpeech.getMaxSpeechInputLength()`.
- Split exceptionally long sentences at safe word boundaries.
- Preserve Unicode character boundaries and source-offset mappings.

Use a language-aware sentence boundary implementation, such as Java's `BreakIterator`, before introducing custom linguistic heuristics.

Example source paragraph

It was a quiet morning. Elizabeth had gone into the garden. The house was unusually still.

Segment 0

It was a quiet morning.

Offsets 0–23

Segment 1

Elizabeth had gone into the garden.

Offsets 24–58

Segment 2

The house was unusually still.

Offsets 59–89

Illustrative segmentation using exclusive end offsets. Production segments can combine sentences.

**Acceptance:** Segmentation never loses, duplicates or reorders narratable text. Every segment can be mapped back to its source block.

### **NAR-05 — Implement temporary audio storage**

Create `NarrationAudioStore`.

This is not yet a persistent, content-addressed audio cache. Its only responsibility is to manage files belonging to active narration sessions.

```plaintext
cacheDir/
    narration/
        session-{uuid}/
            segment-0000.wav
            segment-0001.wav
            ...
```

Requirements include atomic publication of completed files, removal of incomplete files, a bounded storage budget and cleanup of abandoned sessions on application startup.

Files currently referenced by the player must not be deleted.

Use app-private storage exclusively. No storage permissions or shared media directory integration are necessary.

**Acceptance:** Repeated narration, cancellation and engine failures do not cause uncontrolled disk growth.

### **NAR-06 — Generalize the existing playback service**

This is likely the most consequential ticket.

Bookshelf currently declares `AudiobookPlaybackService` in its manifest. Its responsibilities need to expand to accommodate two playback source types.

```kotlin
enum class PlaybackSourceType {
    AUDIOBOOK,
    NARRATION
}
```

Reuse the existing service, player, media session and controller connection.

Introduce a narrowly scoped local audio data-source path for application-generated files. Do not weaken the existing guarded HTTPS transport used for published audiobook URLs.

In particular, separate source-specific behaviour:

| Behaviour    | Audiobook                    | Narration                  |
| ------------ | ---------------------------- | -------------------------- |
| Queue item   | Recording                    | Generated segment          |
| Audio source | HTTPS/download               | App-private file           |
| Bookmark     | Existing persistent bookmark | In-memory session position |
| Completion   | Existing audiobook rules     | End of current chapter     |
| Cache        | Audiobook downloads          | Temporary files            |
| Auto-advance | Existing preference          | Segment advance only       |

Starting narration replaces active audiobook playback, and vice versa. Merely opening another publication must not replace active playback.

Existing inline chapter audio must also respect audio focus and not overlap unintentionally with narration.

**Acceptance:** Both source types play through the same Media3 service. Existing audiobook behaviour remains unchanged.

### **NAR-07 — Implement narration coordinator**

Create `NarrationCoordinator`, responsible for the complete lifecycle of a narration session.

```kotlin
sealed interface NarrationState {
    data object Idle : NarrationState
    data object Initializing : NarrationState
    data object Buffering : NarrationState
    data object Playing : NarrationState
    data object Paused : NarrationState
    data object Completed : NarrationState

    data class Failed(
        val reason: NarrationError
    ) : NarrationState
}
```

Expose observable session state through `StateFlow`.

### **Narration lifecycle**

IdleInitializingBufferingPlayingPlay available audio through Media3.PausedCompletedFailed

For Phase 1, use a deliberately simple scheduling policy:

Generate the first segment, begin playback, and maintain at most one subsequent segment ready or being synthesized. This provides a minimal continuous playback path without implementing the adaptive buffering strategy from Phase 2.

The coordinator must distinguish a temporarily exhausted queue from actual chapter completion. It must also remember whether the user intends playback to continue, so newly generated audio cannot accidentally resume a paused session.

Use a generation token to reject late synthesis callbacks after cancellation or source replacement.

The active session must be service-owned. `AppGraph` supplies dependencies, while the ViewModel and Compose UI observe and control it. Media3's foreground service is the appropriate lifecycle owner for background playback.&#x20;

[image](https://www.google.com/s2/favicons?domain=https://developer.android.com\&sz=32)

developer.android.com+1



**Acceptance:** An entire chapter plays sequentially with the screen locked, without requiring the reader screen to remain composed.

### **NAR-08 — Add basic reader controls**

Introduce a Listen action in the existing reader menu.

Phase 1 begins narration at the start of the currently selected chapter. Starting from the exact visible sentence belongs to the semantic synchronization phase.

CHAPTER III

**Aa**

# **Chapter III**

*Not all that Mrs. Bennet, however, with the assistance of her five daughters, could ask on the subject, was sufficient to draw from her husband any satisfactory description of Mr. Bingley.*

*They attacked him in various ways; with barefaced questions, ingenious suppositions, and distant surmises...*

**Narrating chapter**

System TTS · English

1.0×

Passage 12 of 38

Minimal Phase 1 interface. No synchronized highlighting or estimated chapter duration.

Controls should include play, pause, stop, previous/next segment and existing playback speed controls.

Also expose initialization, buffering, unsupported language and missing-engine states.

A full voice management screen is unnecessary at this stage. A minimal system voice selector, including the engine identity, is sufficient.

**Acceptance:** The user can control narration both from the reader and through Android media controls.

### **NAR-09 — Integrate lifecycle and dependency ownership**

Wire the subsystem into `AppGraph`, the existing playback service and reader UI.

Define explicit behaviour for lifecycle transitions:

| Event                     | Expected behaviour                                 |
| ------------------------- | -------------------------------------------------- |
| Reader closed             | Continue narration                                 |
| Screen locked             | Continue narration                                 |
| App backgrounded          | Continue narration                                 |
| Another book opened       | Continue existing session                          |
| Another narration started | Replace session                                    |
| Audiobook started         | Replace session                                    |
| Audio focus lost          | Follow existing playback policy                    |
| Chapter completed         | Stop at chapter boundary                           |
| Process killed            | Clean up abandoned files on restart                |
| Network disconnected      | Continue if the installed TTS engine works offline |

Do not introduce a second foreground service, player or media notification.

Narration must not write audiobook bookmarks, automatically mark a book finished or trigger new Nostr reading-progress events.

**Acceptance:** Navigation and activity recreation do not interrupt active narration or corrupt existing reader and audiobook state.

## **3. Ticket dependencies**

Tickets 02–05 are largely independent and could be assigned to separate coding agents. Ticket 06 should be handled carefully by a single agent because it modifies shared playback infrastructure. Tickets 07–09 bring the components together.

## **4. Estimated implementation complexity**

| Ticket                   | Complexity  | Relative effort |
| ------------------------ | ----------- | --------------- |
| NAR-01 Domain models     | Low         |                 |
| NAR-02 Android TTS       | Medium      |                 |
| NAR-03 Extraction        | Medium      |                 |
| NAR-04 Segmentation      | Low         |                 |
| NAR-05 Temporary storage | Low         |                 |
| NAR-06 Playback service  | High        |                 |
| NAR-07 Coordinator       | High        |                 |
| NAR-08 Reader controls   | Medium      |                 |
| NAR-09 Lifecycle         | Medium–high |                 |

The TTS implementation itself is relatively straightforward. Most of the complexity lies in coordinating asynchronous synthesis with the existing media session and its lifecycle.

## **5. Phase 1 acceptance tests**

**Foundation verification**

0/17

Narrate a complete Gutenberg chapter published on Nostr

Narrate a chapter containing poetry and dialogue

Play, pause and resume from the reader

Play, pause and resume from the lock screen

Continue listening with the reader closed

Continue listening in airplane mode

Change playback speed without regenerating audio

Start narration while an audiobook is playing

Start an audiobook while narration is active

Cancel narration during synthesis

Handle a missing system TTS engine

Handle an unsupported publication language

Recover from temporary buffer exhaustion

Clean up temporary files after stopping

Stop correctly at the end of the chapter

Verify existing audiobook playback and downloads

Verify unchanged reading progress and Nostr behaviour

## **6. Documentation**

Following the existing Bookshelf repository conventions:

```plaintext
docs/plans/native-book-narration.md
docs/decisions/XXXX-narration-foundation.md
docs/ARCHITECTURE.md
docs/README.md
CHANGELOG.md
```

Record implemented and deferred features separately. Builds and device verification remain owner-run, as required by `AGENTS.md`.

The implementation keeps chapter-start playback and one-passage lookahead. See the decision record for lifecycle and storage details.

**Phase 1 is complete when Bookshelf has a functional, replaceable text-to-speech pipeline.** At that point, integrating Kokoro becomes primarily an engine implementation task rather than a redesign of the application.
