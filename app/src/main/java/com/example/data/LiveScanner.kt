package com.example.data

import android.graphics.Bitmap
import android.os.SystemClock
import android.util.Log
import com.example.core.OverlaySettings
import com.example.core.TranslationResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val TAG = "LiveScanner"
private const val MAX_RUNNING = 4

/** A translation that arrives this soon after its line has gone is still shown. */
private const val LATE_MS = 1_500L

/** Time to read a translation whose line goes right after it arrives, unless a new line comes. */
private const val MIN_SHOWN_MS = 1_500L
private const val PAUSE_AFTER_FAILURE_MS = 3_000L

/** What to show for the subtitle that is on screen now. */
sealed interface LiveLine {
    data object Cleared : LiveLine
    data object Working : LiveLine

    /** With [isDraft], a better translation of the same line is on its way. */
    data class Shown(val result: TranslationResult, val isDraft: Boolean) : LiveLine
    data class Failed(val message: String) : LiveLine
}

/**
 * Follows the subtitles of a playing video. Looking never waits for translating: lines are
 * translated side by side, and a translation is only shown while its line is still the current one,
 * so quick dialogue can't make it fall behind.
 *
 * [scope] must run on a single thread, which is also where [show] is called.
 */
class LiveScanner(
    private val scope: CoroutineScope,
    private val translators: SubtitleTranslators,
    private val worker: CoroutineDispatcher = Dispatchers.IO,
    private val now: () -> Long = SystemClock::elapsedRealtime,
    private val show: (LiveLine) -> Unit,
) {
    private class Running(val line: FrameScan.NewLine, val job: Job)

    private val running = ArrayDeque<Running>()

    /** The line on screen, while its translation is awaited. */
    private var awaited: FrameScan.NewLine? = null
    private var state: LiveLine = LiveLine.Cleared
    private var goneSince: Long? = null
    private var keepUntil = 0L
    private var pausedUntil = 0L

    /** Looks at one picture, which may be recycled afterwards. Returns false if it has no subtitle. */
    suspend fun scan(frame: Bitmap, settings: OverlaySettings): Boolean {
        val found = try {
            withContext(worker) { translators.scan(frame, settings) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            fail(e)
            return false
        }
        when (found) {
            FrameScan.Unchanged -> Unit
            FrameScan.Nothing -> onNothing()
            is FrameScan.Known -> {
                awaited = null
                goneSince = null
                val shown = state as? LiveLine.Shown
                if (shown == null || shown.isDraft || !shown.result.isSameAs(found.result)) {
                    present(LiveLine.Shown(found.result, isDraft = false))
                }
            }
            is FrameScan.NewLine -> onNewLine(found)
        }
        return found != FrameScan.Nothing
    }

    /** Ticks the 15-second watermark timer when the scan-zone pixels did not change. */
    fun checkStillFrame(settings: OverlaySettings): Boolean {
        if (!translators.checkStillFrame(settings)) return false
        onNothing()
        return true
    }

    /** Tells the watermark tracker that the scan zone currently has no readable contrast. */
    fun onEmptyFrame() {
        translators.onEmptyFrame()
    }

    /** Forgets the current line and stops translating, without calling [show]. */
    fun reset() {
        running.toList().forEach { it.job.cancel() }
        running.clear()
        awaited = null
        state = LiveLine.Cleared
        goneSince = null
        keepUntil = 0L
        pausedUntil = 0L
    }

    private fun onNothing() {
        if (awaited != null) {
            val since = goneSince ?: now().also { goneSince = it }
            if (now() - since < LATE_MS) return
            awaited = null
        }
        if (now() >= keepUntil && state != LiveLine.Cleared) present(LiveLine.Cleared)
    }

    private fun onNewLine(line: FrameScan.NewLine) {
        goneSince = null
        keepUntil = 0L
        val known = running.firstOrNull { translators.isSameLine(it.line, line) }
        if (known != null || now() < pausedUntil) {
            line.release()
            if (known != null && awaited !== known.line) {
                awaited = known.line
                present(LiveLine.Working)
            }
            return
        }
        while (running.size >= MAX_RUNNING) running.removeFirst().job.cancel()
        awaited = line
        present(LiveLine.Working)
        val job = scope.launch(start = CoroutineStart.LAZY) { translate(line) }
        running.addLast(Running(line, job))
        job.invokeOnCompletion { line.release() }
        job.start()
    }

    private suspend fun translate(line: FrameScan.NewLine) {
        try {
            val result = withContext(worker) {
                translators.translate(line, onDraft = { draft ->
                    scope.launch { if (awaited === line) present(LiveLine.Shown(draft, isDraft = true)) }
                })
            }
            if (awaited !== line) return
            awaited = null
            if (result.detected) {
                keepUntil = now() + MIN_SHOWN_MS
                present(LiveLine.Shown(result, isDraft = false))
            } else {
                present(LiveLine.Cleared)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (awaited === line) fail(e) else Log.w(TAG, "Couldn't translate a line that has gone", e)
        } finally {
            running.removeAll { it.line === line }
        }
    }

    private fun fail(e: Exception) {
        Log.e(TAG, "Live translation failed", e)
        awaited = null
        // Keeps a lasting problem, such as no connection, from causing a request for every scan.
        pausedUntil = now() + PAUSE_AFTER_FAILURE_MS
        if ((state as? LiveLine.Shown)?.isDraft != true) {
            present(LiveLine.Failed(e.localizedMessage ?: "Couldn't translate this subtitle."))
        }
    }

    private fun present(line: LiveLine) {
        if (line == state) return
        state = line
        show(line)
    }

    private fun TranslationResult.isSameAs(other: TranslationResult) =
        originalText == other.originalText && translatedText == other.translatedText
}
