@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package eu.decentnewsroom.bookshelf.ui.library

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import eu.decentnewsroom.bookshelf.domain.BookSummary

@Composable
fun PersonalLabelsSheet(book: BookSummary, allLabels: Set<String>, selected: Set<String>, error: String?, onSave: (Set<String>) -> Unit, onDismiss: () -> Unit) {
    var query by remember(book.coordinate) { mutableStateOf("") }
    var draft by remember(book.coordinate) { mutableStateOf(selected) }
    val name = query.trim()
    fun labelsToSave(): Set<String> {
        if (name.isEmpty()) return draft
        val existing = (allLabels + draft).firstOrNull { it.equals(name, ignoreCase = true) }
        return draft + (existing ?: name)
    }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Labels for ${book.title}", style = MaterialTheme.typography.titleLarge)
            OutlinedTextField(value = query, onValueChange = { query = it }, label = { Text("Find or create a label") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { onSave(labelsToSave()) }))
            if (name.isNotEmpty() && (allLabels + draft).none { it.equals(name, ignoreCase = true) }) {
                TextButton(onClick = { onSave(labelsToSave()) }) { Text("Add label: $name") }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                (allLabels + draft).filter { it.contains(name, ignoreCase = true) }.sortedBy { it.lowercase() }.forEach { label ->
                    FilterChip(selected = label in draft, onClick = { draft = if (label in draft) draft - label else draft + label }, label = { Text(label) })
                }
            }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { onSave(labelsToSave()) }) { Text("Save") }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}
