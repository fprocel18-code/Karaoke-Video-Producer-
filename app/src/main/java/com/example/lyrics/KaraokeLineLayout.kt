package com.example.lyrics

import com.example.model.LyricAlignment
import kotlin.math.max

data class WrappedWordPlacement(
    val wordIndex: Int,
    val rowIndex: Int,
    val x: Float,
    val yOffset: Float,
    val width: Float,
    val height: Float
)

data class WrappedLyricLayout(
    val placements: List<WrappedWordPlacement>,
    val rowCount: Int,
    val rowHeight: Float,
    val totalHeight: Float
)

object KaraokeLineLayout {

    /**
     * Arranges measured words into wrapped visual rows so long lines advance downward
     * (rowIndex * rowHeight) instead of resetting x back onto the same Y baseline and
     * overlapping earlier words.
     */
    fun layoutWrappedWords(
        wordWidths: List<Float>,
        wordHeights: List<Float>,
        spaceWidth: Float,
        canvasWidth: Float,
        horizontalMargin: Float,
        alignment: LyricAlignment,
        lineSpacingMultiplier: Float = 1.18f
    ): WrappedLyricLayout {
        if (wordWidths.isEmpty()) {
            return WrappedLyricLayout(
                placements = emptyList(),
                rowCount = 1,
                rowHeight = 0f,
                totalHeight = 0f
            )
        }

        val maxRowWidth = max(60f, canvasWidth - horizontalMargin * 2f)
        val maxWordHeight = wordHeights.maxOrNull()?.coerceAtLeast(1f) ?: 1f
        val rowHeight = maxWordHeight * lineSpacingMultiplier

        data class RowEntry(val wordIndex: Int, val width: Float, val height: Float)

        val rows = mutableListOf<MutableList<RowEntry>>()
        val rowWidths = mutableListOf<Float>()

        var currentRow = mutableListOf<RowEntry>()
        var currentWidth = 0f

        for (idx in wordWidths.indices) {
            val w = wordWidths[idx].coerceAtLeast(0f)
            val h = wordHeights.getOrElse(idx) { maxWordHeight }.coerceAtLeast(1f)
            val neededWithSpace = if (currentRow.isEmpty()) w else currentWidth + spaceWidth + w

            if (currentRow.isNotEmpty() && neededWithSpace > maxRowWidth) {
                rows.add(currentRow)
                rowWidths.add(currentWidth)
                currentRow = mutableListOf(RowEntry(idx, w, h))
                currentWidth = w
            } else {
                currentRow.add(RowEntry(idx, w, h))
                currentWidth = neededWithSpace
            }
        }
        if (currentRow.isNotEmpty()) {
            rows.add(currentRow)
            rowWidths.add(currentWidth)
        }

        val placements = ArrayList<WrappedWordPlacement>(wordWidths.size)
        rows.forEachIndexed { rowIdx, entries ->
            val rw = rowWidths[rowIdx]
            val rowStartX = when (alignment) {
                LyricAlignment.LEFT -> horizontalMargin
                LyricAlignment.CENTER -> ((canvasWidth - rw) / 2f).coerceAtLeast(horizontalMargin)
                LyricAlignment.RIGHT -> (canvasWidth - horizontalMargin - rw).coerceAtLeast(horizontalMargin)
            }
            var xCursor = rowStartX
            val yOffset = rowIdx * rowHeight
            entries.forEach { entry ->
                placements.add(
                    WrappedWordPlacement(
                        wordIndex = entry.wordIndex,
                        rowIndex = rowIdx,
                        x = xCursor,
                        yOffset = yOffset,
                        width = entry.width,
                        height = entry.height
                    )
                )
                xCursor += entry.width + spaceWidth
            }
        }

        return WrappedLyricLayout(
            placements = placements,
            rowCount = rows.size,
            rowHeight = rowHeight,
            totalHeight = rows.size * rowHeight
        )
    }
}
