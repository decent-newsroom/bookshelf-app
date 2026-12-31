package eu.decentnewsroom.bookshelf.ui.narration

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException

/** Keep the runtime notices and model terms available in airplane mode. */
@Composable
internal fun NarrationNotices() {
    var visible by remember { mutableStateOf(false) }
    val title = if (NARRATION_UI_ENABLED) "Narration licenses" else "Third-party licenses"
    TextButton(onClick = { visible = true }) { Text(title) }
    if (!visible) return

    val assets = LocalContext.current.assets
    val notices by produceState<List<String>?>(null, assets) {
        value = withContext(Dispatchers.IO) {
            try {
                assets.list("narration").orEmpty().sortedBy { it != "NOTICE.txt" }.flatMap { name ->
                    val text = assets.open("narration/$name").bufferedReader().use { it.readText() }
                    listOf(name) + text.trim().split("\n\n")
                }
            } catch (_: IOException) {
                listOf("Could not open the bundled notices.")
            }
        }
    }
    AlertDialog(
        onDismissRequest = { visible = false },
        title = { Text(title) },
        text = {
            LazyColumn(
                Modifier.fillMaxWidth().heightIn(max = 440.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(notices ?: listOf("Loading…")) { document ->
                    SelectionContainer { Text(document, style = MaterialTheme.typography.bodySmall) }
                }
            }
        },
        confirmButton = { TextButton(onClick = { visible = false }) { Text("Close") } },
    )
}
