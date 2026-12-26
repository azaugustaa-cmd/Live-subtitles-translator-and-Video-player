package com.example

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import com.example.core.OcrScript
import com.example.core.OverlaySettings
import com.example.core.SubtitleShape
import com.example.core.TranslationResult
import com.example.data.FrameScan
import com.example.data.SubtitleReader
import com.example.data.SubtitleReading
import com.example.data.SubtitleTranslators
import com.example.data.TextTranslator
import com.example.data.WatermarkDetector
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class WatermarkDetectorTest {

    private fun outlinedBlock(
        width: Int = 800,
        height: Int = 100,
        xStart: Int,
        yStart: Int,
        pattern: Int = 0,
    ): Bitmap {
        val pixels = IntArray(width * height) { Color.rgb(60, 80, 110) }
        val barH = 38
        val barW = if (pattern == 0) 160 else 180
        // Draw a thick black border with patterned white lettering/logo bars inside so SubtitleShape sees strong outlines.
        for (y in yStart until (yStart + barH).coerceAtMost(height)) {
            for (x in xStart until (xStart + barW).coerceAtMost(width)) {
                val lx = x - xStart
                val ly = y - yStart
                val isBorder = lx < 4 || lx >= barW - 4 || ly < 4 || ly >= barH - 4
                val isGlyph = when (pattern) {
                    0 -> (lx in 12..34 && ly in 8..30 && (lx < 20 || ly > 22)) ||
                        (lx in 46..70 && ly in 8..30 && (lx in 54..62 || ly < 16)) ||
                        (lx in 82..112 && ly in 8..30 && (ly in 16..22 || lx < 90 || lx > 104)) ||
                        (lx in 124..148 && ly in 8..30 && (lx in 132..140 || ly < 16 || ly > 22))
                    else -> (lx in 10..42 && ly in 8..30 && (ly < 15 || ly > 23)) ||
                        (lx in 54..84 && ly in 8..30 && ((lx + ly) % 12 < 6)) ||
                        (lx in 96..136 && ly in 8..30 && (lx in 108..124 || ly in 15..23)) ||
                        (lx in 148..170 && ly in 8..30 && (lx < 156 || lx > 162))
                }
                pixels[y * width + x] = when {
                    isBorder -> Color.BLACK
                    isGlyph -> Color.WHITE
                    else -> Color.BLACK
                }
            }
        }
        return Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply {
            setPixels(pixels, 0, width, 0, 0, width, height)
        }
    }

    private fun coloredLogoFrame(
        width: Int = 640,
        height: Int = 120,
        xStart: Int,
        yStart: Int,
        variant: Int = 0,
    ): Pair<Bitmap, Rect> {
        val logoW = 96
        val logoH = 48
        val pixels = IntArray(width * height) { Color.rgb(30, 35, 45) }
        for (y in 0 until logoH) {
            for (x in 0 until logoW) {
                val color = if (variant == 0) {
                    when {
                        x in 8..32 && y in 8..40 -> Color.rgb(240, 180, 40)
                        x in 44..64 && y in 12..36 -> Color.rgb(80, 170, 235)
                        x in 72..88 && y in 6..42 -> Color.rgb(220, 90, 120)
                        else -> Color.rgb(55, 65, 80)
                    }
                } else {
                    when {
                        y < 14 -> Color.rgb(90, 210, 120)
                        x in 20..76 && y in 20..42 -> Color.rgb(230, 110, 60)
                        else -> Color.rgb(40, 50, 90)
                    }
                }
                val dstX = xStart + x
                val dstY = yStart + y
                if (dstX in 0 until width && dstY in 0 until height) {
                    pixels[dstY * width + dstX] = color
                }
            }
        }
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply {
            setPixels(pixels, 0, width, 0, 0, width, height)
        }
        return bitmap to Rect(xStart, yStart, xStart + logoW, yStart + logoH)
    }

    @Test
    fun `static outlined watermark is allowed before 15s and ignored at 15s`() {
        val detector = WatermarkDetector()
        val shape = SubtitleShape.of(outlinedBlock(xStart = 80, yStart = 20))
        assertTrue(shape.isPresent)

        var timeMs = 0L
        while (timeMs < 15_000L) {
            assertFalse("at ${timeMs}ms", detector.observeAndCheck(shape, null, null, timeMs, 2_500L))
            timeMs += 1_000L
        }
        assertTrue(detector.observeAndCheck(shape, null, null, 15_000L, 2_500L))
        assertEquals(1, detector.confirmedCount())
        assertTrue(detector.isConfirmed(shape, null, null))
    }

    @Test
    fun `moving outlined watermark is recognized across positions and ignored at 15s`() {
        val detector = WatermarkDetector()
        val positions = listOf(40 to 16, 220 to 28, 410 to 42, 580 to 20, 120 to 50)
        val shapes = positions.map { (x, y) ->
            SubtitleShape.of(outlinedBlock(xStart = x, yStart = y)).also { assertTrue(it.isPresent) }
        }

        // Direct shape matcher check even when moved far across the scan zone.
        assertNotNull(shapes.first().similarityEvenIfMoved(shapes[2]))
        assertNotNull(shapes.first().similarityEvenIfMoved(shapes[4]))

        for (second in 0..14) {
            val shape = shapes[second % shapes.size]
            assertFalse("at ${second}s", detector.observeAndCheck(shape, null, null, second * 1_000L, 2_500L))
        }
        val movedToNewSpot = SubtitleShape.of(outlinedBlock(xStart = 610, yStart = 48))
        assertTrue(detector.observeAndCheck(movedToNewSpot, null, null, 15_000L, 2_500L))
        assertTrue(detector.isConfirmed(shapes.first(), null, null))
        assertTrue(detector.isConfirmed(shapes[3], null, null))
    }

    @Test
    fun `moving non-outlined colored watermark image is recognized by visual patch`() {
        val detector = WatermarkDetector()
        val frameA = coloredLogoFrame(xStart = 20, yStart = 12, variant = 0)
        val frameB = coloredLogoFrame(xStart = 280, yStart = 48, variant = 0)
        val frameC = coloredLogoFrame(xStart = 510, yStart = 26, variant = 0)
        val different = coloredLogoFrame(xStart = 280, yStart = 48, variant = 1)

        val patchA = WatermarkDetector.computeVisualPatch(frameA.first, frameA.second)
        val patchB = WatermarkDetector.computeVisualPatch(frameB.first, frameB.second)
        val patchC = WatermarkDetector.computeVisualPatch(frameC.first, frameC.second)
        val patchOther = WatermarkDetector.computeVisualPatch(different.first, different.second)
        assertNotNull(patchA)
        assertNotNull(patchB)
        assertNotNull(patchC)
        assertNotNull(patchOther)
        assertTrue(WatermarkDetector.patchSimilarity(patchA!!, patchB!!) >= 0.88f)
        assertTrue(WatermarkDetector.patchSimilarity(patchA, patchOther!!) < 0.88f)

        val patches = listOf(patchA, patchB, patchC)
        for (second in 0..14) {
            assertFalse(
                "at ${second}s",
                detector.observeAndCheck(null, null, patches[second % patches.size], second * 1_000L, 2_500L),
            )
        }
        assertTrue(detector.observeAndCheck(null, null, patchC, 15_000L, 2_500L))
        assertTrue(detector.isConfirmed(null, null, patchA))
        assertFalse(detector.isConfirmed(null, null, patchOther))
    }

    @Test
    fun `moving legible plain text watermark is ignored at 15s`() {
        val detector = WatermarkDetector()
        for (second in 0..14) {
            val reading = SubtitleReading(
                text = "Channel TV HD",
                script = OcrScript.LATIN,
                confidence = 0.92f,
                bounds = Rect(second * 30, 10, second * 30 + 140, 40),
            )
            assertFalse(detector.observeAndCheck(null, reading, null, second * 1_000L, 2_500L))
        }
        val movedReading = SubtitleReading(
            text = "Channel TV HD",
            script = OcrScript.LATIN,
            confidence = 0.92f,
            bounds = Rect(520, 50, 660, 80),
        )
        assertTrue(detector.observeAndCheck(null, movedReading, null, 15_000L, 2_500L))
    }

    @Test
    fun `dialogue that disappears and returns is not flagged as a watermark`() {
        val detector = WatermarkDetector()
        val shape = SubtitleShape.of(outlinedBlock(xStart = 120, yStart = 20))
        // Present for 5 seconds.
        for (second in 0..5) {
            assertFalse(detector.observeAndCheck(shape, null, null, second * 1_000L, 2_500L))
        }
        // Absent for 6 seconds (> maxGapMs = 2.5s), then returns for 5 more seconds.
        for (second in 12..17) {
            assertFalse(detector.observeAndCheck(shape, null, null, second * 1_000L, 2_500L))
        }
        assertEquals(0, detector.confirmedCount())
    }

    @Test
    fun `distinct watermark shapes are never confused`() {
        val shapeA = SubtitleShape.of(outlinedBlock(xStart = 80, yStart = 20, pattern = 0))
        val shapeB = SubtitleShape.of(outlinedBlock(xStart = 80, yStart = 20, pattern = 1))
        assertTrue(shapeA.isPresent)
        assertTrue(shapeB.isPresent)
        assertNull(shapeA.similarityEvenIfMoved(shapeB))

        val detector = WatermarkDetector()
        for (second in 0..15) {
            detector.observeAndCheck(shapeA, null, null, second * 1_000L, 2_500L)
        }
        assertTrue(detector.isConfirmed(shapeA, null, null))
        assertFalse(detector.isConfirmed(shapeB, null, null))
    }

    @Test
    fun `still frame promotion confirms watermark at 15s and blank clears it`() {
        val detector = WatermarkDetector()
        val shape = SubtitleShape.of(outlinedBlock(xStart = 100, yStart = 20))
        assertFalse(detector.observeAndCheck(shape, null, null, 0L, 2_500L))
        for (second in 1..14) {
            assertFalse(detector.promoteIfStill(second * 1_000L, 2_500L))
        }
        assertTrue(detector.promoteIfStill(15_000L, 2_500L))
        assertTrue(detector.isConfirmed(shape, null, null))

        // Verify blank frame clears active candidate so it does not falsely promote.
        val other = WatermarkDetector()
        assertFalse(other.observeAndCheck(shape, null, null, 0L, 2_500L))
        other.clearLastObserved()
        assertFalse(other.promoteIfStill(15_000L, 2_500L))
        assertEquals(0, other.confirmedCount())
    }

    @Test
    fun `scanner ignores cached and moving watermark at 15s skips OCR and resets per video`() = runBlocking {
        var now = 0L
        var readCount = 0
        var translateCount = 0
        val settings = OverlaySettings(sourceLanguageCode = "es", targetLanguageCode = "en", scanIntervalMs = 1_000L)

        val translators = SubtitleTranslators(
            reader = object : SubtitleReader {
                override suspend fun read(bitmap: Bitmap, scripts: List<OcrScript>): SubtitleReading {
                    readCount++
                    return SubtitleReading("Marca", OcrScript.LATIN, 0.95f, Rect(80, 20, 240, 58))
                }
                override fun close() = Unit
            },
            onDevice = object : TextTranslator {
                override fun cached(text: String, sourceCode: String, targetCode: String): TranslationResult? = null
                override suspend fun identify(text: String): String? = "es"
                override suspend fun translateIfReady(
                    text: String, sourceCode: String, targetCode: String, fallbackTag: String?,
                ): TranslationResult? = null
                override suspend fun translate(
                    text: String, sourceCode: String, targetCode: String, fallbackTag: String?, fromFrame: Boolean,
                ): TranslationResult {
                    translateCount++
                    return TranslationResult(true, "es", text, "Mark", "on-device", 1L, fromFrame)
                }
                override fun close() = Unit
            },
            apis = emptyMap(),
            hasKey = { false },
            onHint = {},
            nowMs = { now },
        )

        val spot1 = outlinedBlock(xStart = 80, yStart = 20)
        val spot2 = outlinedBlock(xStart = 420, yStart = 35)
        val spot3 = outlinedBlock(xStart = 590, yStart = 18)

        // First scan returns NewLine and translating it caches the shape in LineMemory.
        val first = translators.scan(spot1, settings)
        assertTrue(first is FrameScan.NewLine)
        translators.translate(first as FrameScan.NewLine)
        assertEquals(1, readCount)
        assertEquals(1, translateCount)

        // Cached static watermark stays Known through 14s without re-reading OCR.
        for (second in 1..14) {
            now = second * 1_000L
            assertTrue("at ${second}s", translators.scan(spot1, settings) is FrameScan.Known)
        }
        assertEquals(1, readCount)

        // At 15s, even from cache, it is promoted to a watermark and cleared immediately.
        now = 15_000L
        assertEquals(FrameScan.Nothing, translators.scan(spot1, settings))

        // Moved to brand new positions, it is still recognized as the same watermark with zero extra OCR calls.
        val readsBeforeMove = readCount
        now = 16_000L
        assertEquals(FrameScan.Nothing, translators.scan(spot2, settings))
        now = 17_000L
        assertEquals(FrameScan.Nothing, translators.scan(spot3, settings))
        assertEquals(readsBeforeMove, readCount)

        // Manual scan still works when the user explicitly requests it.
        assertTrue(translators.scan(spot1, settings, manual = true) is FrameScan.NewLine)

        // Starting a new video clears watermark memory cleanly.
        translators.onNewVideo()
        now = 30_000L
        assertTrue(translators.scan(spot1, settings) is FrameScan.NewLine)
    }
}
