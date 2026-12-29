# ADR 0099: Readium EPUB reader

**Superseded by [ADR 0101](0101-native-epub-reader.md).** This historical decision describes the unreleased prototype. The [import foundation](0098-local-epub-import.md) remains in force. Owner verification is pending.

## Decision

Open imported EPUBs using Readium Kotlin Toolkit's EPUB navigator. The activity opens the app-private original, provides contents and page navigation, and stores the Readium locator on the device for resuming. Removing the imported file clears its saved locator. The navigator uses Readium's fragment factory restoration pattern. The activity initializes the app graph before reading the theme, including when Android recreates it after process death.

## Consequences

Publisher-script controls are deferred at the user's request. Scripts run in the same context as Readium's navigator bridge; this trust boundary has not been verified. Remote-resource blocking is also not yet enforced: Readium can request remote resources, so importing a book does not establish a network-isolated reading session. The required offline and resource-isolation behavior remains incomplete and must be addressed and verified. Build, rendering, navigation and lifecycle behavior require owner verification on Android devices. Annotations and social integration remain deferred.
