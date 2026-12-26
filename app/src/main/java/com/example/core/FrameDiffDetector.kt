package com.example.core

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Crops the subtitle region from a video frame and detects visual changes
 * so subtitles are only read when hardcoded subtitle pixels actually change
 * and contain readable contrast (skipping solid/fade-to-black cuts).
 */
object FrameDiffDetector {
    private const val SIGNATURE_W = 48
    private const val SIGNATURE_H = 12
    private const val SIGNATURE_COUNT = SIGNATURE_W * SIGNATURE_H

    // On sample clips a new subtitle changed at least 22 cells by this much.
    private const val CELL_CHANGE = 30
    private const val MIN_CHANGED_CELLS = 5
    /** Smaller pictures are read faster, but below this Chinese and Arabic are often missed. */
    private const val MAX_WIDTH = 1280

    private val scalePaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val pixelBufferLocal = ThreadLocal.withInitial { IntArray(SIGNATURE_COUNT) }

    fun cropSubtitleBand(
        source: Bitmap,
        bandTopPercent: Float,
        bandHeightPercent: Float,
        bandLeftPercent: Float = ScanZoneBounds.DEFAULT_LEFT,
        bandRightPercent: Float = ScanZoneBounds.DEFAULT_RIGHT,
    ): Bitmap {
        val bounds = ScanZoneBounds.fromTopHeightLeftRight(
            top = bandTopPercent,
            height = bandHeightPercent,
            left = bandLeftPercent,
            right = bandRightPercent,
        )
        val srcX = (source.width * bounds.left).toInt().coerceIn(0, source.width - 1)
        val srcW = (source.width * bounds.width).toInt().coerceIn(1, source.width - srcX)
        val srcY = (source.height * bounds.top).toInt().coerceIn(0, source.height - 1)
        val srcH = (source.height * bounds.height).toInt().coerceIn(1, source.height - srcY)

        if (srcW <= MAX_WIDTH) {
            return Bitmap.createBitmap(source, srcX, srcY, srcW, srcH)
        }

        // Crop AND downscale in a single Bitmap allocation to slash peak memory and GC pauses.
        val scale = MAX_WIDTH.toFloat() / srcW.toFloat()
        val targetH = maxOf(1, (srcH * scale).toInt())
        val out = Bitmap.createBitmap(MAX_WIDTH, targetH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val srcRect = Rect(srcX, srcY, srcX + srcW, srcY + srcH)
        val dstRect = Rect(0, 0, MAX_WIDTH, targetH)
        canvas.drawBitmap(source, srcRect, dstRect, scalePaint)
        return out
    }

    /**
     * Computes a compact luminance signature using a single bulk pixel read and thread-local buffer.
     */
    fun computeSignature(bitmap: Bitmap): ByteArray {
        val tiny = Bitmap.createScaledBitmap(bitmap, SIGNATURE_W, SIGNATURE_H, true)
        val pixels = pixelBufferLocal.get() ?: IntArray(SIGNATURE_COUNT)
        tiny.getPixels(pixels, 0, SIGNATURE_W, 0, 0, SIGNATURE_W, SIGNATURE_H)
        if (tiny != bitmap) {
            tiny.recycle()
        }
        val sig = ByteArray(SIGNATURE_COUNT)
        for (i in 0 until SIGNATURE_COUNT) {
            val pixel = pixels[i]
            val r = (pixel shr 16) and 0xFF
            val g = (pixel shr 8) and 0xFF
            val b = pixel and 0xFF
            // Fast integer luma approximation: (77*R + 150*G + 29*B) >> 8
            sig[i] = ((r * 77 + g * 150 + b * 29) shr 8).toByte()
        }
        return sig
    }

    /**
     * Single-pass luminance standard deviation check.
     * Returns false for nearly solid frames (black fades, blank letterbox bars, uniform scenes).
     */
    fun hasReadableContrast(signature: ByteArray, minStdDev: Float = 8f): Boolean {
        val n = signature.size
        if (n == 0) return false
        var sum = 0.0
        var sumSq = 0.0
        for (b in signature) {
            val v = (b.toInt() and 0xFF).toDouble()
            sum += v
            sumSq += v * v
        }
        val mean = sum / n
        val variance = (sumSq / n) - (mean * mean)
        return variance > 0.0 && sqrt(variance) >= minStdDev
    }

    /**
     * Returns normalized difference [0..1] between two luminance signatures.
     */
    fun differenceRatio(previous: ByteArray?, current: ByteArray): Float {
        if (previous == null || previous.size != current.size || current.isEmpty()) return 1f
        var diffSum = 0L
        for (i in current.indices) {
            val a = previous[i].toInt() and 0xFF
            val b = current[i].toInt() and 0xFF
            diffSum += abs(a - b)
        }
        return diffSum.toFloat() / (current.size * 255f)
    }

    /** Also notices a short line appearing over a still scene, which barely moves the average. */
    fun hasMeaningfulChange(previous: ByteArray?, current: ByteArray, threshold: Float = 0.028f): Boolean =
        differenceRatio(previous, current) >= threshold || changedCells(previous, current) >= MIN_CHANGED_CELLS

    private fun changedCells(previous: ByteArray?, current: ByteArray): Int {
        if (previous == null || previous.size != current.size) return 0
        return current.indices.count { i ->
            abs((previous[i].toInt() and 0xFF) - (current[i].toInt() and 0xFF)) > CELL_CHANGE
        }
    }
}
