# Agent Notes

- Start with `docs/README.md`. It indexes the architecture, development notes, and accepted decision records. Update `docs/ARCHITECTURE.md` and add or supersede an ADR under `docs/decisions/` when changing boundaries, persistence, network/lifecycle behavior, or important invariants.
- Update `CHANGELOG.md` for every implemented feature or fix. Add entries to the `Unreleased` section and move them into a dated release section when the version is released.
- This is a native Android Mercury/Nostr bookshelf app. Follow the existing Kotlin/Compose structure and keep Android changes scoped.
- Chapter event contents are expected to be AsciiDoc. Rendering is handled by `AsciidoctorChapterRenderer`, and rendered chapter HTML is cached through `ChapterHtmlCache` under `context.cacheDir/chapter-html`.
- `ReaderViewModel.openBook` uses `ReaderContentCoordinator` to render and cache the loaded text `BookDetail` before exposing it to the reader. `BookChapter.renderedHtml` is the UI-preferred content; raw `content` remains the fallback.
- Settings exposes chapter cache stats and `clearChapterHtmlCache()`. Keep cache-clearing user-visible and safe.
- `ValidatedInternetConnectivity` is the app-wide source for validated internet status. When it is offline, rating reads and suggestions must use `BookRatingCache` only; do not start remote rating relay work.
- Signed reviews are persisted to `filesDir/bookshelf/review-outbox-v1.json` before delivery and merged into the independent rating cache. `ReviewOutboxDispatcher` may publish to configured local Citrine without internet, but remote review routes are attempted only when validated connectivity is available. Preserve the original signed event ID for every retry and keep the outbox independent from cache-clearing actions.
- AsciidoctorJ pulls JRuby dependencies. The `packaging.resources.excludes` block in `app/build.gradle.kts` is intentional to avoid duplicate `META-INF` resource failures during Android packaging.
- On this Windows machine, the generated Gradle daemon JVM points at a broken cached JetBrains JDK 25 (`jlink.exe` cannot find `java.dll`), and test workers can fail under the default non-ASCII Gradle user home path. Builds and tests are run by the user, not by the agent; do not execute Gradle verification commands. If the user needs the command, they can use Android Studio's JBR and an ASCII Gradle user home outside the repo, then stop the daemon:

```powershell
cmd /c .\gradlew.bat --gradle-user-home C:\Users\Public\Android\gradle-user-home-bookshelf --no-configuration-cache "-Dorg.gradle.java.home=C:\Program Files\Android\Android Studio\jbr" :app:testDebugUnitTest :app:assembleDebug
cmd /c .\gradlew.bat --gradle-user-home C:\Users\Public\Android\gradle-user-home-bookshelf --stop
```

- Do not commit temporary Gradle user homes or generated build/cache output.
