package eu.decentnewsroom.bookshelf.ui.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import eu.decentnewsroom.bookshelf.data.discovery.CommunityShelf
import eu.decentnewsroom.bookshelf.data.discovery.matchesReference
import eu.decentnewsroom.bookshelf.domain.BookSummary
import eu.decentnewsroom.bookshelf.ui.books.BookCard
import eu.decentnewsroom.bookshelf.ui.components.BackCloseButton
import eu.decentnewsroom.bookshelf.ui.components.LoadingInline
import eu.decentnewsroom.bookshelf.ui.components.SecondaryButton

@Composable
fun CommunityShelfScreen(shelf: CommunityShelf, books: List<BookSummary>, loading: Boolean,
    online: Boolean, savedCoordinates: Set<String>, onBack: () -> Unit, onRetry: () -> Unit,
    onOpen: (BookSummary) -> Unit, onLongPress: (BookSummary) -> Unit) {
    val missing = shelf.references.count { ref -> books.none { matchesReference(ref, it) } }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                BackCloseButton(onBack)
                Text(shelf.title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
            }
        }
        item { Text("By ${shelf.pubkey.take(12)}… · ${shelf.references.size} books") }
        if (loading) item { LoadingInline("Loading books...") }
        if (!loading && missing > 0) item {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(if (online) "$missing books could not be loaded." else "Offline. $missing books are unavailable.", Modifier.weight(1f))
                if (online) SecondaryButton(onClick = onRetry) { Text("Retry") }
            }
        }
        itemsIndexed(shelf.references, key = { index, _ -> index }) { _, ref ->
            val book = books.firstOrNull { matchesReference(ref, it) }
            if (book != null) BookCard(book, book.coordinate in savedCoordinates, { onOpen(book) }, { onLongPress(book) })
            else Text((ref.coordinate?.substringAfterLast(':') ?: ref.eventId?.take(16) ?: "Book") +
                if (loading) " · Loading or unavailable" else " · Unavailable", Modifier.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
