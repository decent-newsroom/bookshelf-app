package eu.decentnewsroom.bookshelf.ui.tutorials

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import eu.decentnewsroom.bookshelf.R
import eu.decentnewsroom.bookshelf.domain.BookSummary
import eu.decentnewsroom.bookshelf.ui.audiobook.OfflineAction
import eu.decentnewsroom.bookshelf.ui.audiobook.PlaybackSettingsControls
import eu.decentnewsroom.bookshelf.ui.books.BookCard

@Composable
internal fun AudiobookTutorialExample(example: TutorialExample) {
    when (example) {
        TutorialExample.StartListening -> BookCard(
            book = TutorialSamples.book().copy(type = BookSummary.AUDIOBOOK_TYPE),
            isSaved = false,
            onOpen = {},
            onLongPress = {},
        )
        TutorialExample.ChooseAutoPlay -> PlaybackSettingsControls(
            speed = 1f,
            autoPlay = true,
            onSpeedChanged = {},
            onAutoPlayChanged = {},
        )
        TutorialExample.DownloadAudiobook -> Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                stringResource(R.string.tutorial_example_offline_listening),
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.titleMedium,
            )
            OfflineAction(
                icon = Icons.Outlined.Download,
                label = stringResource(R.string.tutorial_example_download_action),
                onClick = {},
                emphasized = true,
            )
        }
        else -> Unit
    }
}
