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
import eu.decentnewsroom.bookshelf.data.nostr.normalizeSecureRelayUrl
import eu.decentnewsroom.bookshelf.domain.BookReference
import eu.decentnewsroom.bookshelf.domain.BookSummary
import eu.decentnewsroom.bookshelf.ui.books.BookCard
import eu.decentnewsroom.bookshelf.ui.books.UnavailableBookCard
import eu.decentnewsroom.bookshelf.ui.components.BackCloseButton
import eu.decentnewsroom.bookshelf.ui.components.LoadingInline
import eu.decentnewsroom.bookshelf.ui.components.SecondaryButton
import com.vitorpamplona.quartz.nip19Bech32.bech32.Bech32

internal fun communityShelfDisplayTitle(title: String): String =
    Regex("(?<![^\\s-])\\p{L}").replace(title) { it.value.replaceFirstChar { char -> char.titlecase() } }

internal fun communityShelfAuthor(shelf: CommunityShelf): String {
    shelf.authorName?.takeIf { it.isNotBlank() }?.let { return it }
    val npub = runCatching {
        require(shelf.pubkey.matches(Regex("[0-9a-fA-F]{64}")))
        val bytes = shelf.pubkey.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        Bech32.encodeBytes("npub", bytes, Bech32.Encoding.Bech32)
    }.getOrNull()
    return npub?.let { "${it.take(12)}…${it.takeLast(4)}" } ?: "${shelf.pubkey.take(12)}…"
}

@Composable
fun CommunityShelfScreen(shelf: CommunityShelf, books: List<BookSummary>, loading: Boolean,
    online: Boolean, savedCoordinates: Set<String>, onBack: () -> Unit, onRetry: () -> Unit,
    onOpen: (BookSummary) -> Unit, onLongPress: (BookSummary) -> Unit,
    followRelayHints: Boolean, hintMessage: String?, onLoadFromHint: (BookReference) -> Unit) {
    val missing = shelf.references.count { ref -> books.none { matchesReference(ref, it) } }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                BackCloseButton(onBack)
                Text(communityShelfDisplayTitle(shelf.title), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
            }
        }
        item { Text("By ${communityShelfAuthor(shelf)} · ${shelf.references.size} books") }
        if (loading) item { LoadingInline("Loading books...") }
        hintMessage?.let { message -> item { Text(message, color = MaterialTheme.colorScheme.onSurfaceVariant) } }
        if (!loading && missing > 0) item {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(if (online) "$missing books could not be loaded." else "Offline. $missing books are unavailable.", Modifier.weight(1f))
                if (online) SecondaryButton(onClick = onRetry) { Text("Retry") }
            }
        }
        itemsIndexed(shelf.references, key = { index, _ -> index }) { _, ref ->
            val book = books.firstOrNull { matchesReference(ref, it) }
            val hint = normalizeSecureRelayUrl(ref.relay)
            if (book != null) BookCard(book, book.coordinate in savedCoordinates, { onOpen(book) }, { onLongPress(book) })
            else UnavailableBookCard(
                title = ref.coordinate?.split(':', limit = 3)?.getOrNull(2)?.takeIf { it.isNotBlank() }
                    ?: ref.eventId?.take(16) ?: "Book",
                loading = loading,
                action = if (hint != null) {
                    {
                        Text("Suggested relay: $hint", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (!followRelayHints) Text("Enable Follow relay hints in Settings to use this relay.", style = MaterialTheme.typography.bodySmall)
                        SecondaryButton(onClick = { onLoadFromHint(ref) }, enabled = online && followRelayHints && !loading) { Text("Load from relay") }
                    }
                } else null,
            )
        }
    }
}
