package eu.decentnewsroom.bookshelf.ui.tutorials

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import eu.decentnewsroom.bookshelf.ui.books.LocalEpubBookCard
import eu.decentnewsroom.bookshelf.ui.components.SecondaryButton
import eu.decentnewsroom.bookshelf.ui.library.EpubLinkField
import eu.decentnewsroom.bookshelf.ui.library.NostrEditionCard

@Composable
internal fun EpubTutorialExample(example: TutorialExample) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        when (example) {
            TutorialExample.LocalFiles -> {
                SecondaryButton(onClick = {}, modifier = Modifier.fillMaxWidth()) {
                    Text("Choose local files")
                }
                val book = TutorialSamples.book()
                LocalEpubBookCard(book.title, book.authors.first(), coverPath = null, fraction = null) {}
            }
            TutorialExample.EpubLink -> {
                EpubLinkField("https://example.org/book.epub", onLinkChange = {}, readOnly = true)
                Button(onClick = {}, modifier = Modifier.fillMaxWidth()) { Text("Import from link") }
            }
            TutorialExample.ChooseEdition -> {
                Button(onClick = {}, modifier = Modifier.fillMaxWidth()) {
                    Text("Import EPUB for offline reading")
                }
                NostrEditionCard(TutorialSamples.book(), publisher = "Harbor Press", saved = false) {}
            }
            else -> Unit
        }
    }
}
