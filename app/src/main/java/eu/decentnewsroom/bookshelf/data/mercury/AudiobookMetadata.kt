package eu.decentnewsroom.bookshelf.data.mercury

import eu.decentnewsroom.bookshelf.domain.AudiobookTrack
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.net.URI

/** Audio metadata from verified publication events. Playback applies the network policy separately. */
internal object AudiobookMetadata {
    private const val MAX_URL_CHARS = 4_096
    private const val MAX_NARRATOR_CHARS = 512
    private const val MAX_DURATION_SECONDS = Long.MAX_VALUE / 1_000
    private val audioMimeType = Regex("audio/[a-z0-9][a-z0-9!#$&^_.+-]{0,126}")

    fun duration(tags: List<List<String>>): Long? =
        tags.firstNotNullOfOrNull { tag ->
            if (tag.firstOrNull() != "duration") return@firstNotNullOfOrNull null
            tag.getOrNull(1)?.trim()?.toLongOrNull()?.takeIf(::isValidDuration)
        }

    fun parseTrack(tags: List<List<String>>): AudiobookTrack? {
        val media = tags.firstNotNullOfOrNull { tag ->
            if (tag.firstOrNull() != "imeta") return@firstNotNullOfOrNull null
            val url = normalizeUrl(imetaValue(tag, "url")) ?: return@firstNotNullOfOrNull null
            val mimeType = imetaValue(tag, "m")?.substringBefore(';')?.trim()?.lowercase()
                ?.takeIf(audioMimeType::matches) ?: return@firstNotNullOfOrNull null
            url to mimeType
        } ?: return null
        val narrator = tags.firstNotNullOfOrNull { tag ->
            if (tag.firstOrNull() != "reader") return@firstNotNullOfOrNull null
            tag.getOrNull(1)?.trim()?.takeIf { it.isNotEmpty() && it.length <= MAX_NARRATOR_CHARS }
        }
        return AudiobookTrack(media.first, media.second, duration(tags), narrator)
    }

    fun isValidDuration(seconds: Long): Boolean = seconds in 1..MAX_DURATION_SECONDS

    fun isValidTrack(track: AudiobookTrack): Boolean =
        normalizeUrl(track.url) == track.url &&
            audioMimeType.matches(track.mimeType) &&
            (track.durationSeconds == null || isValidDuration(track.durationSeconds)) &&
            (track.narrator == null || track.narrator.length in 1..MAX_NARRATOR_CHARS)

    private fun imetaValue(tag: List<String>, field: String): String? =
        tag.asSequence().drop(1).firstOrNull { it.substringBefore(' ') == field }
            ?.substringAfter(' ', missingDelimiterValue = "")?.trim()?.takeIf(String::isNotEmpty)

    private fun normalizeUrl(value: String?): String? {
        val input = value?.takeIf { it.length in 1..MAX_URL_CHARS } ?: return null
        val parsed = runCatching { URI(input) }.getOrNull() ?: return null
        if (!parsed.scheme.equals("https", ignoreCase = true) || parsed.rawUserInfo != null ||
            parsed.host.isNullOrBlank() || (parsed.port != -1 && parsed.port !in 1..65_535)
        ) return null
        return input.toHttpUrlOrNull()?.newBuilder()?.fragment(null)?.build()?.toString()
            ?.takeIf { it.length <= MAX_URL_CHARS }
    }
}
