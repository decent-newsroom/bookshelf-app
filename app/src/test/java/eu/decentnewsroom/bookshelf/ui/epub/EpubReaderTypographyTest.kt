package eu.decentnewsroom.bookshelf.ui.epub

import androidx.compose.ui.unit.Density
import eu.decentnewsroom.bookshelf.data.reader.ReaderPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.readium.r2.shared.publication.epub.EpubLayout

class EpubReaderTypographyTest {
    @Test
    fun usesReaderSizeAndLeadingWhenLayoutIsUnspecified() {
        val settings = ReaderPreferences(fontSizeSp = 20f, lineHeightMultiplier = 1.6f)
            .epubTypography(Density(3f), layout = null)
        assertEquals(1.25, settings.fontSize!!, 0.0001)
        assertEquals(1.6, settings.lineHeight!!, 0.0001)
        assertEquals(false, settings.publisherStyles)
    }

    @Test
    fun respectsSystemFontScaleIndependentlyOfPixelDensity() {
        val reader = ReaderPreferences(fontSizeSp = 16f)
        val scaled = reader.epubTypography(Density(2f, fontScale = 1.25f), EpubLayout.REFLOWABLE)
        val denser = reader.epubTypography(Density(3f, fontScale = 1.25f), EpubLayout.REFLOWABLE)
        assertTrue(scaled.fontSize!! > 1.0)
        assertEquals(scaled.fontSize, denser.fontSize)
    }

    @Test
    fun leavesFixedLayoutTypographyUntouched() {
        val settings = ReaderPreferences().epubTypography(Density(2f), EpubLayout.FIXED)
        assertNull(settings.fontSize)
        assertNull(settings.lineHeight)
        assertNull(settings.publisherStyles)
    }
}
