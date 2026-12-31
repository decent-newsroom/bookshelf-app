package eu.decentnewsroom.bookshelf.ui.settings

import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.TextLinkStyles
import eu.decentnewsroom.bookshelf.narration.piperVoicePacks
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LicenseNoticeTest {
    private val assets = File("src/main/assets/narration").takeIf { it.isDirectory }
        ?: File("app/src/main/assets/narration")

    @Test
    fun catalogCoversBundledDocumentsAndProjectLinks() {
        val notices = LicenseNotice.entries
        val files = notices.map { it.asset }.toSet() + "NOTICE.txt"
        assertEquals(assets.listFiles().orEmpty().map { it.name }.toSet(), files)
        val links = listOf("NOTICE.txt", "Piper-voices.txt").flatMap { name ->
            assets.resolve(name).readLines().filter { it.startsWith("https://") }
        }
        val credits = piperCredits(assets.resolve(LicenseNotice.Piper.asset).readText())
        val displayed = notices.map { it.project } + MODEL_RELEASES + credits.flatMap { credit ->
            listOf(credit.modelCard, credit.source) + credit.attribution.filter { it.startsWith("https://") }
        }
        assertEquals(links.toSet(), displayed.toSet())
        assertEquals(piperVoicePacks.map { it.licenseUrl }.sorted(), credits.map { it.modelCard }.sorted())
        assertTrue(credits.single { it.title.startsWith("Alma") }.attribution.any { it.contains("yeagersthlm") })
        assertTrue(credits.single { it.title.startsWith("Siwis") }.attribution.any { it.contains("CC BY 4.0") })
    }

    @Test
    fun phoneReflowPreservesEveryWordAndSeparatesClauses() {
        val whitespace = Regex("\\s+")
        for (notice in LicenseNotice.entries.filterNot { it == LicenseNotice.Piper }) {
            val text = assets.resolve(notice.asset).readText()
            val paragraphs = licenseParagraphs(text)
            assertEquals(text.trim().split(whitespace), paragraphs.joinToString(" ").split(whitespace))
        }
        assertEquals(listOf("Terms", "(a) First clause", "(b) Second"),
            licenseParagraphs("Terms\r\n(a) First\r\nclause\r\n(b) Second"))
    }

    @Test
    fun embeddedLinksKeepOriginalTextAndExcludeAngleBracketsAndPunctuation() {
        val source = "Read <http://www.gnu.org/licenses/>. See https://www.apache.org/licenses/LICENSE-2.0."
        val annotated = linkedLicenseText(source, TextLinkStyles())
        assertEquals(source, annotated.text)
        val links = annotated.getLinkAnnotations(0, annotated.length)
        assertEquals(listOf("http://www.gnu.org/licenses/", "https://www.apache.org/licenses/LICENSE-2.0"),
            links.map { (it.item as LinkAnnotation.Url).url })
        for (link in links) {
            assertEquals((link.item as LinkAnnotation.Url).url, source.substring(link.start, link.end))
        }
    }
}
