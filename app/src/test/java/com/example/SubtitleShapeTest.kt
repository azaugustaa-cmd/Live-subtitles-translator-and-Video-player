package com.example

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import com.example.core.SubtitleShape
import kotlin.random.Random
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
class SubtitleShapeTest {
    companion object {
        /** A subtitle band with random scenery behind an optional white, black-edged line. */
        fun band(text: String?, scenery: Int, width: Int = 1040): Bitmap {
            val height = width * 158 / 1280
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            val random = Random(scenery)
            canvas.drawColor(Color.rgb(90, 130, 60))
            repeat(60) {
                val paint = Paint().apply { color = Color.rgb(random.nextInt(230), random.nextInt(230), random.nextInt(230)) }
                canvas.drawCircle(random.nextFloat() * width, random.nextFloat() * height, width * 0.04f, paint)
            }
            if (text != null) {
                val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    textSize = width * 0.034f
                    typeface = Typeface.DEFAULT_BOLD
                    textAlign = Paint.Align.CENTER
                    strokeWidth = width * 0.005f
                    style = Paint.Style.STROKE
                    color = Color.BLACK
                }
                canvas.drawText(text, width / 2f, height * 0.85f, paint)
                paint.style = Paint.Style.FILL
                paint.color = Color.WHITE
                canvas.drawText(text, width / 2f, height * 0.85f, paint)
            }
            return bitmap
        }
    }

    private fun shape(text: String?, scenery: Int, width: Int = 1040) = SubtitleShape.of(band(text, scenery, width))

    @Test
    fun `a line is recognised over different scenery and at different sizes`() {
        val line = shape("Good morning my friend", scenery = 1)
        assertTrue(line.isPresent)
        for (scenery in 2..12) {
            assertNotNull("scenery $scenery", line.similarityIfSameLine(shape("Good morning my friend", scenery)))
        }
        assertNotNull(line.similarityIfSameLine(shape("Good morning my friend", 3, width = 1280)))
    }

    @Test
    fun `different lines in the same place are told apart`() {
        val line = shape("Good morning my friend", scenery = 1)
        listOf("Where did the butterfly", "Good evening your friend", "Who stole all my nuts").forEach {
            assertNull(it, line.similarityIfSameLine(shape(it, scenery = 1)))
        }
    }

    @Test
    fun `bright fur behind the words does not hide a known line`() {
        // White strands on black look like lettering, as they did around the rabbit in a test clip.
        fun withFur(text: String) = SubtitleShape.of(
            band(text, scenery = 1).also { bitmap ->
                val canvas = Canvas(bitmap)
                val black = Paint().apply { color = Color.BLACK }
                val white = Paint().apply { color = Color.WHITE; strokeWidth = 3f }
                canvas.drawRect(300f, 0f, 740f, 70f, black)
                for (x in 304..736 step 8) canvas.drawLine(x.toFloat(), 2f, x.toFloat(), 22f, white)
            }
        )
        val line = shape("Good morning my friend", scenery = 1)
        assertNotNull(line.similarityIfSameLine(withFur("Good morning my friend")))
        assertNull(line.similarityIfSameLine(withFur("Where did the butterfly")))
    }

    @Test
    fun `scenery has no lettering, and bounds enclose the line`() {
        for (scenery in 1..12) assertFalse(shape(null, scenery).isPresent)
        val bounds = shape("Good morning my friend", scenery = 1).bounds()
        assertTrue(bounds.toShortString(), bounds.left in 200..420 && bounds.right in 620..840)
    }
}
