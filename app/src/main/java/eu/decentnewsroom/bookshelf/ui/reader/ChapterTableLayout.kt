package eu.decentnewsroom.bookshelf.ui.reader

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.semantics.CollectionInfo
import androidx.compose.ui.semantics.CollectionItemInfo
import androidx.compose.ui.semantics.collectionInfo
import androidx.compose.ui.semantics.collectionItemInfo
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import eu.decentnewsroom.bookshelf.data.rendering.ChapterTableCell
import eu.decentnewsroom.bookshelf.ui.theme.ReaderColors

private data class TablePlacement(
    val cell: ChapterTableCell,
    val row: Int,
    val column: Int,
    val rowSpan: Int,
)

@Composable
internal fun ChapterTableLayout(
    rows: List<List<ChapterTableCell>>,
    colors: ReaderColors,
    content: @Composable (columnIndex: Int, cell: ChapterTableCell) -> Unit,
) {
    val cells = remember(rows) { placeTableCells(rows) }
    val columns = remember(cells) { cells.maxOf { it.column + it.cell.columns } }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val columnWidth = (maxWidth / columns).coerceIn(112.dp, 280.dp)
        SubcomposeLayout(
            Modifier.horizontalScroll(rememberScrollState()).semantics {
                collectionInfo = CollectionInfo(rows.size, columns)
            },
        ) { constraints ->
            val width = columnWidth.roundToPx().coerceIn(1, (MAX_GRID_WIDTH_PX / columns).coerceAtLeast(1))
            val contentWidth = (columns * width).coerceAtLeast(constraints.minWidth)
            val placeables = subcompose("cells") {
                cells.forEachIndexed { index, item ->
                    Column(
                        Modifier.semantics {
                            collectionItemInfo = CollectionItemInfo(item.row, item.rowSpan, item.column, item.cell.columns)
                            if (item.cell.isHeader) heading()
                        }.padding(8.dp),
                    ) { content(index, item.cell) }
                }
            }.mapIndexed { index, measurable ->
                measurable.measure(Constraints.fixedWidth(cells[index].cell.columns * width))
            }
            val rowHeights = IntArray(rows.size) { 16.dp.roundToPx() }
            cells.forEachIndexed { index, item ->
                if (item.rowSpan == 1) rowHeights[item.row] = maxOf(rowHeights[item.row], placeables[index].height)
            }
            cells.forEachIndexed { index, item ->
                if (item.rowSpan > 1) {
                    val end = item.row + item.rowSpan
                    val currentHeight = (item.row until end).sumOf { rowHeights[it] }
                    rowHeights[end - 1] += (placeables[index].height - currentHeight).coerceAtLeast(0)
                }
            }
            val rowOffsets = IntArray(rows.size + 1)
            rowHeights.forEachIndexed { index, height -> rowOffsets[index + 1] = rowOffsets[index] + height }
            val height = rowOffsets.last().coerceAtLeast(constraints.minHeight)
            val grid = subcompose("grid") {
                Canvas(Modifier) {
                    cells.forEach { item ->
                        val top = Offset((item.column * width).toFloat(), rowOffsets[item.row].toFloat())
                        val size = Size(
                            (item.cell.columns * width).toFloat(),
                            (rowOffsets[item.row + item.rowSpan] - rowOffsets[item.row]).toFloat(),
                        )
                        if (item.cell.isHeader) drawRect(colors.accent.copy(alpha = 0.12f), top, size)
                        drawRect(colors.muted.copy(alpha = 0.4f), top, size, style = Stroke(1.dp.toPx()))
                    }
                }
            }.single().measure(Constraints.fitPrioritizingWidth(contentWidth, contentWidth, height, height))
            layout(contentWidth, height) {
                grid.place(0, 0)
                placeables.forEachIndexed { index, placeable ->
                    val item = cells[index]
                    placeable.place(item.column * width, rowOffsets[item.row])
                }
            }
        }
    }
}

private fun placeTableCells(rows: List<List<ChapterTableCell>>): List<TablePlacement> = buildList {
    val occupiedUntil = mutableMapOf<Int, Int>()
    rows.forEachIndexed { rowIndex, row ->
        var column = 0
        row.forEach { cell ->
            val rowSpan = if (cell.rows == 0) rows.size - rowIndex else cell.rows.coerceAtMost(rows.size - rowIndex)
            // Advance past any cells carried into this row by a rowspan.
            var collision = (column until column + cell.columns).firstOrNull { (occupiedUntil[it] ?: 0) > rowIndex }
            while (collision != null) {
                column = collision + 1
                collision = (column until column + cell.columns).firstOrNull { (occupiedUntil[it] ?: 0) > rowIndex }
            }
            add(TablePlacement(cell, rowIndex, column, rowSpan))
            if (rowSpan > 1) {
                (column until column + cell.columns).forEach { occupiedUntil[it] = rowIndex + rowSpan }
            }
            column += cell.columns
        }
    }
}

private const val MAX_GRID_WIDTH_PX = 64_000
