package eu.decentnewsroom.bookshelf.ui.reader

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.MutatePriority
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.gestures.stopScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import eu.decentnewsroom.bookshelf.data.reader.ReaderPublicationId
import eu.decentnewsroom.bookshelf.narration.NarrationControls
import eu.decentnewsroom.bookshelf.ui.BookshelfTab
import eu.decentnewsroom.bookshelf.ui.narration.NarrationStrip
import eu.decentnewsroom.bookshelf.ui.onboarding.OnboardingTooltip
import eu.decentnewsroom.bookshelf.ui.theme.ReaderColors

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ReaderSurface(
    identity: ReaderPublicationId,
    narration: NarrationControls,
    sync: ReaderNarration,
    colors: ReaderColors,
    listState: LazyListState,
    showNavigationMenus: Boolean,
    onShowNavigationMenus: (Boolean) -> Unit,
    selectedTab: BookshelfTab,
    onTabSelected: (BookshelfTab) -> Unit,
    showMenusTip: Boolean = false,
    onDismissMenusTip: () -> Unit = {},
    scrollEnabled: Boolean = true,
    itemSpacing: androidx.compose.ui.unit.Dp = 24.dp,
    menu: @Composable (Modifier) -> Unit,
    content: LazyListScope.() -> Unit,
) {
    LaunchedEffect(showNavigationMenus, listState) {
        if (showNavigationMenus) listState.stopScroll(MutatePriority.PreventUserInput)
    }
    LaunchedEffect(listState, sync) {
        listState.interactionSource.interactions.collect { if (it is DragInteraction.Start) sync.browse() }
    }
    val manualScroll = remember(sync) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput && available.y != 0f) sync.browse()
                return Offset.Zero
            }
        }
    }
    val setMenusVisible by rememberUpdatedState(onShowNavigationMenus)
    BoxWithConstraints(Modifier.fillMaxSize().background(colors.background)) {
        var stripHeightPx by remember(identity) { mutableIntStateOf(0) }
        val stripInset = with(LocalDensity.current) { stripHeightPx.toDp() }
        var bottomNavigationHeightPx by remember { mutableIntStateOf(0) }
        val bottomNavigationHeight = with(LocalDensity.current) { bottomNavigationHeightPx.toDp() }
        val menuMaxHeight = minOf(maxHeight * 0.75f, (maxHeight - bottomNavigationHeight).coerceAtLeast(0.dp))
        OnboardingTooltip(showMenusTip, "Tap anywhere while reading to show menus for navigation and reader settings.", onDismissMenusTip) {
            val readerInput = if (showNavigationMenus) {
                Modifier.focusProperties { canFocus = false }.clearAndSetSemantics {}
            } else {
                Modifier
                    .pointerInput(identity) { detectTapGestures { setMenusVisible(true) } }
                    .semantics {
                        customActions = listOf(CustomAccessibilityAction("Show reader menu") {
                            setMenusVisible(true)
                            true
                        })
                    }
            }
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize().nestedScroll(manualScroll).then(readerInput),
                contentPadding = PaddingValues(start = 22.dp, end = 22.dp, top = 18.dp, bottom = 18.dp + stripInset),
                verticalArrangement = Arrangement.spacedBy(itemSpacing),
                userScrollEnabled = scrollEnabled && !showNavigationMenus,
                content = content,
            )
        }
        val stripMaxHeight = maxHeight * 0.6f
        Box(Modifier.align(Alignment.BottomCenter).onSizeChanged {
            // Opening the menu to choose Listen must not shift the leading line on a short final screen.
            if (!showNavigationMenus) stripHeightPx = it.height
        }) {
            NarrationStrip(
                controls = narration,
                publication = identity,
                sync = sync,
                visible = !showNavigationMenus,
                modifier = Modifier.heightIn(max = stripMaxHeight),
            )
        }
        if (showNavigationMenus) {
            Box(
                Modifier.matchParentSize()
                    .background(Color.Black.copy(alpha = 0.4f))
                    .clickable(interactionSource = null, indication = null, role = Role.Button) {
                        onShowNavigationMenus(false)
                    }
                    .draggable(rememberDraggableState {}, Orientation.Vertical)
                    .semantics { contentDescription = "Dismiss reader menu" },
            )
            menu(Modifier.align(Alignment.TopCenter).heightIn(max = menuMaxHeight))
            ReaderBottomNavigationMenu(
                selectedTab, colors, onTabSelected,
                Modifier.align(Alignment.BottomCenter).onSizeChanged { bottomNavigationHeightPx = it.height },
            )
        }
    }
}
