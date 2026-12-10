package eu.decentnewsroom.bookshelf.ui.reader

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BrokenImage
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import coil3.compose.AsyncImage
import eu.decentnewsroom.bookshelf.AppGraph
import eu.decentnewsroom.bookshelf.data.connectivity.isPublicMediaUrl
import eu.decentnewsroom.bookshelf.ui.theme.ReaderColors
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

@Composable
internal fun ChapterFigureImage(image: ChapterImage, colors: ReaderColors) {
    ChapterRemoteImage(
        image = image,
        modifier = Modifier.fillMaxWidth().heightIn(min = 40.dp, max = 480.dp),
    ) {
        Text(
            text = image.altText.ifBlank { "Image unavailable" },
            style = MaterialTheme.typography.bodySmall,
            color = colors.muted,
        )
    }
}

internal fun chapterInlineImage(image: ChapterImage, muted: Color): InlineTextContent = InlineTextContent(
    placeholder = Placeholder(1.3.em, 1.3.em, PlaceholderVerticalAlign.TextCenter),
) {
    ChapterRemoteImage(image, Modifier.fillMaxSize()) {
        Icon(
            imageVector = Icons.Outlined.BrokenImage,
            contentDescription = image.altText.ifBlank { "Image unavailable" },
            tint = muted,
            modifier = Modifier.fillMaxSize(),
        )
    }
}

@Composable
private fun ChapterRemoteImage(
    image: ChapterImage,
    modifier: Modifier,
    unavailable: @Composable () -> Unit,
) {
    val url = remember(image.source) {
        image.source.toHttpUrlOrNull()?.newBuilder()?.fragment(null)?.build()
            ?.takeIf { it.isPublicMediaUrl() }?.toString()
    }
    var failed by remember(url) { mutableStateOf(false) }
    if (url == null || failed) {
        unavailable()
    } else {
        AsyncImage(
            model = url,
            imageLoader = AppGraph.chapterImageLoader,
            contentDescription = image.altText.ifBlank { null },
            modifier = modifier,
            contentScale = ContentScale.Fit,
            onError = { failed = true },
        )
    }
}
