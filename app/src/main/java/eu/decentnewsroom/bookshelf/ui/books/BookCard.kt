package eu.decentnewsroom.bookshelf.ui.books

import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import java.io.File
import eu.decentnewsroom.bookshelf.data.mercury.TrustedCoverImagePolicy
import eu.decentnewsroom.bookshelf.domain.BookSummary
import eu.decentnewsroom.bookshelf.ui.rememberCoverPresentation
import eu.decentnewsroom.bookshelf.data.reader.BookReadingPresentation

@Composable
fun BookCard(
    book: BookSummary,
    isSaved: Boolean,
    onOpen: () -> Unit,
    onLongPress: (() -> Unit)?,
    statusLabel: String? = null,
    supportingContent: (@Composable () -> Unit)? = null,
    trailingAction: (@Composable () -> Unit)? = null,
    footer: (@Composable () -> Unit)? = null,
    localCoverPath: String? = null,
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(onClick = onOpen, onLongClick = onLongPress),
        shape = RoundedCornerShape(8.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        BookCardHeader(
            book,
            isSaved,
            statusLabel = statusLabel,
            supportingContent = supportingContent,
            trailingAction = trailingAction,
            localCoverPath = localCoverPath,
        )
        footer?.invoke()
    }
}

@Composable
fun UnavailableBookCard(title: String, loading: Boolean, action: (@Composable () -> Unit)? = null) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(8.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(width = 56.dp, height = 76.dp).clip(RoundedCornerShape(6.dp)).background(MaterialTheme.colorScheme.surfaceVariant))
            Spacer(Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text("BOOK", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.secondary)
                Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 2)
                Text("by Unknown author", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                Text(if (loading) "Loading…" else "Unavailable", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                action?.invoke()
            }
        }
    }
}

@Composable
internal fun BookCardHeader(
    book: BookSummary,
    isSaved: Boolean,
    modifier: Modifier = Modifier,
    statusLabel: String? = null,
    supportingContent: (@Composable () -> Unit)? = null,
    trailingAction: (@Composable () -> Unit)? = null,
    localCoverPath: String? = null,
) {
    Row(
        modifier = modifier.padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BookCover(book, localCoverPath = localCoverPath)
        Spacer(Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(book.type.uppercase(), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.secondary)
            Text(book.title, style = MaterialTheme.typography.titleMedium, maxLines = 2)
            Text(
                text = "by ${book.authors.joinToString(", ").ifBlank { "Unknown author" }}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
            Text(
                text = statusLabel ?: if (!book.canOpen) {
                    (if (book.isAudiobook) "Audio unavailable" else "Library card · Full text unavailable") +
                        if (isSaved) " · In My Books" else ""
                } else if (!book.sectionStreamKnown) {
                    "Contents available" + if (isSaved) " · In My Books" else ""
                } else {
                    "${book.chapterCount} chapters" + if (isSaved) " · In My Books" else ""
                },
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            supportingContent?.invoke()
        }
        trailingAction?.invoke()
    }
}

@Composable
fun BookCover(
    book: BookSummary,
    modifier: Modifier = Modifier.size(width = 56.dp, height = 76.dp),
    containerColor: Color = MaterialTheme.colorScheme.surfaceVariant,
    monogramColor: Color = MaterialTheme.colorScheme.primary,
    readingPresentation: BookReadingPresentation? = rememberCoverPresentation(book),
    badgeBackgroundColor: Color = MaterialTheme.colorScheme.surface,
    badgeProgressColor: Color = MaterialTheme.colorScheme.primary,
    badgeCheckColor: Color = MaterialTheme.colorScheme.onPrimary,
    localCoverPath: String? = null,
) {
    BookCoverContent(
        title = book.title,
        image = localCoverPath?.let(::File) ?: TrustedCoverImagePolicy.sanitize(book.coverImageUrl),
        modifier = modifier,
        containerColor = containerColor,
        monogramColor = monogramColor,
        readingPresentation = readingPresentation.takeUnless { book.isAudiobook },
        badgeBackgroundColor = badgeBackgroundColor,
        badgeProgressColor = badgeProgressColor,
        badgeCheckColor = badgeCheckColor,
    )
}

@Composable
internal fun LocalEpubBookCard(title: String, author: String, coverPath: String?, fraction: Float?, onOpen: () -> Unit) {
    Card(
        onClick = onOpen,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(8.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            BookCoverContent(
                title, coverPath?.let(::File), Modifier.size(width = 56.dp, height = 76.dp),
                MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.colorScheme.primary,
                readingPresentation = fraction?.let { BookReadingPresentation(true, it, it == 1f) },
            )
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text("EPUB", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.secondary)
                Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 2)
                Text("by ${author.ifBlank { "Unknown author" }}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                Text("Local copy", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
internal fun BookCoverContent(
    title: String,
    image: Any?,
    modifier: Modifier,
    containerColor: Color,
    monogramColor: Color,
    readingPresentation: BookReadingPresentation? = null,
    badgeBackgroundColor: Color = MaterialTheme.colorScheme.surface,
    badgeProgressColor: Color = MaterialTheme.colorScheme.primary,
    badgeCheckColor: Color = MaterialTheme.colorScheme.onPrimary,
) {
    androidx.compose.foundation.layout.Box(
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .background(containerColor),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = title.trim().firstOrNull()?.uppercase() ?: "B",
            style = MaterialTheme.typography.headlineSmall,
            color = monogramColor,
            fontWeight = FontWeight.Bold,
        )
        image?.let { coverUrl ->
            AsyncImage(
                model = coverUrl,
                contentDescription = "Cover art for ${title}",
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
            )
        }
        BookProgressOverlay(
            presentation = readingPresentation,
            modifier = Modifier.align(Alignment.BottomEnd),
            backgroundColor = badgeBackgroundColor,
            progressColor = badgeProgressColor,
            checkColor = badgeCheckColor,
        )
    }
}
