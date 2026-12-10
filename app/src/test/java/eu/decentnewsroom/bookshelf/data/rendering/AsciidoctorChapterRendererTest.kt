package eu.decentnewsroom.bookshelf.data.rendering

import androidx.compose.ui.text.AnnotatedString
import eu.decentnewsroom.bookshelf.ui.reader.parseChapterContent
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AsciidoctorChapterRendererTest {
    @Test
    fun exposesOrderedAudioBlocksAndLeavesListingExamplesAsText() = runBlocking {
        val source = """
            Before the first clip.

            audio::https://example.com/first.mp3?a=1&b=2[]

            Between clips.

            ----
            audio::https://example.com/example.mp3[]
            ----

            audio::https://example.com/last.ogg[]

            After both clips.
        """.trimIndent()
        val rendered = AsciidoctorChapterRenderer().render(source) as RenderedChapter.Html
        val content = parseChapterContent(rendered.html) { AnnotatedString(it) }

        assertEquals(
            listOf("https://example.com/first.mp3?a=1&b=2", "https://example.com/last.ogg"),
            content.audioSources,
        )
        assertEquals(3, content.text.size)
        assertTrue(content.text[0].text.contains("Before the first clip."))
        assertTrue(content.text[1].text.contains("Between clips."))
        assertTrue(content.text[1].text.contains("audio::https://example.com/example.mp3[]"))
        assertTrue(content.text[2].text.contains("After both clips."))
    }

    @Test
    fun exposesAudioFromAnOlderCachedFragment() {
        val html = """
            <div class="audioblock">
            <div class="content">
            <audio src="https://example.com/clip.mp3" controls>
            Your browser does not support the audio tag.
            </audio>
            </div>
            </div>
        """.trimIndent()

        val content = parseChapterContent(html) { AnnotatedString(it) }

        assertEquals(listOf("https://example.com/clip.mp3"), content.audioSources)
        assertFalse(content.text.joinToString("") { it.text }.contains("Your browser"))
    }

    @Test
    fun convertsAsciiDocToHtmlFragment() = runBlocking {
        val rendered = AsciidoctorChapterRenderer().render("*bold* and _italic_")

        assertTrue(rendered is RenderedChapter.Html)
        val html = (rendered as RenderedChapter.Html).html
        assertTrue(html.contains("<strong>bold</strong>"))
        assertTrue(html.contains("<em>italic</em>"))
        assertFalse(html.contains("_italic_"))
        assertFalse(html.contains("<!DOCTYPE"))
        assertFalse(html.contains("<html"))
        assertFalse(html.contains("<title>"))
        assertFalse(html.contains("<style>"))
        assertFalse(html.contains(":root"))
    }
}
