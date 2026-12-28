@file:OptIn(org.readium.r2.shared.ExperimentalReadiumApi::class)

package eu.decentnewsroom.bookshelf.ui.epub

import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.sp
import eu.decentnewsroom.bookshelf.data.reader.ReaderPreferences
import org.readium.r2.navigator.epub.EpubPreferences
import org.readium.r2.shared.publication.epub.EpubLayout

internal fun ReaderPreferences.epubTypography(density: Density, layout: EpubLayout?): EpubPreferences {
    if (layout == EpubLayout.FIXED) return EpubPreferences()

    // Readium uses a scale relative to WebView's 16 CSS pixel base. Convert sp with
    // Android's font scaling while keeping the result independent of screen density.
    val sizeDp = with(density) { fontSizeSp.sp.toDp().value }
    return EpubPreferences(
        fontSize = (sizeDp / 16.0).coerceIn(0.1, 5.0),
        lineHeight = lineHeightMultiplier.toDouble(),
        // Readium only applies user line spacing when publisher styles are disabled.
        publisherStyles = false,
    )
}
