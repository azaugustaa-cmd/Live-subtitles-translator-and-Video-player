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

    private val tightBox: IntArray by lazy {
        var minC = COLUMNS
        var maxC = -1
        var minR = ROWS
        var maxR = -1
        for (i in cells.indices) {
            if (cells[i] <= FILLED) continue
            val c = i % COLUMNS
            val r = i / COLUMNS
            if (c < minC) minC = c
            if (c > maxC) maxC = c
            if (r < minR) minR = r
            if (r > maxR) maxR = r
        }
        intArrayOf(minC, maxC, minR, maxR)
    }

    /**
     * How alike two pictures of the same line or watermark are, from 0 to 1, even if it has
     * moved to a different position inside the scan zone.
     */
    fun similarityEvenIfMoved(other: SubtitleShape): Float? {
        similarityIfSameLine(other)?.let { return it }
        if (!isPresent || !other.isPresent) return null

        val a = tightBox
        val b = other.tightBox
        val aW = a[1] - a[0] + 1
        val aH = a[3] - a[2] + 1
        val bW = b[1] - b[0] + 1
        val bH = b[3] - b[2] + 1
        if (aW <= 0 || aH <= 0 || bW <= 0 || bH <= 0) return null
        if (kotlin.math.abs(aW - bW) > MAX_PATCH_SIZE_DIFF_COLS) return null
        if (kotlin.math.abs(aH - bH) > MAX_PATCH_SIZE_DIFF_ROWS) return null

        val sumA = cells.sum()
        val sumB = other.cells.sum()
        val smallest = minOf(sumA, sumB)
        if (smallest <= 0f) return null

        var best: Float? = null
        val maxDy = MAX_SHIFT_SEARCH_ROWS
        val maxDx = MAX_SHIFT_SEARCH_COLS
        for (dy in -maxDy..maxDy) {
            for (dx in -maxDx..maxDx) {
                var shared = 0f
                var combined = 0f
                val startR = minOf(0, dy)
                val endR = maxOf(aH, bH + dy)
                val startC = minOf(0, dx)
                val endC = maxOf(aW, bW + dx)
                for (r in startR until endR) {
                    val ar = a[2] + r
                    val br = b[2] + r - dy
                    val aRowValid = ar in a[2]..a[3]
                    val bRowValid = br in b[2]..b[3]
                    if (!aRowValid && !bRowValid) continue
                    for (c in startC until endC) {
                        val ac = a[0] + c
                        val bc = b[0] + c - dx
                        val va = if (aRowValid && ac in a[0]..a[1]) cells[ar * COLUMNS + ac] else 0f
                        val vb = if (bRowValid && bc in b[0]..b[1]) other.cells[br * COLUMNS + bc] else 0f
                        if (va <= 0f && vb <= 0f) continue
                        shared += minOf(va, vb)
                        combined += maxOf(va, vb)
                    }
                }
                if (combined <= 0f) continue
                val similarity = shared / combined
                val isContained = shared / smallest >= CONTAINED && similarity >= MIN_SIMILARITY_IF_CONTAINED
                val match = similarity >= SIMILAR || isContained
                if (match && (best == null || similarity > best)) {
                    best = similarity
                }
            }
        }
        return best
    }

    companion object {
        // Different lines reached at most 0.54 and 0.92.
        private const val SIMILAR = 0.6f
        private const val CONTAINED = 0.95f
        private const val MIN_SIMILARITY_IF_CONTAINED = 0.25f

        private const val COLUMNS = 160
        private const val ROWS = 20
        private const val FILLED = 0.12f
        private const val MAX_PATCH_SIZE_DIFF_COLS = 3
        private const val MAX_PATCH_SIZE_DIFF_ROWS = 2
        private const val MAX_SHIFT_SEARCH_COLS = 2
        private const val MAX_SHIFT_SEARCH_ROWS = 1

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
