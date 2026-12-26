package com.example

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.example.core.FrameDiffDetector
import com.example.core.ScanZoneBounds
import com.example.ui.SubGlassViewModel
import com.example.ui.components.HardcodedScanBandOverlay
import com.example.ui.theme.SubGlassTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ScanZoneAdjustmentTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `normalize enforces minimum dimensions and survives NaN or inverted edges`() {
        val inverted = ScanZoneBounds.normalize(
            top = 0.90f,
            bottom = 0.20f,
            left = 0.85f,
            right = 0.10f,
        )
        assertTrue(inverted.bottom - inverted.top >= ScanZoneBounds.MIN_HEIGHT - 1e-4f)
        assertTrue(inverted.right - inverted.left >= ScanZoneBounds.MIN_WIDTH - 1e-4f)
        assertTrue(inverted.top in 0f..1f && inverted.bottom in 0f..1f)
        assertTrue(inverted.left in 0f..1f && inverted.right in 0f..1f)

        val nonFinite = ScanZoneBounds.normalize(
            top = Float.NaN,
            bottom = Float.POSITIVE_INFINITY,
            left = Float.NEGATIVE_INFINITY,
            right = Float.NaN,
        )
        assertEquals(ScanZoneBounds.DEFAULT_TOP, nonFinite.top, 1e-4f)
        assertEquals(ScanZoneBounds.DEFAULT_BOTTOM, nonFinite.bottom, 1e-4f)
        assertEquals(ScanZoneBounds.DEFAULT_LEFT, nonFinite.left, 1e-4f)
        assertEquals(ScanZoneBounds.DEFAULT_RIGHT, nonFinite.right, 1e-4f)
    }

    @Test
    fun `cropSubtitleBand crops exact top bottom left and right quadrant`() {
        val w = 400
        val h = 200
        val pixels = IntArray(w * h)
        for (y in 0 until h) {
            for (x in 0 until w) {
                pixels[y * w + x] = when {
                    x < 200 && y < 100 -> Color.RED
                    x >= 200 && y < 100 -> Color.BLUE
                    x < 200 && y >= 100 -> Color.YELLOW
                    else -> Color.GREEN
                }
            }
        }
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        bmp.setPixels(pixels, 0, w, 0, 0, w, h)

        val cropped = FrameDiffDetector.cropSubtitleBand(
            source = bmp,
            bandTopPercent = 0.50f,
            bandHeightPercent = 0.50f,
            bandLeftPercent = 0.50f,
            bandRightPercent = 1.00f,
        )
        assertEquals(200, cropped.width)
        assertEquals(100, cropped.height)
        assertEquals(Color.GREEN, cropped.getPixel(100, 50))
        cropped.recycle()
        bmp.recycle()
    }

    @Test
    fun `all four draggable scan zone handles adjust corresponding edges`() {
        var top = 0.30f
        var bottom = 0.70f
        var left = 0.25f
        var right = 0.75f

        composeRule.setContent {
            SubGlassTheme {
                Box(modifier = Modifier.size(300.dp, 240.dp)) {
                    HardcodedScanBandOverlay(
                        bandTopPercent = top,
                        bandHeightPercent = bottom - top,
                        bandLeftPercent = left,
                        bandRightPercent = right,
                        visible = true,
                        onAdjustBounds = { t, b, l, r ->
                            top = t
                            bottom = b
                            left = l
                            right = r
                        },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val initialTop = top
        composeRule.onNodeWithTag("scan_zone_handle_top").performTouchInput { swipeUp() }
        composeRule.waitForIdle()
        assertTrue("Expected top edge to move up ($top vs $initialTop)", top < initialTop)

        val initialBottom = bottom
        composeRule.onNodeWithTag("scan_zone_handle_bottom").performTouchInput { swipeDown() }
        composeRule.waitForIdle()
        assertTrue("Expected bottom edge to move down ($bottom vs $initialBottom)", bottom > initialBottom)

        val initialLeft = left
        composeRule.onNodeWithTag("scan_zone_handle_left").performTouchInput { swipeLeft() }
        composeRule.waitForIdle()
        assertTrue("Expected left edge to move left ($left vs $initialLeft)", left < initialLeft)

        val initialRight = right
        composeRule.onNodeWithTag("scan_zone_handle_right").performTouchInput { swipeRight() }
        composeRule.waitForIdle()
        assertTrue("Expected right edge to move right ($right vs $initialRight)", right > initialRight)
    }

    @Test
    fun `viewModel updateScanZone and resetScanZone update all four edges`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val vm = SubGlassViewModel(app)

        vm.updateScanZone(topPercent = 0.15f, bottomPercent = 0.55f, leftPercent = 0.10f, rightPercent = 0.85f)
        val adjusted = vm.uiState.value.settings
        assertEquals(0.15f, adjusted.scanBandTopPercent, 1e-4f)
        assertEquals(0.40f, adjusted.scanBandHeightPercent, 1e-4f)
        assertEquals(0.55f, adjusted.scanBandBottomPercent, 1e-4f)
        assertEquals(0.10f, adjusted.scanBandLeftPercent, 1e-4f)
        assertEquals(0.85f, adjusted.scanBandRightPercent, 1e-4f)

        vm.resetScanZone()
        val reset = vm.uiState.value.settings
        assertEquals(ScanZoneBounds.DEFAULT_TOP, reset.scanBandTopPercent, 1e-4f)
        assertEquals(ScanZoneBounds.DEFAULT_HEIGHT, reset.scanBandHeightPercent, 1e-4f)
        assertEquals(ScanZoneBounds.DEFAULT_LEFT, reset.scanBandLeftPercent, 1e-4f)
        assertEquals(ScanZoneBounds.DEFAULT_RIGHT, reset.scanBandRightPercent, 1e-4f)
    }
}
