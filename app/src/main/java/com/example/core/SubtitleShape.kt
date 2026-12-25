package com.example.core

import android.graphics.Bitmap
import android.graphics.Rect

/**
 * The outline of a subtitle's lettering: how much white next to black there is in each cell of a
 * grid over the picture. Subtitles are usually white with a black edge and scenery rarely is, so
 * this finds a line and recognises it again without having to read it, whatever the language.
 *
 * The limits below come from 220 frames of 22 lines over moving scenery. They recognised the same
 * line in 99.6% of pairs and never confused two different lines.
 */
class SubtitleShape private constructor(
    private val cells: FloatArray,
    private val pictureWidth: Int,
    private val pictureHeight: Int,
) {
    /** False for scenery, and for subtitles in other colours or without a black edge. */
    val isPresent: Boolean = cells.count { it > FILLED } >= MIN_FILLED_CELLS

    /** The area of the lettering in the picture. */
    fun bounds(): Rect {
        val bounds = Rect()
        for (i in cells.indices) {
            if (cells[i] <= FILLED) continue
            val column = i % COLUMNS
            val row = i / COLUMNS
            bounds.union(
                Rect(
                    column * pictureWidth / COLUMNS, row * pictureHeight / ROWS,
                    (column + 1) * pictureWidth / COLUMNS, (row + 1) * pictureHeight / ROWS,
                )
            )
        }
        return bounds
    }

    /**
     * How alike two pictures of the same line are, from 0 to 1, or null when they show different
     * lines. Bright scenery behind the words can add a lot of false lettering, so it is also enough
     * when practically all of one is contained in the other.
     */
    fun similarityIfSameLine(other: SubtitleShape): Float? {
        var shared = 0f
        var combined = 0f
        for (i in cells.indices) {
            shared += minOf(cells[i], other.cells[i])
            combined += maxOf(cells[i], other.cells[i])
        }
        val smallest = minOf(cells.sum(), other.cells.sum())
        if (smallest <= 0f) return null
        val similarity = shared / combined
        val isContained = shared / smallest >= CONTAINED && similarity >= MIN_SIMILARITY_IF_CONTAINED
        return similarity.takeIf { it >= SIMILAR || isContained }
    }

    companion object {
        // Different lines reached at most 0.54 and 0.92.
        private const val SIMILAR = 0.6f
        private const val CONTAINED = 0.95f
        private const val MIN_SIMILARITY_IF_CONTAINED = 0.25f

        private const val COLUMNS = 160
        private const val ROWS = 20
        private const val FILLED = 0.12f

        // Sample lines filled at least 31 cells, scenery at most 6.
        private const val MIN_FILLED_CELLS = 18

        fun of(picture: Bitmap): SubtitleShape {
            val width = picture.width
            val height = picture.height
            val pixels = IntArray(width * height)
            picture.getPixels(pixels, 0, width, 0, 0, width, height)

            fun isBlack(x: Int, y: Int): Boolean {
                if (x < 0 || y < 0 || x >= width || y >= height) return false
                val p = pixels[y * width + x]
                return (p shr 16 and 0xFF) < 70 && (p shr 8 and 0xFF) < 70 && (p and 0xFF) < 70
            }

            val near = maxOf(1, Math.round(width * 0.0023f))
            val far = maxOf(2, Math.round(width * 0.004f))
            fun hasBlackEdge(x: Int, y: Int, distance: Int) =
                isBlack(x - distance, y) || isBlack(x + distance, y) || isBlack(x, y - distance) || isBlack(x, y + distance)

            val cells = FloatArray(COLUMNS * ROWS)
            for (y in 0 until height) {
                val row = y * ROWS / height
                for (x in 0 until width) {
                    val p = pixels[y * width + x]
                    if ((p shr 16 and 0xFF) <= 190 || (p shr 8 and 0xFF) <= 190 || (p and 0xFF) <= 190) continue
                    if (hasBlackEdge(x, y, near) || hasBlackEdge(x, y, far)) cells[row * COLUMNS + x * COLUMNS / width]++
                }
            }
            val pixelsPerCell = width.toFloat() * height / cells.size
            for (i in cells.indices) cells[i] /= pixelsPerCell
            return SubtitleShape(cells, width, height)
        }
    }
}
