package com.example.data

import android.graphics.Rect
import com.example.core.OnDeviceText
import com.example.core.TranslationResult

/** How long after it was last seen a line can still be the same one. */
private const val LEGIBLE_WINDOW_MS = 10_000L

/** Illegible lines are only told apart by position, so they are checked again this often. */
private const val ILLEGIBLE_WINDOW_MS = 4_000L

private const val MIN_WIDTH_OVERLAP = 0.8f

/** The reader often finds only part of an illegible line. */
private const val MIN_ILLEGIBLE_WIDTH_OVERLAP = 0.5f

/**
 * Recognises a subtitle that is still on screen. Moving scenery makes each reading of it slightly
 * different, but it stays in the same place.
 */
class RepeatDetector {
    private class Seen(val context: Any, val reading: SubtitleReading, val result: TranslationResult, val atMs: Long)

    private var last: Seen? = null
    private var missedOnce = false

    /** [context] is everything besides the subtitle that affects the result. */
    @Synchronized
    fun find(reading: SubtitleReading, context: Any, nowMs: Long): TranslationResult? {
        val seen = last ?: return null
        if (seen.context != context) return null
        val bothLegible = seen.reading.isLegible && reading.isLegible
        if (bothLegible && !isSameText(seen.reading, reading)) return null
        val minOverlap = if (bothLegible) MIN_WIDTH_OVERLAP else MIN_ILLEGIBLE_WIDTH_OVERLAP
        if (!isSamePlace(seen.reading.bounds, reading.bounds, minOverlap)) return null
        if (!seen.reading.isLegible && reading.isUnclear) {
            missedOnce = false
            return seen.result.takeIf { nowMs - seen.atMs <= ILLEGIBLE_WINDOW_MS }
        }
        if (!bothLegible) return null

        if (nowMs - seen.atMs > LEGIBLE_WINDOW_MS) return null
        last = Seen(context, reading, seen.result, nowMs)
        return seen.result
    }

    @Synchronized
    fun remember(reading: SubtitleReading, context: Any, result: TranslationResult, nowMs: Long) {
        missedOnce = false
        last = if (result.detected) Seen(context, reading, result, nowMs) else null
    }

    /**
     * The reader overlooks illegible lines now and then, so the first time one goes missing it is
     * assumed to be there still.
     */
    @Synchronized
    fun findAfterMiss(context: Any, nowMs: Long): TranslationResult? {
        val seen = last
        if (seen != null && seen.context == context && !seen.reading.isLegible && !missedOnce &&
            nowMs - seen.atMs <= ILLEGIBLE_WINDOW_MS
        ) {
            missedOnce = true
            return seen.result
        }
        last = null
        return null
    }

    @Synchronized
    fun isEmpty(): Boolean = last == null

    @Synchronized
    fun reset() {
        last = null
    }

    companion object {
        /** Whether two readings taken moments apart are of one line. */
        fun isSameLine(a: SubtitleReading, b: SubtitleReading): Boolean = when {
            a.isLegible != b.isLegible -> false
            a.isLegible -> isSamePlace(a.bounds, b.bounds, MIN_WIDTH_OVERLAP) && isSameText(a, b)
            else -> isSamePlace(a.bounds, b.bounds, MIN_ILLEGIBLE_WIDTH_OVERLAP)
        }

        private fun isSameText(a: SubtitleReading, b: SubtitleReading): Boolean = OnDeviceText.isSameLine(
            OnDeviceText.fingerprint(a.text),
            OnDeviceText.fingerprint(b.text),
            tolerance = if (a.isUnclear || b.isUnclear) 0.35f else 0.1f,
        )

        private fun isSamePlace(a: Rect, b: Rect, minOverlap: Float): Boolean {
            val shared = minOf(a.right, b.right) - maxOf(a.left, b.left)
            val combined = maxOf(a.right, b.right) - minOf(a.left, b.left)
            val sharedHeight = minOf(a.bottom, b.bottom) - maxOf(a.top, b.top)
            return combined > 0 && shared >= combined * minOverlap &&
                sharedHeight * 2 >= minOf(a.height(), b.height())
        }
    }
}
