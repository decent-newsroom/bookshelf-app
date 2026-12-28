package eu.decentnewsroom.bookshelf.domain

import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient

object BookKinds {
    const val USER_RELAY_LIST = 10002
    const val PROFILE_METADATA = 0
    const val HIGHLIGHT = 9802
    const val RATING = 34259
    const val READING_LIST = 16374
    const val FINISHED_LABEL = 1985
    const val PUBLICATION_INDEX = 30040
    const val PUBLICATION_CONTENT = 30041
    const val DIRECTORY = 30045
}

@Serializable
data class BookSummary(
    val id: String,
    val coordinate: String,
    val pubkey: String,
    val identifier: String,
    val title: String,
    val summary: String?,
    val authors: List<String>,
    val coverImageUrl: String?,
    val sourceUrl: String?,
    val language: String?,
    val releaseDate: String?,
    val version: String?,
    val type: String,
    val topics: List<String>,
    val relay: String?,
    val createdAt: Long,
    val chapterCount: Int,
    val chapterRefs: List<ChapterReference>,
    @Transient val ratingSummary: BookRatingSummary? = null,
    /** True only when the complete depth-first leaf sequence is known. */
    val sectionStreamKnown: Boolean = true,
    /** Direct children in publisher order; legacy summaries fall back to chapterRefs. */
    val childRefs: List<PublicationChildReference> = emptyList(),
    val structureFingerprint: String? = null,
    val audioDurationSeconds: Long? = null,
    val labelsByNamespace: Map<String, List<String>> = emptyMap(),
    /** Secure relay used to resolve this index from a community shelf reference. */
    val discoveryRelayHint: String? = null,
) {
    val isAudiobook: Boolean get() = type.equals(AUDIOBOOK_TYPE, ignoreCase = true)
    val canOpen: Boolean get() = childRefs.isNotEmpty() || chapterRefs.isNotEmpty()
    val directChildren: List<PublicationChildReference>
        get() = childRefs.ifEmpty { chapterRefs.map { PublicationChildReference.fromChapter(it) } }
    val languages: List<String>
        get() = labelsByNamespace[LANGUAGE_LABEL_NAMESPACE].orEmpty()
            .ifEmpty { listOfNotNull(language?.takeIf(String::isNotBlank)) }

    companion object {
        internal const val AUDIOBOOK_TYPE = "audiobook"
        internal const val LANGUAGE_LABEL_NAMESPACE = "ISO-639-1"
        internal const val LICENSE_LABEL_NAMESPACE = "license"
    }
}

@Serializable
public data class BookRatingSummary(
    val averageNormalizedRating: Double,
    val averageStars: Double,
    val ratingCount: Int,
    val latestRatingAt: Long,
)
data class BookDetail(
    val summary: BookSummary,
    val chapters: List<BookChapter>,
    val availableChapterCount: Int,
    val missingChapterCount: Int,
    val truncated: Boolean,
    /** Flat preorder representation of the tree, including unresolved divisions. */
    val outline: List<PublicationOutlineNode> = emptyList(),
) {
    val hasRetryableChapters: Boolean
        get() = missingChapterCount > 0 || outline.any { node ->
            node.isDivision && node.resolution in retryableDivisionResolutions
        }

    private companion object {
        val retryableDivisionResolutions = setOf(
            OutlineResolution.UNAVAILABLE, OutlineResolution.TIMEOUT, OutlineResolution.STALE,
        )
    }
}

@Serializable
data class ChapterReference(
    val coordinate: String,
    val pubkey: String,
    val identifier: String,
    val relay: String?,
    val eventId: String?,
)

data class BookChapter(
    val reference: ChapterReference,
    val position: Int,
    val available: Boolean,
    val title: String,
    val summary: String?,
    val content: String?,
    val id: String?,
    val createdAt: Long?,
    val renderedHtml: String? = null,
    val renderedHtmlCachePath: String? = null,
    /** Verified original kept for text highlights and explicit Nostr broadcast. */
    val sourceEvent: NostrEvent? = null,
    val occurrenceKey: String = reference.coordinate,
    val audio: AudiobookTrack? = null,
    /** The body has not yet been requested for this reader session. */
    val isDeferred: Boolean = false,
)

@Serializable
data class AudiobookTrack(
    val url: String,
    val mimeType: String,
    val durationSeconds: Long?,
    val narrator: String?,
)

data class BookReference(
    val type: String,
    val coordinate: String?,
    val relay: String?,
    val eventId: String?,
    val pubkey: String?,
)
