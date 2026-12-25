package com.example

import android.graphics.Bitmap
import android.graphics.Rect
import com.example.core.OcrScript
import com.example.core.OverlaySettings
import com.example.core.TranslationEngine
import com.example.core.TranslationResult
import com.example.data.ApiException
import com.example.data.ApiPrompt
import com.example.data.ApiSubtitleTranslator
import com.example.data.ClaudeOptions
import com.example.data.LiveLine
import com.example.data.LiveScanner
import com.example.data.SubtitleReader
import com.example.data.SubtitleReading
import com.example.data.SubtitleTranslators
import com.example.data.TextTranslator
import com.example.data.TranslationApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Plays captions against a slow API in virtual time and records what the viewer would see. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class LiveScannerTest {
    private val frame = Bitmap.createBitmap(768, 100, Bitmap.Config.ARGB_8888)
    private var onScreen: String? = null
    private var hasDrafts = false
    private var apiTimeMs = 1_200L
    private var apiFails = false
    private val sent = mutableListOf<String>()
    private val seen = mutableListOf<Pair<Long, LiveLine>>()
    private val startedAt = mutableListOf<Long>()

    private val translators = SubtitleTranslators(
        reader = object : SubtitleReader {
            override suspend fun read(bitmap: Bitmap, scripts: List<OcrScript>): SubtitleReading? {
                delay(100)
                return onScreen?.let {
                    val half = it.length * 8
                    SubtitleReading(it, OcrScript.LATIN, 0.9f, Rect(384 - half, 40, 384 + half, 80))
                }
            }
            override fun close() = Unit
        },
        onDevice = object : TextTranslator {
            override fun cached(text: String, sourceCode: String, targetCode: String): TranslationResult? = null
            override suspend fun identify(text: String): String? = null
            override suspend fun translateIfReady(
                text: String, sourceCode: String, targetCode: String, fallbackTag: String?,
            ): TranslationResult? {
                if (!hasDrafts) return null
                delay(50)
                return TranslationResult(true, "es", text, "draft of $text", "on-device", 50, true)
            }
            override suspend fun translate(
                text: String, sourceCode: String, targetCode: String, fallbackTag: String?, fromFrame: Boolean,
            ): TranslationResult = error("not used")
            override fun close() = Unit
        },
        apis = mapOf(
            TranslationEngine.CLAUDE to ApiSubtitleTranslator(
                TranslationEngine.CLAUDE,
                object : TranslationApi {
                    override suspend fun generate(key: String, prompt: ApiPrompt, options: ClaudeOptions): String {
                        val line = prompt.text.substringAfter("Subtitle:\n")
                        sent += line
                        delay(apiTimeMs)
                        if (apiFails) throw ApiException("Couldn't reach Claude.")
                        return JSONObject().put("sourceLanguageCode", "es").put("translatedText", "[$line]").toString()
                    }
                    override suspend fun checkKey(key: String) = Unit
                },
            ) { "key" },
        ),
        hasKey = { true },
        onHint = {},
    )

    private val settings = OverlaySettings(translationEngine = TranslationEngine.CLAUDE)

    /** Shows each caption for its time, scanning as often as the app does. */
    private suspend fun TestScope.play(vararg captions: Pair<String?, Long>) {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scanner = LiveScanner(
            CoroutineScope(backgroundScope.coroutineContext + dispatcher), translators, dispatcher, { currentTime },
        ) { seen += currentTime to it }
        for ((text, duration) in captions) {
            onScreen = text
            startedAt += currentTime
            val end = currentTime + duration
            while (currentTime < end) {
                scanner.scan(frame, settings)
                delay(350)
            }
        }
    }

    private fun shownText(line: LiveLine) = (line as? LiveLine.Shown)?.result?.translatedText

    private val dialogue = listOf(
        "Where have you been all night", "I went looking for the others", "They left before it got dark",
        "Nobody told me about any of this", "We should go now, it is late",
    )

    @Test
    fun `fast dialogue is kept up with`() = runTest {
        play(*dialogue.map { it to 2_000L }.toTypedArray())
        assertEquals("every line was sent once", dialogue, sent)
        dialogue.forEachIndexed { i, line ->
            val waited = seen.first { shownText(it.second) == "[$line]" }.first - startedAt[i]
            assertTrue("line $i after $waited ms", waited <= 1_400)
        }
    }

    @Test
    fun `an answer for a line that has gone never replaces the current one`() = runTest {
        apiTimeMs = 2_500
        play(dialogue[0] to 1_000L, dialogue[1] to 4_000L)
        assertEquals(listOf("[${dialogue[1]}]"), seen.mapNotNull { shownText(it.second) })
    }

    @Test
    fun `a translation stays long enough to read when its line goes`() = runTest {
        play(dialogue[0] to 1_000L, null to 5_000L)
        assertEquals("[${dialogue[0]}]", shownText(seen[seen.size - 2].second))
        assertEquals(LiveLine.Cleared, seen.last().second)
        assertTrue(seen.last().first - seen[seen.size - 2].first in 1_500L..2_200L)

        // The same when the answer comes after the line has gone.
        seen.clear()
        apiTimeMs = 2_000
        play(dialogue[1] to 1_000L, null to 5_000L)
        assertEquals("[${dialogue[1]}]", shownText(seen[seen.size - 2].second))
        assertTrue(seen.last().first - seen[seen.size - 2].first in 1_500L..2_200L)
    }

    @Test
    fun `the draft comes first and the better version replaces it`() = runTest {
        hasDrafts = true
        play(dialogue[0] to 3_000L)
        assertEquals(listOf("draft of ${dialogue[0]}", "[${dialogue[0]}]"), seen.mapNotNull { shownText(it.second) })
        assertTrue("draft at ${seen[1].first} ms", seen[1].first < 400)
    }

    @Test
    fun `a failing service is not asked again for every scan`() = runTest {
        apiFails = true
        play(dialogue[0] to 6_000L)
        assertEquals(LiveLine.Failed("Couldn't reach Claude."), seen[1].second)
        assertTrue("${sent.size} requests", sent.size <= 2)
    }

    @Test
    fun `an unchanged line is shown once`() = runTest {
        play(dialogue[0] to 6_000L)
        assertEquals(1, seen.count { it.second is LiveLine.Shown })
        assertEquals(1, sent.size)
    }
}
