# ADR 0114 — Individual Piper downloads by default

Accepted for Android development. Extends [ADR 0113](0113-offline-neural-voices.md) and its distribution and verification requirements.

## Context

Readers who need a single language can use a smaller download than a full multilingual pack. A reader who wants additional voices or languages should still be able to install Kokoro or Supertonic 3. Individual voice downloads save bandwidth and storage. The existing Sherpa-ONNX runtime remains in the APK.

## Decision

**Listen** and **Settings → Narration** open on Piper. The initial catalogue contains 18 [Piper voices](https://huggingface.co/rhasspy/piper-voices) covering 16 languages. Each voice is a separate, optional [Sherpa-ONNX archive](https://github.com/k2-fsa/sherpa-onnx/releases/tag/tts-models). No selection, download or preview starts chapter playback automatically.

| Language | Voice | Language | Voice |
| --- | --- | --- | --- |
| Arabic (Jordan) | Kareem | Hindi (India) | Rohan |
| Czech | Jirka | Hungarian | Anna |
| Danish | Talesyntese | Italian | Paola |
| German | Thorsten | Dutch (Netherlands) | Ronnie |
| English (US) | Lessac | Polish | Gosia |
| English (UK) | Alan | Portuguese (Brazil) | Faber |
| Spanish (Spain) | DaveFX | Portuguese (Portugal) | Tugão |
| Finnish | Harri | Russian | Denis |
| French (France) | Siwis | Swedish | Alma |

Prefer the book's language and region. Otherwise favor an installed voice in the same language. Use the phone locale when the publication has no language. A book with no matching individual voice gets an explicit choice of alternatives. Never trigger an Android speech service, a model download or a change of voice on the reader's behalf. Once installed, the sole voice in a Piper pack can be previewed or used immediately. Opening the Android option explicitly starts system discovery.

`PiperVoicePacks.kt` pins the archive ID, SHA-256, expanded tree digest, sizes and required assets for each medium INT8 pack. Keep the upstream model card in the pack and link to it from the picker. Each voice has its own terms. See the [Piper credits](../../app/src/main/assets/narration/Piper-voices.txt). Review rights for each model before distribution. Some cards describe only the source dataset.

Sherpa's VITS adapter reads the eSpeak language from the model metadata. Each selected archive has one speaker, ID zero, and renders 22,050 Hz mono audio. The catalogue's language tag selects the preview and segmentation locale. Neither the voice nor the model filename comes from book content. The shared player, audio budget, cancellation and native lease still follow ADR 0113.

As with Kokoro, review native diagnostics before using this for sensitive text. The [pinned Piper phonemizer](https://github.com/k2-fsa/sherpa-onnx/blob/v1.13.8/sherpa-onnx/csrc/piper-phonemize-lexicon.cc) can write the affected passage to local logs if phonemization fails.

## Shared pronunciation files

Each archive downloads about 21 MB and expands to 36–38 MB. Piper and Kokoro include the same 17,991,651 bytes of eSpeak data. The phonemizer keeps its initial path for the process lifetime. Store one verified tree at `noBackupFilesDir/narration-packs/espeak-ng-data`. A further Piper installation adds about 18–19 MB. Downloads still require room for the archive, its entire expanded tree and the free-space reserve.

Verify the full pack and the shared tree separately before publication. Serialize decompression, and protect shared directory changes and model validation with a filesystem mutex. On a subsequent open, hash the per-pack files and the common tree under their original relative names. Migrate an existing self-contained Kokoro install offline. Keep the shared path intact while any dependent model is leased. Remove the common files when the final dependent pack is removed. Supertonic has no dependency on this directory.

## Owner verification

- On a fresh install with Android speech disabled, select German, download only Thorsten and preview it. Lock the screen during offline chapter playback.
- Install two English regions, switch between them, and verify exact-region and language-only suggestions. Reopen or rotate the picker during a download.
- Try a Japanese or Mandarin book and select a suggested multilingual source. Confirm that no large pack downloads without a tap.
- Upgrade an existing Kokoro installation in airplane mode, alternate between Kokoro and Piper, and remove one while the other plays. Check shared data cleanup after the last removal.
- Verify interrupted transfers, low storage, corrupt shared files, rapid voice replacement and normal audiobook playback. Check the release APK size and native dependencies separately.
