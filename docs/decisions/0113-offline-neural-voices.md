# ADR 0113 — Downloadable neural voices

Accepted for Android development. Extends [ADR 0112](0112-narration-foundation.md). [ADR 0114](0114-individual-piper-voices.md) adds Piper as the default and shares eSpeak data across installations. Device performance, packaging and distribution review remain open.

## Context

Readers should be able to listen offline on phones that have no usable speech service. The [narration plan](../plans/native-book-narration.md) calls for local CPU inference, explicit pack installation and voice previews. A reader may want several languages without installing multiple Android speech services.

## Decision

Use the [Sherpa-ONNX 1.13.8 Android AAR](https://github.com/k2-fsa/sherpa-onnx/releases/tag/v1.13.8). Gradle resolves only this module from the upstream release directory. The runtime goes in the app. Model weights stay out of the APK. The catalogue in `VoicePacks.kt` pins two [upstream archives](https://github.com/k2-fsa/sherpa-onnx/releases/tag/tts-models), their compressed and expanded byte counts, individual required paths, archive SHA-256 and a SHA-256 digest of sorted file hashes and relative paths.

| Pack | Download | On disk | Choices |
| --- | ---: | ---: | --- |
| [Supertonic 3](https://huggingface.co/Supertone/supertonic-3) | 128.8 MB | 145.3 MB | 10 styles in 31 languages, including German and Japanese |
| [Kokoro v1.0](https://huggingface.co/hexgrad/Kokoro-82M) | 132.4 MB | 189.9 MB | 49 voices for English, French, Hindi, Italian, Mandarin, Brazilian Portuguese and Spanish |

The picker offers 32 distinct languages across the two packs. Supertonic supports Arabic, Bulgarian, Croatian, Czech, Danish, Dutch, English, Estonian, Finnish, French, German, Greek, Hindi, Hungarian, Indonesian, Italian, Japanese, Korean, Latvian, Lithuanian, Polish, Portuguese, Romanian, Russian, Slovak, Slovenian, Spanish, Swedish, Turkish, Ukrainian and Vietnamese. Kokoro adds Mandarin. The pinned Kokoro frontend handles Han characters as Chinese, so the catalogue omits its five Japanese styles. Speaker IDs follow the model tables, including the gaps. Match on both speaker and language. The language controls sentence boundaries, normalization and model input. The reader chooses one language per chapter. There is no automatic language switching within prose.

**Settings → Narration** and **Listen** share the picker. Prefer a pack matching the publication language, favoring installed matches. Show the voices, size, terms and a cancellable download. A preview uses a fixed local passage in the selected language. It takes over the media session, carries no book metadata and stops on dismissal. Selecting Android explicitly triggers discovery of installed voices. Failure of an in-app voice never sends the text to a system provider.

### Installation and lifecycle

- Only an explicit install contacts the archive host. Use the existing public HTTPS client with validated connectivity, checked redirects and public DNS. No book, text, account identifier or voice sample enters the request. Opening a license link is a separate user action.
- Stage each archive under `noBackupFilesDir/narration-packs` with room for both the download and the expanded tree. Verify the archive before decompression. Permit ordinary files and directories under the expected root with bounded names, size, depth and entry count. Reject links, duplicates, traversal and mismatched contents. Publish by atomic rename on the same filesystem.
- The process owns the download. Navigation can leave it running. An interrupted install is cleaned up at startup and must be retried from the beginning. Keep installed packs independent of chapter, audiobook and temporary audio caches. A new archive revision needs fresh catalogue pins and a review of the speaker table.
- Check marker, paths and sizes at startup. Rehash installed files before handing the directory to native code. Acquiring a pack blocks removal until the engine releases it. Serialize all native sessions across service lifetimes to bound memory and protect process-wide phonemizer state. A seek or cancellation can wait for an outstanding native call. Late audio cannot enter a replacement session.
- Use two CPU threads and limit each inference request to 120 UTF-16 units. The shared player consumes private mono WAV passages at 44.1 kHz or 24 kHz. Playback speed, background controls, sleep timer, temporary storage and chapter boundaries follow ADR 0112.

### Distribution and verification

The checked upstream AAR is 50,129,134 bytes with SHA-256 `633c24321e06b1fe79feafa03ea16cbc0f8a286641e2da3559bac91bdb13bd96`. It includes ARM64, ARMv7, x86 and x86-64 native libraries. Preserve the JNI callback signature if minification is enabled later. [Notices](../../app/src/main/assets/narration/NOTICE.txt) include links to runtime sources and the model terms. Bundled copies are available under **Settings → About → Third-party licenses**. Supertonic weights use [OpenRAIL-M](https://huggingface.co/Supertone/supertonic-3/blob/main/LICENSE). Its archive's MIT license covers sample code. Review native redistribution and corresponding source obligations, especially [eSpeak NG](https://github.com/csukuangfj/espeak-ng/tree/ed530aa113046142eb5115cf2fc9157854d0ffe1), before shipping.

Native error logging needs review before use with sensitive or decrypted text. The [pinned Kokoro implementation](https://github.com/k2-fsa/sherpa-onnx/blob/v1.13.8/sherpa-onnx/csrc/offline-tts-kokoro-impl.h) can include input text in local diagnostics on tokenization failure even with debug disabled. Bookshelf sends no diagnostics to a speech provider. Encrypted publications remain out of scope.

Owner verification includes the [foundation checklist](../plans/native-book-narration-phase-1.md#5-phase-1-acceptance-tests) and these checks.

1. Assemble a fresh APK, check the installed size per ABI and launch with Android TTS disabled. Check that opening Settings or Listen alone makes no model request.
2. Interrupt a download, retry, simulate low storage, restart and verify that removal works after playback. Try a damaged or incomplete pack. Confirm there is no provider switch.
3. Preview Supertonic in German and Japanese, then Kokoro in English and Mandarin. Verify pronunciation, dates and numbers with native speakers. Check book-language matching and selection on a book without a language tag.
4. Switch to airplane mode. Play a downloaded chapter and a local EPUB, lock the screen, rapidly change passages and replace a preview with a chapter. Check Bluetooth controls and focus loss.
5. On representative phones measure first audio latency, sustained generation rate, memory, thermal behavior and battery drain. Repeat pack changes and confirm released models and obsolete files do not accumulate.
