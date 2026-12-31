package eu.decentnewsroom.bookshelf.ui.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt
import eu.decentnewsroom.bookshelf.data.reader.ReaderFont
import eu.decentnewsroom.bookshelf.data.reader.ParagraphAlignment
import eu.decentnewsroom.bookshelf.data.reader.ReaderPreferences
import eu.decentnewsroom.bookshelf.data.reader.ReaderTheme
import eu.decentnewsroom.bookshelf.domain.BookChapter
import eu.decentnewsroom.bookshelf.ui.BookshelfTab
import eu.decentnewsroom.bookshelf.ui.books.BookCover
import eu.decentnewsroom.bookshelf.ui.components.SecondaryButton
import eu.decentnewsroom.bookshelf.ui.components.BackCloseButton
import eu.decentnewsroom.bookshelf.ui.components.BookshelfBottomBar
import eu.decentnewsroom.bookshelf.ui.components.ReaderNotice
import eu.decentnewsroom.bookshelf.ui.components.SettingHeader
import eu.decentnewsroom.bookshelf.ui.narration.NARRATION_UI_ENABLED
import eu.decentnewsroom.bookshelf.ui.onboarding.OnboardingTooltip
import eu.decentnewsroom.bookshelf.ui.theme.ReaderColors

@Composable
internal fun ReaderControlsMenu(
    isSaved: Boolean,
    bookTitle: String,
    colors: ReaderColors, onBack: () -> Unit, onToggleSaved: (() -> Unit)?, onBookActions: (() -> Unit)?,
    onShowContents: () -> Unit, onShowSettings: () -> Unit, onShowHighlights: () -> Unit,
    onListen: () -> Unit,
    progressControls: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxWidth().padding(12.dp).verticalScroll(rememberScrollState())) {
        ReaderControlCards(bookTitle, colors, onBack, onBookActions, onShowContents, onShowSettings, onShowHighlights, onListen, progressControls) {
            onToggleSaved?.let { ReaderSaveAction(isSaved, it) }
        }
    }
}

@Composable
private fun ReaderControlCards(
    bookTitle: String,
    colors: ReaderColors,
    onBack: () -> Unit,
    onBookActions: (() -> Unit)?,
    onShowContents: () -> Unit,
    onShowSettings: () -> Unit,
    onShowHighlights: () -> Unit,
    onListen: () -> Unit,
    progressControls: @Composable () -> Unit,
    saveAction: @Composable () -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        ReaderNavigationCard(
            colors, onBack, onBookActions,
            settingsAction = { ReaderDisplaySettingsAction(onShowSettings) },
            saveAction = saveAction,
        )
        Spacer(Modifier.height(12.dp))
        ReaderChapterActionsCard(bookTitle, colors, onShowContents, onShowHighlights, onListen)
        Spacer(Modifier.height(24.dp))
        ReaderProgressCard(colors, progressControls)
    }
}

@Composable
internal fun ReaderMenuCard(
    colors: ReaderColors,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = colors.controls,
        contentColor = colors.text,
        shadowElevation = 1.dp,
        content = content,
    )
}

@Composable
internal fun ReaderNavigationCard(
    colors: ReaderColors,
    onBack: () -> Unit,
    onBookActions: (() -> Unit)?,
    settingsAction: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    saveAction: @Composable () -> Unit,
) {
    ReaderMenuCard(colors, modifier) {
        Row(
            Modifier.fillMaxWidth().padding(14.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.Top,
        ) {
            BackCloseButton(onClick = onBack)
            FlowRow(
                modifier = Modifier.weight(1f),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                settingsAction()
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.weight(1f, fill = false)) { saveAction() }
                    if (onBookActions != null) {
                        FilledTonalIconButton(onClick = onBookActions, modifier = Modifier.size(48.dp)) {
                            Icon(Icons.Default.MoreVert, contentDescription = "Book actions")
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun ReaderDisplaySettingsAction(onClick: () -> Unit) {
    SecondaryButton(
        onClick = onClick,
        modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = "Reader settings" },
    ) {
        Text("Aa", fontWeight = FontWeight.SemiBold)
    }
}

@Composable
internal fun ReaderSaveAction(isSaved: Boolean, onToggleSaved: () -> Unit) {
    SecondaryButton(onClick = onToggleSaved, modifier = Modifier.heightIn(min = 48.dp)) {
        Text(if (isSaved) "Remove" else "Save")
    }
}

@Composable
internal fun ReaderChapterActionsCard(
    bookTitle: String,
    colors: ReaderColors,
    onShowContents: () -> Unit,
    onShowHighlights: () -> Unit,
    onListen: () -> Unit = {},
) {
    ReaderMenuCard(colors) {
        Column {
            Text(
                bookTitle,
                modifier = Modifier.fillMaxWidth().padding(start = 14.dp, top = 14.dp, end = 14.dp).semantics { heading() },
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = colors.text,
            )
            ReaderChapterAction("Contents", colors, onShowContents)
            HorizontalDivider(Modifier.padding(horizontal = 14.dp), color = colors.track)
            ReaderChapterAction("Highlights", colors, onShowHighlights)
            if (NARRATION_UI_ENABLED) {
                HorizontalDivider(Modifier.padding(horizontal = 14.dp), color = colors.track)
                ReaderChapterAction("Listen", colors, onListen) {
                    Icon(Icons.Default.Headphones, contentDescription = null, tint = colors.accent)
                }
            }
        }
    }
}

@Composable
private fun ReaderChapterAction(label: String, colors: ReaderColors, onClick: () -> Unit, icon: (@Composable () -> Unit)? = null) {
    Row(
        modifier = Modifier.fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 56.dp)
            .padding(14.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        icon?.invoke()
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, color = colors.text)
        Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, contentDescription = null, tint = colors.muted)
    }
}

@Composable
private fun ReaderProgressCard(colors: ReaderColors, progressControls: @Composable () -> Unit) {
    ReaderMenuCard(colors) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            progressControls()
        }
    }
}

@Composable
internal fun ReaderBottomNavigationMenu(selected: BookshelfTab, colors: ReaderColors, onSelected: (BookshelfTab) -> Unit, modifier: Modifier = Modifier) {
    BookshelfBottomBar(
        selected = selected,
        onSelected = onSelected,
        modifier = modifier.fillMaxWidth(),
        containerColor = colors.controls,
        itemColors = NavigationBarItemDefaults.colors(
            selectedIconColor = colors.accent,
            indicatorColor = colors.track,
            unselectedIconColor = colors.muted,
        ),
    )
}

@Composable
internal fun ReaderHeader(
    detail: eu.decentnewsroom.bookshelf.domain.BookDetail, isSaved: Boolean,
    colors: ReaderColors,
    onBack: () -> Unit, onToggleSaved: () -> Unit, onBookActions: () -> Unit,
    onShowContents: () -> Unit, onShowSettings: () -> Unit, onShowHighlights: () -> Unit,
    onListen: () -> Unit,
    showBookListTip: Boolean, onBookListTipDismissed: () -> Unit,
    progressControls: @Composable () -> Unit,
) {
    val failedSections = detail.chapters.count { !it.available && !it.isDeferred }
    val hasDeferredSections = detail.chapters.any { it.isDeferred }
    val notice = buildList {
        if (!detail.summary.sectionStreamKnown) add("Some parts could not be resolved. The complete chapter count and reading progress are unavailable.")
        if (failedSections > 0) add("$failedSections ${if (failedSections == 1) "section is" else "sections are"} unavailable. ${if (failedSections == 1) "Its position remains" else "Their positions remain"} in the reading order.")
        if (hasDeferredSections) add("Additional sections load as you select them.")
        else if (detail.truncated) add("Only part of the publication was loaded; some sections may be unavailable.")
    }.joinToString(" ")
    ReaderHeader(
        title = detail.summary.title,
        author = detail.summary.authors.joinToString(", "),
        details = if (detail.summary.sectionStreamKnown) "${detail.availableChapterCount} / ${detail.summary.chapterCount} chapters available"
            else "${detail.availableChapterCount} chapters available · total unknown",
        summary = detail.summary.summary,
        colors = colors,
        onBack = onBack,
        onBookActions = onBookActions,
        onShowContents = onShowContents,
        onShowSettings = onShowSettings,
        onShowHighlights = onShowHighlights,
        onListen = onListen,
        progressControls = progressControls,
        cover = { modifier ->
            BookCover(
                detail.summary, modifier, colors.track, colors.accent,
                readingPresentation = null,
                badgeBackgroundColor = colors.controls,
                badgeProgressColor = colors.accent,
                badgeCheckColor = colors.controls,
            )
        },
        notice = notice,
        saveAction = {
            OnboardingTooltip(
                visible = showBookListTip,
                text = "Save adds this book to your personal My Books list. Remove takes it out again.",
                onDismissed = onBookListTipDismissed,
            ) {
                ReaderSaveAction(isSaved, onToggleSaved)
            }
        },
    )
}

@Composable
internal fun ReaderHeader(
    title: String,
    author: String,
    details: String,
    summary: String?,
    colors: ReaderColors,
    onBack: () -> Unit,
    onShowContents: () -> Unit,
    onShowSettings: () -> Unit,
    onShowHighlights: () -> Unit,
    onListen: () -> Unit,
    progressControls: @Composable () -> Unit,
    cover: @Composable (Modifier) -> Unit,
    onBookActions: (() -> Unit)? = null,
    notice: String = "",
    saveAction: @Composable () -> Unit = {},
) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        ReaderControlCards(title, colors, onBack, onBookActions, onShowContents, onShowSettings, onShowHighlights, onListen, progressControls, saveAction)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.Top) {
            cover(Modifier.size(width = 88.dp, height = 124.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(title, style = MaterialTheme.typography.headlineMedium, color = colors.text, fontWeight = FontWeight.Bold)
                Text("by ${author.ifBlank { "Unknown author" }}", style = MaterialTheme.typography.bodyLarge, color = colors.muted)
                Text(details, style = MaterialTheme.typography.labelLarge, color = colors.muted)
            }
        }
        summary?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = colors.muted) }
        if (notice.isNotEmpty()) ReaderNotice(notice, colors)
    }
}

@Composable
internal fun ReaderSettingsSheet(preferences: ReaderPreferences, onFontSizeChanged: (Float) -> Unit, onLineHeightChanged: (Float) -> Unit, onThemeChanged: (ReaderTheme) -> Unit, onParagraphAlignmentChanged: (ParagraphAlignment) -> Unit, onDismiss: () -> Unit, onFontChanged: ((ReaderFont) -> Unit)? = null) {
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 18.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Reader", modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            BackCloseButton(onClick = onDismiss, close = true)
        }
        ReaderSettingsControls(preferences, onFontSizeChanged, onLineHeightChanged, onThemeChanged, onParagraphAlignmentChanged)
        if (onFontChanged != null) {
            Text("Font", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ReaderFont.entries.forEach { font ->
                    val label = when (font) {
                        ReaderFont.System -> "System"
                        ReaderFont.Serif -> "Serif"
                        ReaderFont.SansSerif -> "Sans serif"
                    }
                    FilterChip(preferences.fontFamily == font, { onFontChanged(font) }, label = { Text(label) }, colors = readerSettingChipColors())
                }
            }
        }
        Spacer(Modifier.height(8.dp))
    }
}

/** Settings presentation shared by the sheet and the bundled tutorial example. */
@Composable
internal fun ReaderSettingsControls(
    preferences: ReaderPreferences,
    onFontSizeChanged: (Float) -> Unit,
    onLineHeightChanged: (Float) -> Unit,
    onThemeChanged: (ReaderTheme) -> Unit,
    onParagraphAlignmentChanged: (ParagraphAlignment) -> Unit,
) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(18.dp)) {
        SettingHeader("Font size", "${preferences.fontSizeSp.roundToInt()}sp"); Slider(preferences.fontSizeSp, onFontSizeChanged, valueRange = 14f..28f, steps = 13)
        SettingHeader("Line height", "${preferences.lineHeightMultiplier.formatOneDecimal()}x"); Slider(preferences.lineHeightMultiplier, onLineHeightChanged, valueRange = 1.2f..2.0f, steps = 7)
        Text("Theme", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) { ReaderTheme.entries.forEach { theme -> FilterChip(preferences.theme == theme, { onThemeChanged(theme) }, label = { Text(theme.label) }, modifier = Modifier.heightIn(min = 48.dp), colors = readerSettingChipColors()) } }
        Text("Text alignment", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) { ParagraphAlignment.entries.forEach { alignment -> FilterChip(preferences.paragraphAlignment == alignment, { onParagraphAlignmentChanged(alignment) }, label = { Text(alignment.name) }, modifier = Modifier.heightIn(min = 48.dp), colors = readerSettingChipColors()) } }
    }
}

@Composable
private fun readerSettingChipColors() = FilterChipDefaults.filterChipColors(
    containerColor = MaterialTheme.colorScheme.secondaryContainer,
    labelColor = MaterialTheme.colorScheme.onSecondaryContainer,
    selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
    selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
)

@Composable
internal fun ReaderContentsSheet(chapters: List<BookChapter>, currentChapterIndex: Int, colors: ReaderColors, onDismiss: () -> Unit, onChapterSelected: (Int) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Contents", modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            BackCloseButton(onClick = onDismiss, close = true)
        }
        Text(if (chapters.size == 1) "1 chapter" else "${chapters.size} chapters", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (chapters.isEmpty()) Text("No chapters are available on this device.", color = MaterialTheme.colorScheme.onSurfaceVariant) else LazyColumn(Modifier.fillMaxWidth().heightIn(max = 520.dp), verticalArrangement = Arrangement.spacedBy(6.dp), contentPadding = PaddingValues(bottom = 18.dp)) { itemsIndexed(chapters, key = { _, chapter -> chapter.reference.coordinate }) { index, chapter -> ReaderContentsItem(chapter, index == currentChapterIndex, colors) { onChapterSelected(index) } } }
    }
}
@Composable internal fun ReaderContentsItem(chapter: BookChapter, selected: Boolean, colors: ReaderColors, onClick: () -> Unit) { Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(if (selected) colors.track else Color.Transparent).clickable(enabled = chapter.available, onClick = onClick).padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) { Text(chapter.title, style = MaterialTheme.typography.titleMedium, color = if (selected) colors.accent else colors.text, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis); if (!chapter.available) Text("Not saved on this device", style = MaterialTheme.typography.labelSmall, color = colors.muted); chapter.summary?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = colors.muted, maxLines = 2, overflow = TextOverflow.Ellipsis) } } }

/** Collapsible preorder list; indentation is bounded, but accessibility retains the true level. */
@Composable
internal fun ReaderOutlineContentsSheet(
    entries: List<ReaderOutlineEntry>, activeKeys: Set<String>, expandedKeys: Set<String>, structureKnown: Boolean,
    colors: ReaderColors, onDismiss: () -> Unit, onToggleDivision: (String) -> Unit,
    sectionCount: Int = entries.count { !it.isDivision }, localGroupsOnly: Boolean = false, onEntrySelected: (String) -> Unit,
) {
    val visibleEntries = visibleReaderContents(entries, expandedKeys)
    val parents = entries.mapNotNullTo(mutableSetOf()) { it.parentKey }
    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Contents", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            BackCloseButton(onClick = onDismiss, close = true)
        }
        Text(if (structureKnown) "$sectionCount sections" else "Complete section count unavailable", color = colors.muted)
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 520.dp), verticalArrangement = Arrangement.spacedBy(6.dp), contentPadding = PaddingValues(bottom = 18.dp)) {
            items(visibleEntries, key = { it.occurrenceKey }) { entry ->
                val selected = entry.occurrenceKey in activeKeys
                Row(Modifier.fillMaxWidth().padding(start = (entry.depth.coerceIn(0, 5) * 14).dp)
                    .clip(RoundedCornerShape(8.dp)).background(if (selected) colors.track else Color.Transparent),
                    verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).clickable {
                        if (entry.isDivision && entry.chapterIndex == null && entry.occurrenceKey in parents && localGroupsOnly) {
                            onToggleDivision(entry.occurrenceKey)
                        } else onEntrySelected(entry.occurrenceKey)
                    }
                        .semantics { contentDescription = "${if (entry.isDivision) "Division" else "Section"}, level ${entry.depth + 1}, ${entry.title}" }
                        .padding(horizontal = 12.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(entry.title, style = if (entry.isDivision) MaterialTheme.typography.titleLarge else MaterialTheme.typography.titleMedium,
                            color = if (selected) colors.accent else colors.text, fontWeight = if (entry.isDivision) FontWeight.Bold else FontWeight.Medium)
                        entry.diagnostic?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = colors.muted) }
                    }
                    if (entry.occurrenceKey in parents) {
                        val expanded = entry.occurrenceKey in expandedKeys
                        TextButton(onClick = { onToggleDivision(entry.occurrenceKey) },
                            modifier = Modifier.semantics { contentDescription = "${if (expanded) "Collapse" else "Expand"} ${entry.title}" }) {
                            Text(if (expanded) "Collapse" else "Expand")
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun ReaderDivision(entry: ReaderOutlineEntry, preferences: ReaderPreferences, colors: ReaderColors) {
    val scale = when (entry.depth) { 0 -> 1.65f; 1 -> 1.45f; else -> 1.25f }
    Column(Modifier.fillMaxWidth().padding(vertical = 36.dp).semantics { heading() },
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(24.dp)) {
        HorizontalDivider(Modifier.width(64.dp), color = colors.muted)
        Text(entry.title, style = when (entry.depth) {
            0 -> MaterialTheme.typography.headlineLarge
            1 -> MaterialTheme.typography.headlineMedium
            else -> MaterialTheme.typography.headlineSmall
        }, fontSize = (preferences.fontSizeSp * scale).sp,
            fontFamily = readerTextStyle(preferences).fontFamily,
            lineHeight = (preferences.fontSizeSp * scale * preferences.lineHeightMultiplier).sp, color = colors.text, fontWeight = FontWeight.Bold,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        entry.diagnostic?.let { Text(it, color = colors.muted, textAlign = androidx.compose.ui.text.style.TextAlign.Center) }
    }
}

private fun Float.formatOneDecimal(): String = ((this * 10f).roundToInt() / 10f).toString()
private val ReaderTheme.label: String get() = when (this) { ReaderTheme.Paper -> "Paper"; ReaderTheme.Sepia -> "Sepia"; ReaderTheme.Night -> "Night" }
