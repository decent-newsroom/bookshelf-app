package eu.decentnewsroom.bookshelf.ui.epub

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.MenuBook
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import eu.decentnewsroom.bookshelf.data.epub.EpubTocItem
import eu.decentnewsroom.bookshelf.ui.components.BackCloseButton
import eu.decentnewsroom.bookshelf.ui.components.SecondaryButton
import eu.decentnewsroom.bookshelf.ui.reader.ReaderMenuCard
import eu.decentnewsroom.bookshelf.ui.theme.ReaderColors
import kotlin.math.roundToInt

@Composable
internal fun EpubBarVisibility(visible: Boolean, atTop: Boolean, content: @Composable () -> Unit) {
    val direction = if (atTop) -1 else 1
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(160)) + slideInVertically(tween(160)) { direction * it },
        exit = fadeOut(tween(140)) + slideOutVertically(tween(140)) { direction * it },
    ) { content() }
}

@Composable
private fun EpubControlBar(colors: ReaderColors, content: @Composable RowScope.() -> Unit) {
    val inset = if (LocalConfiguration.current.screenHeightDp < 420) 2.dp else 6.dp
    Box(Modifier.fillMaxWidth().background(colors.background).padding(horizontal = 12.dp, vertical = inset)) {
        ReaderMenuCard(colors) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = inset),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
                content = content,
            )
        }
    }
}

@Composable
internal fun EpubReaderHeader(
    title: String,
    contentsEnabled: Boolean,
    colors: ReaderColors,
    onBack: () -> Unit,
    onContents: () -> Unit,
) {
    EpubControlBar(colors) {
        BackCloseButton(onClick = onBack)
        Text(
            title,
            modifier = Modifier.weight(1f).semantics { heading() },
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        // Reserve room for the title alongside the scaled label and fixed button padding.
        val labelFits = LocalConfiguration.current.screenWidthDp.dp >= 144.dp + 170.dp * LocalDensity.current.fontScale
        if (labelFits) {
            SecondaryButton(onClick = onContents, enabled = contentsEnabled, modifier = Modifier.heightIn(min = 48.dp)) {
                Text("Contents", fontWeight = FontWeight.SemiBold, maxLines = 1)
            }
        } else {
            FilledTonalIconButton(onClick = onContents, enabled = contentsEnabled, modifier = Modifier.size(48.dp)) {
                Icon(Icons.Outlined.MenuBook, "Contents")
            }
        }
    }
}

@Composable
internal fun EpubReaderFooter(
    ready: Boolean,
    progress: Double?,
    chapterTitle: String?,
    contentsEnabled: Boolean,
    colors: ReaderColors,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onContents: () -> Unit,
) {
    val fraction = progress?.takeIf { it.isFinite() }?.coerceIn(0.0, 1.0)
    EpubControlBar(colors) {
        FilledTonalIconButton(onClick = onPrevious, enabled = ready, modifier = Modifier.size(48.dp)) {
            Icon(Icons.AutoMirrored.Outlined.KeyboardArrowLeft, "Previous page", Modifier.size(28.dp))
        }
        Column(
            Modifier.weight(1f).clip(RoundedCornerShape(8.dp))
                .clickable(enabled = contentsEnabled, role = Role.Button, onClickLabel = "Open contents", onClick = onContents)
                .heightIn(min = 48.dp).padding(horizontal = 4.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    chapterTitle ?: if (fraction == null && contentsEnabled) "Contents" else "Reading progress",
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (fraction != null) {
                    Text("${(fraction * 100).roundToInt()}%", color = colors.accent,
                        style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                }
            }
            if (fraction != null) {
                LinearProgressIndicator(
                    progress = { fraction.toFloat() },
                    modifier = Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(50)),
                    color = colors.accent,
                    trackColor = colors.track,
                )
            }
        }
        FilledTonalIconButton(onClick = onNext, enabled = ready, modifier = Modifier.size(48.dp)) {
            Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, "Next page", Modifier.size(28.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun EpubContentsSheet(
    entries: List<EpubTocItem>,
    currentIndex: Int,
    colors: ReaderColors,
    onDismiss: () -> Unit,
    onSelect: (Int) -> Unit,
) {
    var collapsed by remember(entries) { mutableStateOf(emptySet<Int>()) }
    val visible = remember(entries, collapsed) {
        // Keep original positions as keys. Different sections can refer to the same resource.
        buildList {
            var hiddenBelow = Int.MAX_VALUE
            entries.forEachIndexed { index, entry ->
                if (entry.depth <= hiddenBelow) {
                    add(index)
                    hiddenBelow = if (index in collapsed) entry.depth else Int.MAX_VALUE
                }
            }
        }
    }
    val count = remember(entries) { entries.count { it.href != null } }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = colors.controls,
        contentColor = colors.text,
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Contents", Modifier.semantics { heading() },
                        style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                    Text(if (count == 1) "1 section" else "$count sections",
                        style = MaterialTheme.typography.bodyMedium, color = colors.muted)
                }
                BackCloseButton(onClick = onDismiss, close = true)
            }
            LazyColumn(
                modifier = Modifier.fillMaxWidth().heightIn(max = 520.dp),
                state = rememberLazyListState(initialFirstVisibleItemIndex = currentIndex.coerceAtLeast(0)),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                contentPadding = PaddingValues(bottom = 18.dp),
            ) {
                items(visible, key = { it }) { index ->
                    val entry = entries[index]
                    EpubContentsRow(
                        entry = entry,
                        current = currentIndex == index,
                        hasChildren = (entries.getOrNull(index + 1)?.depth ?: -1) > entry.depth,
                        expanded = index !in collapsed,
                        colors = colors,
                        onToggle = { collapsed = if (index in collapsed) collapsed - index else collapsed + index },
                        onSelect = { onSelect(index) },
                    )
                }
            }
        }
    }
}

@Composable
private fun EpubContentsRow(
    entry: EpubTocItem,
    current: Boolean,
    hasChildren: Boolean,
    expanded: Boolean,
    colors: ReaderColors,
    onToggle: () -> Unit,
    onSelect: () -> Unit,
) {
    val toggleLabel = if (expanded) "Collapse" else "Expand"
    val groupOnly = entry.href == null && hasChildren
    val titleAction = if (entry.href != null) Modifier.clickable(role = Role.Button, onClick = onSelect) else Modifier
    val groupAction = if (groupOnly) {
        Modifier.clickable(role = Role.Button, onClickLabel = toggleLabel, onClick = onToggle)
    } else Modifier
    Row(
        Modifier.fillMaxWidth().padding(start = (entry.depth.coerceIn(0, 5) * 14).dp)
            .clip(RoundedCornerShape(8.dp)).background(if (current) colors.track else Color.Transparent)
            .then(groupAction),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier.weight(1f).then(titleAction).semantics {
                selected = current
                stateDescription = "Level ${entry.depth + 1}"
                if (hasChildren) heading()
            }.heightIn(min = 48.dp).padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (current) Icon(Icons.Outlined.MenuBook, null, Modifier.size(20.dp), tint = colors.accent)
            Text(
                entry.title,
                style = MaterialTheme.typography.titleMedium,
                color = if (current) colors.accent else colors.text,
                fontWeight = if (current || hasChildren) FontWeight.Bold else FontWeight.Medium,
            )
        }
        if (hasChildren) {
            val arrow = if (expanded) Icons.Outlined.KeyboardArrowDown else Icons.AutoMirrored.Outlined.KeyboardArrowRight
            if (groupOnly) {
                Icon(arrow, null, Modifier.padding(12.dp), tint = colors.muted)
            } else {
                IconButton(onClick = onToggle) {
                    Icon(arrow, "$toggleLabel ${entry.title}", tint = colors.muted)
                }
            }
        }
    }
}
