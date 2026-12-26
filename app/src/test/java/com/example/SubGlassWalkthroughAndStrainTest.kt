package com.example

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color as ComposeColor
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.test.core.app.ApplicationProvider
import com.example.core.AiTranslationState
import com.example.core.BackdropStyle
import com.example.core.DisplayMode
import com.example.core.FrameDiffDetector
import com.example.core.ImportedMediaType
import com.example.core.LanguageCatalog
import com.example.core.MediaImportHelper
import com.example.core.OverlaySettings
import com.example.core.SampleScenes
import com.example.core.SrtParser
import com.example.core.SubtitleColorPreset
import com.example.core.TranslationResult
import com.example.core.TranslationEngine
import com.example.core.TranslationTone
import com.example.data.OpenSourceRepository
import com.example.ui.SubGlassApp
import com.example.ui.SubGlassViewModel
import com.example.ui.components.CodeSyntaxHighlighter
import com.example.ui.components.DraggableSubtitleOverlay
import com.example.ui.components.SyntaxPalette
import com.example.ui.theme.SubGlassTheme
import java.util.zip.ZipFile
import kotlin.system.measureTimeMillis
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SubGlassWalkthroughAndStrainTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun waitForTag(tag: String, timeoutMs: Long = 5_000L) {
        composeRule.waitUntil(timeoutMillis = timeoutMs) {
            composeRule.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun scrollToAndClick(tag: String) {
        val scrollables = composeRule.onAllNodes(hasScrollToNodeAction())
        val count = scrollables.fetchSemanticsNodes().size
        var found = composeRule.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        if (!found) {
            for (i in 0 until count) {
                try {
                    scrollables[i].performScrollToNode(hasTestTag(tag))
                    composeRule.waitForIdle()
                    if (composeRule.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()) {
                        found = true
                        break
                    }
                } catch (_: Throwable) {
                    // Try next scrollable container
                }
            }
        }
        val node = composeRule.onNodeWithTag(tag)
        try {
            node.performScrollTo()
        } catch (_: Throwable) {
            // Already visible or inside a Lazy container already scrolled
        }
        node.performClick()
        composeRule.waitForIdle()
    }

    @Test
    fun `walkthrough clicks every main tab button dialog and code viewer`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val viewModel = SubGlassViewModel(app)

        composeRule.setContent {
            SubGlassTheme {
                SubGlassApp(viewModel = viewModel)
            }
        }
        composeRule.waitForIdle()

        // --- LIVE TAB ---
        composeRule.onNodeWithTag("toggle_scan_guide_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("toggle_scan_guide_button").performClick()
        composeRule.waitForIdle()

        // Open Source Language sheet, test every tone chip, switch tabs, search, close
        composeRule.onNodeWithTag("source_language_button").performClick()
        composeRule.waitForIdle()
        waitForTag("language_selection_sheet")
        composeRule.onNodeWithTag("tab_target_language").performClick()
        composeRule.waitForIdle()
        TranslationTone.entries.forEach { tone ->
            scrollToAndClick("tone_chip_${tone.id}")
        }
        composeRule.onNodeWithTag("language_search_input").performTextInput("Spanish")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("tab_source_language").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("close_language_sheet_button").performClick()
        composeRule.waitForIdle()

        // Quick language chips & swap
        composeRule.onNodeWithTag("swap_languages_button").performClick()
        composeRule.waitForIdle()
        waitForTag("language_selection_sheet")
        composeRule.onNodeWithTag("close_language_sheet_button").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("target_language_button").performClick()
        composeRule.waitForIdle()
        waitForTag("language_selection_sheet")
        composeRule.onNodeWithTag("close_language_sheet_button").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("more_languages_chip").performScrollTo().performClick()
        composeRule.waitForIdle()
        waitForTag("language_selection_sheet")
        composeRule.onNodeWithTag("close_language_sheet_button").performClick()
        composeRule.waitForIdle()

        // Enter Fullscreen -> toggle scan guide -> rotate -> cycle display mode -> language sheet -> exit
        composeRule.onNodeWithTag("enter_fullscreen_button").performScrollTo().performClick()
        composeRule.waitForIdle()
        waitForTag("exit_fullscreen_button")
        composeRule.onNodeWithTag("fullscreen_scan_guide_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("fullscreen_rotate_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("fullscreen_display_mode_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("fullscreen_language_button").performClick()
        composeRule.waitForIdle()
        waitForTag("language_selection_sheet")
        composeRule.onNodeWithTag("close_language_sheet_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("exit_fullscreen_button").performClick()
        composeRule.waitForIdle()
        waitForTag("nav_studio")

        // Click every scene switcher card
        SampleScenes.ALL.forEach { scene ->
            scrollToAndClick("scene_card_${scene.id}")
        }

        // Open Media -> Explicit permission dialog -> Deny
        scrollToAndClick("pick_video_button")
        waitForTag("media_permission_deny_button")
        composeRule.onNodeWithTag("media_permission_allow_button").assertIsDisplayed()
        composeRule.onNodeWithTag("media_permission_deny_button").performClick()
        composeRule.waitForIdle()

        // Import SRT -> Explicit permission dialog -> Deny
        scrollToAndClick("import_srt_button")
        waitForTag("media_permission_deny_button")
        composeRule.onNodeWithTag("media_permission_deny_button").performClick()
        composeRule.waitForIdle()

        // Manual subtitle input empty submit guard (no crash, no network call)
        scrollToAndClick("manual_translate_button")

        // --- STYLE STUDIO TAB ---
        composeRule.onNodeWithTag("nav_studio").performClick()
        composeRule.waitForIdle()
        waitForTag("studio_language_button")

        composeRule.onNodeWithTag("studio_language_button").performClick()
        composeRule.waitForIdle()
        waitForTag("language_selection_sheet")
        composeRule.onNodeWithTag("close_language_sheet_button").performClick()
        composeRule.waitForIdle()

        // The empty-input notice covers the bottom of this small test screen until it times out.
        composeRule.waitUntil(timeoutMillis = 15_000L) {
            composeRule.onAllNodesWithText("Type or paste a subtitle line first.").fetchSemanticsNodes().isEmpty()
        }
        scrollToAndClick("manage_languages_button")
        waitForTag("language_downloads_sheet")
        composeRule.onNodeWithTag("pack_download_zh").assertExists()
        composeRule.onNodeWithTag("close_language_downloads_button").performClick()
        composeRule.waitForIdle()

        // Picking an engine that needs a key asks for one instead of switching.
        scrollToAndClick("engine_chip_claude")
        waitForTag("api_keys_sheet")
        composeRule.onNodeWithTag("close_api_keys_button").performClick()
        composeRule.waitForIdle()
        assertEquals(TranslationEngine.ON_DEVICE, viewModel.uiState.value.settings.translationEngine)

        BackdropStyle.entries.forEach { style ->
            scrollToAndClick("backdrop_chip_${style.id}")
        }
        DisplayMode.entries.forEach { mode ->
            scrollToAndClick("display_mode_${mode.id}")
        }
        SubtitleColorPreset.entries.forEach { preset ->
            scrollToAndClick("color_preset_${preset.id}")
        }

        // --- HISTORY / LOG TAB ---
        composeRule.onNodeWithTag("nav_history").performClick()
        composeRule.waitForIdle()
        waitForTag("history_search_input")
        composeRule.onNodeWithTag("history_search_input").performTextInput("rain")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("history_search_input").performTextClearance()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("favorites_filter_chip").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("favorites_filter_chip").performClick()
        composeRule.waitForIdle()

        // --- OPEN SOURCE CODE TAB ---
        composeRule.onNodeWithTag("nav_source").performClick()
        composeRule.waitForIdle()
        waitForTag("view_license_button")

        // MIT License dialog
        composeRule.onNodeWithTag("view_license_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("MIT Open Source License").assertIsDisplayed()
        composeRule.onNodeWithText("Close").performClick()
        composeRule.waitForIdle()

        // Category filters & search (wait until async catalog load enables Export ZIP)
        composeRule.waitUntil(timeoutMillis = 10_000L) {
            composeRule.onAllNodes(hasTestTag("export_source_zip_button") and isEnabled())
                .fetchSemanticsNodes().isNotEmpty()
        }
        scrollToAndClick("source_filter_core")
        composeRule.onNodeWithTag("source_search_input").performTextInput("FrameDiff")
        composeRule.waitForIdle()
        waitForTag("source_file_FrameDiffDetector.kt")
        scrollToAndClick("source_file_FrameDiffDetector.kt")
        waitForTag("code_viewer_back_button")

        // In-file search & copy & back
        composeRule.onNodeWithTag("code_viewer_search_toggle").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("code_viewer_search_input").performTextInput("crop")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("code_viewer_copy_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("code_viewer_back_button").performClick()
        composeRule.waitForIdle()

        // Also open the largest file (SubtitleOverlayService.kt, 1292 lines) and search a hot character
        waitForTag("source_search_input")
        composeRule.onNodeWithTag("source_search_input").performTextClearance()
        composeRule.waitForIdle()
        scrollToAndClick("source_filter_all")
        composeRule.onNodeWithTag("source_search_input").performTextInput("SubtitleOverlayService")
        composeRule.waitForIdle()
        waitForTag("source_file_SubtitleOverlayService.kt")
        scrollToAndClick("source_file_SubtitleOverlayService.kt")
        waitForTag("code_viewer_back_button")
        composeRule.onNodeWithTag("code_viewer_search_toggle").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("code_viewer_search_input").performTextInput("params")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("code_viewer_back_button").performClick()
        composeRule.waitForIdle()

        // Rapidly switch across all 4 tabs 20 times to stress navigation & state retention
        val navTags = listOf("nav_studio", "nav_history", "nav_source", "nav_live")
        repeat(20) { i ->
            composeRule.onNodeWithTag(navTags[i % navTags.size]).performClick()
            composeRule.waitForIdle()
        }
    }

    @Test
    fun `bubble double tap resets only when unlocked and survives NaN coordinates`() {
        var resetCount = 0
        var locked = true
        val activeState = AiTranslationState.Active(
            result = TranslationResult(
                detected = true,
                sourceLanguageCode = "ja",
                originalText = "こんにちは",
                translatedText = "Hello there",
                modelUsed = "gemini-test",
                latencyMs = 120L,
                fromFrameVision = false,
            )
        )

        composeRule.setContent {
            SubGlassTheme {
                DraggableSubtitleOverlay(
                    state = activeState,
                    settings = OverlaySettings(
                        bubblePosX = Float.NaN,
                        bubblePosY = Float.POSITIVE_INFINITY,
                        bubbleLocked = locked,
                    ),
                    onPositionChange = { _, _ -> },
                    onToggleLock = { locked = !locked },
                    onResetPosition = { resetCount++ },
                )
            }
        }
        composeRule.waitForIdle()

        // Double tap while LOCKED must NOT reset position
        composeRule.onNodeWithTag("draggable_subtitle_bubble").performTouchInput { doubleClick() }
        composeRule.waitForIdle()
        assertEquals("Locked bubble must ignore double-tap reset", 0, resetCount)

        // Single tap reveals lock button, drag works safely when unlocked
        composeRule.onNodeWithTag("draggable_subtitle_bubble").performClick()
        composeRule.waitForIdle()
        waitForTag("bubble_lock_toggle_button")
        composeRule.onNodeWithTag("bubble_lock_toggle_button").performClick()
        composeRule.waitForIdle()

        // Trigger recomposition with unlocked state
        composeRule.runOnIdle { assertFalse("Bubble should now be unlocked", locked) }
        composeRule.onNodeWithTag("draggable_subtitle_bubble").performTouchInput {
            swipe(start = Offset(40f, 40f), end = Offset(120f, 120f))
        }
        composeRule.waitForIdle()
    }

    @Test
    fun `bubble double tap resets position when unlocked`() {
        var resetCount = 0
        val activeState = AiTranslationState.Active(
            result = TranslationResult(
                detected = true,
                sourceLanguageCode = "es",
                originalText = "Hola mundo",
                translatedText = "Hello world",
                modelUsed = "gemini-test",
                latencyMs = 95L,
                fromFrameVision = false,
            )
        )

        composeRule.setContent {
            SubGlassTheme {
                DraggableSubtitleOverlay(
                    state = activeState,
                    settings = OverlaySettings(
                        bubblePosX = 0.2f,
                        bubblePosY = 0.3f,
                        bubbleLocked = false,
                    ),
                    onPositionChange = { _, _ -> },
                    onToggleLock = {},
                    onResetPosition = { resetCount++ },
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("draggable_subtitle_bubble").performTouchInput { doubleClick() }
        composeRule.waitForIdle()
        assertEquals("Unlocked bubble must reset on double-tap", 1, resetCount)
    }

    @Test
    fun `strain test SrtParser with 5000 cues and malformed input`() {
        val hugeSrt = buildString(250_000) {
            append("\uFEFFWEBVTT\r\n\r\n")
            for (i in 1..5_000) {
                val startSec = (i - 1) * 2
                val endSec = startSec + 1
                append("$i\r\n")
                append(
                    String.format(
                        "%02d:%02d:%02d,000 --> %02d:%02d:%02d,500\r\n",
                        startSec / 3600,
                        (startSec / 60) % 60,
                        startSec % 60,
                        endSec / 3600,
                        (endSec / 60) % 60,
                        endSec % 60,
                    )
                )
                append("<i>Line #$i</i> <b>Hello 世界</b>\r\n\r\n")
            }
        }
        val parseMs = measureTimeMillis {
            val parsed = SrtParser.parse(hugeSrt)
            assertEquals(5_000, parsed.size)
            assertFalse(parsed.first().text.contains("<i>"))
            assertTrue(parsed.last().startMs >= parsed.first().startMs)
        }
        assertTrue("SrtParser 5000 cues took too long: ${parseMs}ms", parseMs < 1_500L)

        // Malformed / edge inputs must never throw
        assertTrue(SrtParser.parse("").isEmpty())
        assertTrue(SrtParser.parse("   \n\n\r\n").isEmpty())
        assertTrue(SrtParser.parse("not a subtitle\n99:99:99 --> bad").isEmpty())
        assertEquals("00:00", SrtParser.formatTimecode(-5000L))
        assertEquals("00:00", SrtParser.formatTimecode(0L))
        assertEquals("01:02:03", SrtParser.formatTimecode(3_723_000L))
        assertNotNull(SrtParser.formatTimecode(Long.MAX_VALUE))
    }

    @Test
    fun `strain test FrameDiffDetector across sizes and extreme bands`() {
        val sizes = listOf(
            1 to 1,
            2 to 2,
            320 to 180,
            1280 to 720,
            1920 to 1080,
            100 to 2000,
            2000 to 100,
        )
        val bands = listOf(
            -0.5f to -0.2f,
            0f to 1f,
            0.72f to 0.22f,
            0.99f to 0.99f,
            2.0f to 2.0f,
            Float.NaN to Float.POSITIVE_INFINITY,
        )

        var prevSig: ByteArray? = null
        var ops = 0
        for ((w, h) in sizes) {
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            bmp.eraseColor(if (ops % 2 == 0) Color.BLACK else Color.WHITE)
            // Add stripe contrast on larger bitmaps
            if (w >= 4 && h >= 4) {
                for (x in 0 until w step (w / 4).coerceAtLeast(1)) {
                    bmp.setPixel(x, h / 2, Color.CYAN)
                }
            }
            for ((top, height) in bands) {
                val cropped = FrameDiffDetector.cropSubtitleBand(bmp, top, height)
                assertTrue("width must be <= 1280", cropped.width <= 1280)
                assertTrue("height must be >= 1", cropped.height >= 1)
                val sig = FrameDiffDetector.computeSignature(cropped)
                FrameDiffDetector.hasReadableContrast(sig)
                FrameDiffDetector.differenceRatio(prevSig, sig)
                FrameDiffDetector.hasMeaningfulChange(prevSig, sig)
                prevSig = sig
                if (cropped != bmp) cropped.recycle()
                ops++
            }
            bmp.recycle()
        }
        assertEquals(sizes.size * bands.size, ops)
    }

    @Test
    fun `strain test LanguageCatalog lookups and CodeSyntaxHighlighter`() {
        val codes = listOf("en", "EN", "es", "ja", "zh-Hans", "zh-hans", "ar", "he", "unknown", "", "   ")
        repeat(5_000) { i ->
            val code = codes[i % codes.size]
            assertNotNull(LanguageCatalog.findTarget(code))
            assertNotNull(LanguageCatalog.findSource(code))
        }

        val palette = SyntaxPalette(
            plain = ComposeColor.White,
            keyword = ComposeColor.Cyan,
            string = ComposeColor.Green,
            comment = ComposeColor.Gray,
            annotation = ComposeColor.Yellow,
            number = ComposeColor.Magenta,
            tag = ComposeColor.Blue,
            searchHighlight = ComposeColor.Yellow,
            searchHighlightText = ComposeColor.Black,
        )

        val sampleKotlin = """
            @Composable // inline comment
            private suspend fun test(x: Int = 42): String { return "hello \"world\" ${'$'}x" }
        """.trimIndent()
        val sampleXml = """<uses-permission android:name="android.permission.INTERNET" /> <!-- note -->"""
        val sampleToml = """[versions] # comment"""

        val highlightMs = measureTimeMillis {
            repeat(2_000) {
                CodeSyntaxHighlighter.highlightLine(sampleKotlin, "kotlin", palette, searchQuery = "fun")
                CodeSyntaxHighlighter.highlightLine(sampleXml, "xml", palette, searchQuery = ".*+(")
                CodeSyntaxHighlighter.highlightLine(sampleToml, "toml", palette, searchQuery = "ver")
                CodeSyntaxHighlighter.highlightLine("", "kotlin", palette, searchQuery = "a")
            }

            // Massive 100k-char single line + unicode search must finish fast without crashing
            val hugeLine = "val a = \"test İ ﬁ\" // ".repeat(5_000)
            val highlighted = CodeSyntaxHighlighter.highlightLine(hugeLine, "kotlin", palette, searchQuery = "İ")
            assertTrue(highlighted.text.isNotEmpty())
        }
        assertTrue("Syntax highlighter took too long: ${highlightMs}ms", highlightMs < 2_500L)
    }

    @Test
    fun `strain test OpenSourceRepository excludes secrets and exports valid ZIP`() {
        runBlocking {
            val app = ApplicationProvider.getApplicationContext<Application>()
            val catalog = OpenSourceRepository.loadCatalog(app)
            assertTrue("Expected bundled source files", catalog.entries.size >= 20)

            val forbidden = listOf("google-services.json", "firebase_applet_config.xml", ".env", ".jks", ".keystore", ".base64")
            catalog.entries.forEach { entry ->
                val lower = entry.name.lowercase()
                assertFalse("Secret file leaked into bundle: ${entry.path}", forbidden.any { lower.contains(it) })
            }

            val zipFile = OpenSourceRepository.exportSourceZip(app, catalog.entries)
            assertTrue("ZIP must exist and be non-empty", zipFile.exists() && zipFile.length() > 1024L)
            ZipFile(zipFile).use { zip ->
                assertNotNull("LICENSE missing from ZIP", zip.getEntry("SubGlass/LICENSE"))
                assertNotNull("README missing from ZIP", zip.getEntry("SubGlass/README.md"))
                assertTrue("ZIP should contain all bundled files + README", zip.size() == catalog.entries.size + 1)
            }
            zipFile.delete()
        }
    }

    @Test
    fun `strain test MediaImportHelper resolves all common video and image extensions`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val videoExts = listOf("mp4", "mkv", "avi", "mov", "flv", "ts", "m2ts", "ogv", "wmv", "webm", "m3u8", "mpd", "3gp")
        val imageExts = listOf("jpg", "jpeg", "png", "webp", "gif", "bmp", "heic", "heif", "avif", "tiff", "svg", "dng")

        videoExts.forEach { ext ->
            val type = MediaImportHelper.resolveMediaType(app, Uri.parse("content://example/clip.$ext"), "clip.$ext")
            assertEquals("Expected VIDEO for .$ext", ImportedMediaType.VIDEO, type)
        }
        imageExts.forEach { ext ->
            val type = MediaImportHelper.resolveMediaType(app, Uri.parse("content://example/pic.$ext"), "pic.$ext")
            assertEquals("Expected IMAGE for .$ext", ImportedMediaType.IMAGE, type)
        }
    }

    @Test
    fun `strain test ViewModel rapid mutations and NaN bubble coordinates`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val vm = SubGlassViewModel(app)

        repeat(50) {
            vm.enterFullscreen()
            vm.exitFullscreen()
            vm.cycleDisplayMode()
            vm.toggleBubbleLocked()
            vm.toggleScanGuide()
            vm.selectSampleScene(SampleScenes.ALL[it % SampleScenes.ALL.size])
        }

        // Boundary and NaN coordinate check
        vm.updateBubblePosition(-5f, 99f)
        val clamped = vm.uiState.value.settings
        assertTrue(clamped.bubblePosX in 0f..1f)
        assertTrue(clamped.bubblePosY in 0f..1f)

        vm.updateBubblePosition(Float.NaN, Float.POSITIVE_INFINITY)
        val afterNaN = vm.uiState.value.settings
        assertFalse("bubblePosX must not be NaN!", afterNaN.bubblePosX.isNaN())
        assertTrue("bubblePosX must stay in 0..1", afterNaN.bubblePosX in 0f..1f)
        // Rapid slider hammering (200 updates) must not crash or corrupt values
        val sliderMs = measureTimeMillis {
            repeat(200) { i ->
                vm.updateFontSize(if (i == 50) Float.NaN else 14f + (i % 12))
                vm.updateBackdropOpacity(if (i == 60) Float.NEGATIVE_INFINITY else 0.2f + (i % 7) * 0.1f)
                vm.updateBottomOffset(if (i == 70) Float.NaN else 0.05f + (i % 5) * 0.05f)
                vm.updateScanBand(if (i == 80) Float.NaN else 0.6f, if (i == 90) Float.POSITIVE_INFINITY else 0.25f)
                vm.updateScanInterval(500L + (i % 10) * 400L)
            }
        }
        assertTrue("Rapid slider updates stuttered: ${sliderMs}ms", sliderMs < 1_000L)
        val finalSettings = vm.uiState.value.settings
        assertTrue(finalSettings.fontSizeSp.isFinite() && finalSettings.fontSizeSp in 12f..36f)
        assertTrue(finalSettings.backdropOpacity.isFinite() && finalSettings.backdropOpacity in 0.10f..0.98f)
        assertTrue(finalSettings.bottomOffsetPercent.isFinite() && finalSettings.bottomOffsetPercent in 0.04f..0.45f)
        assertTrue(finalSettings.scanBandTopPercent.isFinite() && finalSettings.scanBandTopPercent in 0f..0.92f)
        assertTrue(finalSettings.scanBandHeightPercent.isFinite() && finalSettings.scanBandHeightPercent in 0.08f..1f)
        assertTrue(finalSettings.scanBandLeftPercent.isFinite() && finalSettings.scanBandLeftPercent in 0f..0.88f)
        assertTrue(finalSettings.scanBandRightPercent.isFinite() && finalSettings.scanBandRightPercent in 0.12f..1f)
        assertTrue(finalSettings.scanIntervalMs in 400L..4000L)
    }
}
