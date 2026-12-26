package com.example.data

import android.graphics.Bitmap
import android.graphics.Rect
import com.example.core.OnDeviceText
import com.example.core.SubtitleShape
import kotlin.math.sqrt

/**
 * Detects persistent watermarks inside the scan zone.
 *
 * Any subtitle, logo, or graphic whose appearance stays the same for 15 continuous seconds or
 * more—even if it moves around within the scan zone—is classified as a watermark for the current
 * video and ignored so it is never translated again.
 *
 * Matching works across three position-independent signals:
 *  1. Outlined lettering / logo shape ([SubtitleShape.similarityEvenIfMoved]) — works for any language
 *     or unread graphic, static or moving.
 *  2. Normalized visual patch correlation (zero-mean unit-norm 16x8 luminance patch) — catches
 *     non-outlined/colored moving watermark images.
 *  3. Normalized OCR text fingerprint ([OnDeviceText.fingerprint]) — catches legible plain-text
 *     watermarks moving across the scan zone.
 */
class WatermarkDetector(
    private val watermarkDurationMs: Long = WATERMARK_DURATION_MS,
) {
    private class Entry(
        var shape: SubtitleShape?,
        var textFingerprint: String?,
        var visualPatch: FloatArray?,
        val firstSeenMs: Long,
        var lastSeenMs: Long,
    )

    private val candidates = ArrayDeque<Entry>()
    private val confirmed = ArrayDeque<Entry>()
    private var lastObserved: Entry? = null

    @Synchronized
    fun isConfirmed(
        shape: SubtitleShape?,
        textFingerprint: String?,
        visualPatch: FloatArray?,
    ): Boolean = confirmed.any { matches(it, shape, textFingerprint, visualPatch) }

    /**
     * Records an observation of what is currently in the scan zone.
     * Returns true if the item is already a confirmed watermark OR just reached the 15-second
     * continuous-presence threshold and was promoted to a watermark.
     */
    @Synchronized
    fun observeAndCheck(
        shape: SubtitleShape?,
        reading: SubtitleReading?,
        visualPatch: FloatArray?,
        nowMs: Long,
        maxGapMs: Long,
    ): Boolean {
        val textFp = reading?.takeIf { it.isLegible }
            ?.text
            ?.let(OnDeviceText::fingerprint)
            ?.takeIf { it.length >= MIN_TEXT_FINGERPRINT_LENGTH }

        if (shape == null && textFp == null && visualPatch == null) {
            return false
        }

        // 1. Check already-confirmed watermarks (even if moved anywhere in the scan zone).
        val existingWatermark = confirmed.firstOrNull { matches(it, shape, textFp, visualPatch) }
        if (existingWatermark != null) {
            existingWatermark.lastSeenMs = nowMs
            // Move to front (LRU) and fill in any previously missing descriptor for stronger matching.
            confirmed.remove(existingWatermark)
            if (existingWatermark.shape == null && shape != null) existingWatermark.shape = shape
            if (existingWatermark.textFingerprint == null && textFp != null) existingWatermark.textFingerprint = textFp
            if (existingWatermark.visualPatch == null && visualPatch != null) existingWatermark.visualPatch = visualPatch
            confirmed.addFirst(existingWatermark)
            lastObserved = existingWatermark
            return true
        }

        // 2. Drop candidates that have been absent longer than the allowed gap.
        val effectiveMaxGap = maxGapMs.coerceAtLeast(MIN_GAP_MS)
        candidates.removeAll { nowMs - it.lastSeenMs > effectiveMaxGap || nowMs < it.lastSeenMs }

        // 3. Match against active candidates.
        val candidate = candidates.firstOrNull { matches(it, shape, textFp, visualPatch) }
        if (candidate != null) {
            candidate.lastSeenMs = nowMs
            if (candidate.shape == null && shape != null) candidate.shape = shape
            if (candidate.textFingerprint == null && textFp != null) candidate.textFingerprint = textFp
            if (candidate.visualPatch == null && visualPatch != null) candidate.visualPatch = visualPatch

            if (nowMs - candidate.firstSeenMs >= watermarkDurationMs) {
                candidates.remove(candidate)
                confirmed.addFirst(candidate)
                while (confirmed.size > MAX_CONFIRMED) confirmed.removeLast()
                lastObserved = candidate
                return true
            }
            lastObserved = candidate
            return false
        }

        // 4. Start tracking a new candidate.
        val created = Entry(
            shape = shape,
            textFingerprint = textFp,
            visualPatch = visualPatch,
            firstSeenMs = nowMs,
            lastSeenMs = nowMs,
        )
        candidates.addFirst(created)
        while (candidates.size > MAX_CANDIDATES) candidates.removeLast()
        lastObserved = created
        return false
    }

    /** Clears the active still-frame reference when nothing readable is currently in the scan zone. */
    @Synchronized
    fun clearLastObserved() {
        lastObserved = null
    }

    /**
     * Advances the timer for an unchanged frame where the pixels stayed identical.
     * Returns true if the active candidate just reached [watermarkDurationMs] (or is already confirmed).
     */
    @Synchronized
    fun promoteIfStill(nowMs: Long, maxGapMs: Long): Boolean {
        val current = lastObserved ?: return false
        val effectiveMaxGap = maxGapMs.coerceAtLeast(MIN_GAP_MS)
        if (nowMs < current.lastSeenMs || nowMs - current.lastSeenMs > effectiveMaxGap) {
            lastObserved = null
            return false
        }
        current.lastSeenMs = nowMs
        if (confirmed.contains(current)) return true
        if (candidates.contains(current) && nowMs - current.firstSeenMs >= watermarkDurationMs) {
            candidates.remove(current)
            confirmed.addFirst(current)
            while (confirmed.size > MAX_CONFIRMED) confirmed.removeLast()
            return true
        }
        return false
    }

    @Synchronized
    fun reset() {
        candidates.clear()
        confirmed.clear()
        lastObserved = null
    }

    @Synchronized
    fun confirmedCount(): Int = confirmed.size

    private fun matches(
        entry: Entry,
        shape: SubtitleShape?,
        textFp: String?,
        visualPatch: FloatArray?,
    ): Boolean {
        val es = entry.shape
        if (es != null && shape != null) {
            return es.similarityEvenIfMoved(shape) != null
        }

        val ep = entry.visualPatch
        if (ep != null && visualPatch != null && patchSimilarity(ep, visualPatch) >= MIN_PATCH_CORRELATION) {
            return true
        }

        val et = entry.textFingerprint
        if (et != null && textFp != null) {
            val tolerance = if (minOf(et.length, textFp.length) < 8) 0.08f else 0.12f
            return OnDeviceText.isSameLine(et, textFp, tolerance = tolerance)
        }

        return false
    }

    companion object {
        const val WATERMARK_DURATION_MS = 15_000L
        private const val MIN_GAP_MS = 2_500L
        private const val MAX_CANDIDATES = 8
        private const val MAX_CONFIRMED = 50
        private const val MIN_TEXT_FINGERPRINT_LENGTH = 2

        private const val PATCH_W = 16
        private const val PATCH_H = 8
        private const val PATCH_SIZE = PATCH_W * PATCH_H
        private const val MIN_PATCH_STDDEV = 6.0f
        private const val MIN_PATCH_CORRELATION = 0.88f

        /**
         * Builds a position-independent zero-mean unit-norm 16x8 luminance patch from [bounds]
         * inside [frame] using direct pixel sampling (safe in both Android runtime and Robolectric).
         * Returns null when the region is empty or too uniform to represent a real watermark image.
         */
        fun computeVisualPatch(frame: Bitmap, bounds: Rect?): FloatArray? {
            if (bounds == null || frame.width < 2 || frame.height < 2) return null
            val left = bounds.left.coerceIn(0, frame.width - 1)
            val top = bounds.top.coerceIn(0, frame.height - 1)
            val right = bounds.right.coerceIn(left + 1, frame.width)
            val bottom = bounds.bottom.coerceIn(top + 1, frame.height)
            val regionW = right - left
            val regionH = bottom - top
            if (regionW < 4 || regionH < 4) return null

            val raw = FloatArray(PATCH_SIZE)
            var sum = 0.0
            for (py in 0 until PATCH_H) {
                val srcY = (top + ((py + 0.5f) * regionH / PATCH_H).toInt()).coerceIn(top, bottom - 1)
                for (px in 0 until PATCH_W) {
                    val srcX = (left + ((px + 0.5f) * regionW / PATCH_W).toInt()).coerceIn(left, right - 1)
                    val pixel = frame.getPixel(srcX, srcY)
                    val r = (pixel shr 16) and 0xFF
                    val g = (pixel shr 8) and 0xFF
                    val b = pixel and 0xFF
                    val luma = ((r * 77 + g * 150 + b * 29) shr 8).toFloat()
                    raw[py * PATCH_W + px] = luma
                    sum += luma
                }
            }

            val mean = (sum / PATCH_SIZE).toFloat()
            var sqSum = 0.0
            for (i in 0 until PATCH_SIZE) {
                val centered = raw[i] - mean
                raw[i] = centered
                sqSum += (centered * centered).toDouble()
            }
            val stdDev = sqrt(sqSum / PATCH_SIZE).toFloat()
            if (stdDev < MIN_PATCH_STDDEV) return null

            val norm = sqrt(sqSum).toFloat()
            if (!norm.isFinite() || norm <= 0f) return null
            for (i in 0 until PATCH_SIZE) {
                raw[i] /= norm
            }
            return raw
        }

        fun patchSimilarity(a: FloatArray, b: FloatArray): Float {
            if (a.size != b.size || a.isEmpty()) return 0f
            var dot = 0f
            for (i in a.indices) {
                dot += a[i] * b[i]
            }
            return dot
        }
    }
}
