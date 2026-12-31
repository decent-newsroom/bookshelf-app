package eu.decentnewsroom.bookshelf.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material3.Card
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException

internal const val LICENSES_TITLE = "Third-party licenses"

@Composable
internal fun ThirdPartyLicenses(selected: LicenseNotice?, onSelect: (LicenseNotice) -> Unit) {
    if (selected != null) {
        LicenseDetails(selected)
        return
    }
    SettingsScaffold(LICENSES_TITLE) {
        item {
            Text("Bookshelf includes software for on-device speech. Select a project to read its license offline. Links open in your browser.")
        }
        sectionTitle("Included software")
        items(LicenseNotice.entries.filterNot { it.voiceModel }) { notice ->
            IndexRow(Icons.Outlined.Description, notice.title, notice.terms) { onSelect(notice) }
        }
        sectionTitle("Optional voice models")
        item {
            Text("Voice models are distributed separately from the app. Each model has its own terms.", style = MaterialTheme.typography.bodyMedium)
        }
        items(LicenseNotice.entries.filter { it.voiceModel }) { notice ->
            IndexRow(Icons.Outlined.GraphicEq, notice.title, notice.terms) { onSelect(notice) }
        }
        item { SettingsLink("Voice model releases on GitHub", MODEL_RELEASES) }
    }
}

@Composable
private fun LicenseDetails(notice: LicenseNotice) {
    val assets = LocalContext.current.assets
    val document by produceState<String?>(null, assets, notice) {
        value = withContext(Dispatchers.IO) {
            try {
                assets.open("narration/${notice.asset}").bufferedReader().use { it.readText() }
            } catch (_: IOException) {
                ""
            }
        }
    }
    val text = document
    SettingsScaffold(notice.title) {
        item { Text(notice.description) }
        item {
            SettingsLink(if (notice.voiceModel) "View on Hugging Face" else "Source code on GitHub", notice.project)
        }
        sectionTitle(if (notice == LicenseNotice.Piper) "Voice credits" else "License text")
        when {
            text == null -> item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            text.isBlank() -> item { Text("Couldn’t open the local copy. Use the project link above to view the terms.") }
            notice == LicenseNotice.Piper -> items(piperCredits(text)) { VoiceCreditCard(it) }
            else -> items(licenseParagraphs(text)) { paragraph ->
                val styles = linkStyles()
                val annotated = remember(paragraph, styles) { linkedLicenseText(paragraph, styles) }
                SelectionContainer { Text(annotated, style = MaterialTheme.typography.bodyMedium) }
            }
        }
    }
}

@Composable
private fun VoiceCreditCard(voice: VoiceCredit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(voice.title, style = MaterialTheme.typography.titleMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SettingsLink("Voice details", voice.modelCard)
                SettingsLink("Training source", voice.source)
            }
            voice.attribution.forEach { line ->
                when {
                    line == "https://creativecommons.org/licenses/by/4.0/" -> SettingsLink("Creative Commons Attribution 4.0", line)
                    noticeUrl.matches(line) -> SettingsLink("Attribution source", line)
                    else -> Text(line, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}

@Composable
private fun linkStyles() = TextLinkStyles(
    style = SpanStyle(color = MaterialTheme.colorScheme.primary, textDecoration = TextDecoration.Underline),
)

@Composable
internal fun SettingsLink(label: String, url: String) {
    val styles = linkStyles()
    Text(buildAnnotatedString { withLink(LinkAnnotation.Url(url, styles)) { append(label) } })
}

/** Retain the original wording, including URLs and surrounding punctuation. */
internal fun linkedLicenseText(text: String, styles: TextLinkStyles): AnnotatedString = buildAnnotatedString {
    append(text)
    for (match in noticeUrl.findAll(text)) {
        val url = match.value.trimEnd('.', ',', ';', ':')
        addLink(LinkAnnotation.Url(url, styles), match.range.first, match.range.first + url.length)
    }
}
