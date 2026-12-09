package eu.decentnewsroom.bookshelf.ui.components

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Bookmarks
import androidx.compose.material.icons.outlined.Headphones
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarDefaults
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemColors
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import eu.decentnewsroom.bookshelf.ui.BookshelfTab

@Composable
internal fun BookshelfBottomBar(
    selected: BookshelfTab,
    onSelected: (BookshelfTab) -> Unit,
    modifier: Modifier = Modifier,
    containerColor: Color = NavigationBarDefaults.containerColor,
    itemColors: NavigationBarItemColors = NavigationBarItemDefaults.colors(),
) {
    NavigationBar(modifier = modifier, containerColor = containerColor) {
        BookshelfTab.entries.forEach { tab ->
            NavigationBarItem(
                selected = selected == tab,
                onClick = { onSelected(tab) },
                icon = { Icon(tab.icon, contentDescription = tab.label) },
                colors = itemColors,
            )
        }
    }
}

private val BookshelfTab.icon: ImageVector
    get() = when (this) {
        BookshelfTab.Home -> Icons.Outlined.Home
        BookshelfTab.MyBooks -> Icons.Outlined.Bookmarks
        BookshelfTab.Audiobooks -> Icons.Outlined.Headphones
        BookshelfTab.Settings -> Icons.Outlined.Settings
    }

private val BookshelfTab.label: String
    get() = when (this) {
        BookshelfTab.Home -> "Home"
        BookshelfTab.MyBooks -> "My Books"
        BookshelfTab.Audiobooks -> "Audiobooks"
        BookshelfTab.Settings -> "Settings"
    }
