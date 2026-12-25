package com.example

import android.app.Application
import android.database.sqlite.SQLiteDatabase
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.os.Looper
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.core.AiTranslationState
import com.example.core.FrameDiffDetector
import com.example.core.OcrScript
import com.example.core.OverlaySettings
import com.example.core.TranslationEngine
import com.example.core.TranslationResult
import com.example.core.TranslationTone
import com.example.data.ApiException
import com.example.data.ApiKeyStore
import com.example.data.ApiPrompt
import com.example.data.ApiSubtitleTranslator
import com.example.data.ClaudeOptions
import com.example.data.OnDeviceException
import com.example.data.SubtitleReader
import com.example.data.SubtitleReading
import com.example.data.SubtitleTranslators
import com.example.data.TextTranslator
import com.example.data.TranslationApi
import com.example.data.TranslationTarget
import com.example.data.local.SubGlassDatabase
import com.example.ui.SubGlassViewModel
import java.time.Duration
import javax.crypto.KeyGenerator
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class SubtitleTranslatorsTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val frame = Bitmap.createBitmap(768, 100, Bitmap.Config.ARGB_8888)

    private var reading: SubtitleReading? = reading("Hola", 0.9f)
    private var onRead: () -> Unit = {}
    private var onDeviceFails = false
    private var identified: String? = null
    private var savedKeys = setOf(TranslationEngine.CLAUDE)
    private val prompts = mutableListOf<ApiPrompt>()
    private val answers = ArrayDeque<String>()
    private val hints = mutableListOf<String>()

    private fun reading(text: String, confidence: Float) =
        SubtitleReading(text, OcrScript.LATIN, confidence, Rect(300, 40, 460, 80))

    private val api = object : TranslationApi {
        override suspend fun generate(key: String, prompt: ApiPrompt, options: ClaudeOptions): String {
            prompts += prompt
            answers.removeFirstOrNull()?.let { return it }
            return """{"detected":true,"sourceLanguageCode":"ru","originalText":"Привет","translatedText":"Hello"}"""
        }
        override suspend fun checkKey(key: String) = Unit
    }

    private val translators = SubtitleTranslators(
        reader = object : SubtitleReader {
            override suspend fun read(bitmap: Bitmap, scripts: List<OcrScript>) = reading.also { onRead() }
            override fun close() = Unit
        },
        onDevice = object : TextTranslator {
            override fun cached(text: String, sourceCode: String, targetCode: String): TranslationResult? = null
            override suspend fun identify(text: String): String? = identified
            override suspend fun translateIfReady(
                text: String, sourceCode: String, targetCode: String, fallbackTag: String?,
            ): TranslationResult? = null
            override suspend fun translate(
                text: String, sourceCode: String, targetCode: String, fallbackTag: String?, fromFrame: Boolean,
            ): TranslationResult {
                if (onDeviceFails) throw OnDeviceException("unknown language")
                return TranslationResult(true, "es", text, "local", "on-device", 1, fromFrame)
            }
            override fun close() = Unit
        },
        apis = mapOf(TranslationEngine.CLAUDE to ApiSubtitleTranslator(TranslationEngine.CLAUDE, api) { "key" }),
        hasKey = { it in savedKeys },
        onHint = { hints += it },
    )

    private val withFallback = OverlaySettings(fallbackEngine = TranslationEngine.CLAUDE)

    private fun scan(settings: OverlaySettings, manual: Boolean = false) =
        runBlocking { translators.translateFrame(frame, settings, manual) }

    @Test
    fun `nothing is sent while the phone copes`() {
        assertEquals("local", scan(withFallback).translatedText)
        assertTrue(prompts.isEmpty())
    }

    @Test
    fun `fallback sends only the text and labels the result`() {
        onDeviceFails = true
        val result = scan(withFallback)
        assertEquals("Hello", result.translatedText)
        assertEquals(TranslationEngine.CLAUDE, result.sentTo)
        assertNull(prompts.single().jpegBase64)
        assertTrue("Hola" in prompts.single().text)
    }

    @Test
    fun `no fallback without the setting or a key`() {
        onDeviceFails = true
        assertThrows(OnDeviceException::class.java) { scan(OverlaySettings()) }
        savedKeys = emptySet()
        assertThrows(OnDeviceException::class.java) { scan(withFallback) }
        assertTrue(prompts.isEmpty())
    }

    @Test
    fun `choosing Claude still sends text only`() {
        reading = reading("Hola", 0.2f)
        scan(OverlaySettings(translationEngine = TranslationEngine.CLAUDE))
        assertNull(prompts.single().jpegBase64)
    }

    @Test
    fun `an answer that is still in the source language is asked for again, then rejected`() {
        val misread = "Ao6poe yTpo! Kakoi npeKpacHbIM geHb."
        val untranslated =
            """{"sourceLanguageCode":"ru","originalText":"Доброе утро!","translatedText":"Доброе утро!"}"""
        reading = reading(misread, 0.6f)
        answers += untranslated
        val result = scan(claude)
        assertEquals("Hello", result.translatedText)
        assertEquals("the corrected line is shown, not the misread one", "Привет", result.originalText)
        assertTrue("must be in English" in prompts.last().text)

        reading = reading("something else entirely", 0.6f)
        answers += listOf(untranslated, untranslated)
        assertThrows(ApiException::class.java) { scan(claude) }
    }

    private fun database(name: String) =
        Room.databaseBuilder(app, SubGlassDatabase::class.java, name).addMigrations(SubGlassDatabase.MIGRATION_1_2)

    private fun claudeWith(db: SubGlassDatabase) =
        ApiSubtitleTranslator(TranslationEngine.CLAUDE, api, db.translationCacheDao()) { "key" }

    private val toEnglish = TranslationTarget("auto", "en", TranslationTone.CINEMATIC)

    @Test
    fun `answers survive a restart and are shared, until the log is cleared`() = runBlocking<Unit> {
        val db = database("cache-test").build()
        claudeWith(db).translateText("Привет, друг!", toEnglish, fromFrame = false)
        val afterRestart = claudeWith(db)
        assertEquals("Hello", afterRestart.translateText("Привет друг", toEnglish, fromFrame = false).translatedText)
        assertEquals("nothing sent the second time", 1, prompts.size)

        afterRestart.translateText("Привет, друг!", toEnglish.copy(targetCode = "fr"), fromFrame = false)
        assertEquals("another language is a new request", 2, prompts.size)

        afterRestart.clearCache()
        claudeWith(db).translateText("Привет, друг!", toEnglish, fromFrame = false)
        assertEquals(3, prompts.size)
        db.close()
    }

    /** Scans one reading after another and returns how many requests that caused. */
    private fun requestsFor(settings: OverlaySettings, vararg readings: SubtitleReading): Int {
        prompts.clear()
        readings.forEach {
            reading = it
            scan(settings)
        }
        return prompts.size
    }

    private val claude = OverlaySettings(translationEngine = TranslationEngine.CLAUDE)

    @Test
    fun `the same subtitle read differently is sent once`() {
        // Pairs taken from a phone's log and from the real text reader.
        assertEquals(1, requestsFor(claude, reading("KTO yKpan Mon opexn?", 0.6f), reading("KTO yKpan MOn opexv?", 0.52f)))
        assertEquals(
            1,
            requestsFor(
                claude,
                reading("Ao6poe yTpo! Kakoi npeKpacHbIM geHb.", 0.58f),
                reading("Ao6poe yTpo! Kakoŭ npeKpacHLIM geHb.", 0.52f),
                reading("Ao6poeypo! Kakoü npexpacHtM AeHE.", 0.52f),
            ),
        )
    }

    @Test
    fun `different subtitles are still sent`() {
        val moved = SubtitleReading("I can come to the party", OcrScript.LATIN, 0.9f, Rect(100, 40, 660, 80))
        assertEquals(2, requestsFor(claude, reading("I can come to the party", 0.9f), moved.copy(text = "Not that one")))
        assertEquals(2, requestsFor(claude, reading("9 seconds left to go", 0.6f), reading("8 seconds left to go", 0.6f)))
        assertEquals(2, requestsFor(claude, reading("I can come with you", 0.9f), reading("I can't come with him", 0.9f)))
        assertEquals(2, requestsFor(claude, reading("You are leaving now", 0.9f), reading("You are leaving now?", 0.9f)))
    }

    @Test
    fun `unknown letters are sent as one picture, and never as gibberish`() {
        // Bounds and text from the real text reader, for one Arabic subtitle over moving scenery.
        val arabic = listOf(
            SubtitleReading("g১০Iglo", OcrScript.DEVANAGARI, 0.19f, Rect(538, 18, 741, 44), isLegible = false),
            SubtitleReading("০&e", OcrScript.DEVANAGARI, 0.15f, Rect(532, 14, 745, 46), isLegible = false),
            SubtitleReading("ouodg。", OcrScript.CHINESE, 0.07f, Rect(536, 12, 744, 46), isLegible = false),
        ).toTypedArray()
        assertEquals(0, requestsFor(claude, *arabic))
        assertThrows(OnDeviceException::class.java) { scan(claude, manual = true) }

        val withImages = claude.copy(sendImagesToApi = true)
        assertEquals(1, requestsFor(withImages, *arabic))
        assertNotNull(prompts.single().jpegBase64)
        assertEquals(1, requestsFor(withImages.copy(sourceLanguageCode = "ar"), *arabic))
    }

    @Test
    fun `updating the app keeps the translation log`() = runBlocking<Unit> {
        val file = app.getDatabasePath("upgrade-test").apply { parentFile?.mkdirs() }
        SQLiteDatabase.openOrCreateDatabase(file, null).use {
            it.execSQL(
                "CREATE TABLE `translation_records` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                    "`originalText` TEXT NOT NULL, `translatedText` TEXT NOT NULL, `sourceLanguageCode` TEXT NOT NULL, " +
                    "`targetLanguageCode` TEXT NOT NULL, `sourceLabel` TEXT NOT NULL, `fromFrameVision` INTEGER NOT NULL, " +
                    "`latencyMs` INTEGER NOT NULL, `isFavorite` INTEGER NOT NULL, `createdAtMs` INTEGER NOT NULL)"
            )
            it.execSQL("INSERT INTO translation_records VALUES (1,'Hola','Hello','es','en','clip',1,5,1,10)")
            it.version = 1
        }
        val db = database("upgrade-test").build()
        assertEquals("Hello", db.translationDao().observeAll().first().single().translatedText)
        db.close()
    }

    @Test
    fun `pictures need permission, are cropped, and are not sent twice`() {
        val russian = withFallback.copy(sourceLanguageCode = "ru")
        reading = reading("PyccKnn", 0.3f)
        assertThrows(OnDeviceException::class.java) { scan(russian) }
        assertTrue(prompts.isEmpty())

        val allowed = russian.copy(sendImagesToApi = true)
        assertEquals("Привет", scan(allowed).originalText)
        scan(allowed)
        assertNotNull(prompts.single().jpegBase64)

        val crop = SubtitleTranslators.cropTo(frame, Rect(300, 40, 460, 80))
        assertEquals(180, crop.width)
        assertEquals(60, crop.height)
    }

    @Test
    fun `a picture without visible text is only sent when asked to`() {
        reading = null
        val russian = withFallback.copy(sourceLanguageCode = "ru", sendImagesToApi = true)
        assertFalse(scan(russian).detected)
        assertTrue(prompts.isEmpty())
        scan(russian, manual = true)
        assertEquals(1, prompts.size)
    }

    @Test
    fun `automatic requests stop at the limit until the next video`() {
        onDeviceFails = true
        repeat(SubtitleTranslators.MAX_AUTOMATIC_REQUESTS) {
            reading = reading("Line $it", 0.9f)
            scan(withFallback)
        }
        reading = reading("One more", 0.9f)
        assertThrows(ApiException::class.java) { scan(withFallback) }
        assertEquals(SubtitleTranslators.MAX_AUTOMATIC_REQUESTS, prompts.size)
        translators.onNewVideo()
        assertEquals("Hello", scan(withFallback).translatedText)
    }

    @Test
    fun `prefetching never uses the fallback`() {
        onDeviceFails = true
        runBlocking { translators.prefetch("Hola", withFallback) }
        assertTrue(prompts.isEmpty())
    }

    @Test
    fun `repeated unclear lines suggest choosing the language once`() {
        reading = reading("xqz", 0.2f)
        repeat(10) { scan(OverlaySettings()) }
        assertEquals(1, hints.size)
    }

    @Test
    fun `an automatic scan that finds nothing does not block later scans`() {
        val viewModel = SubGlassViewModel(app, translators)
        fun autoScan(whiteWidth: Int, expected: (AiTranslationState) -> Boolean) {
            val picture = Bitmap.createBitmap(640, 360, Bitmap.Config.ARGB_8888)
            Canvas(picture).drawRect(0f, 0f, whiteWidth.toFloat(), 360f, Paint().apply { color = Color.WHITE })
            viewModel.scanHardcodedVideoFrame(picture, force = false)
            val end = System.currentTimeMillis() + 5_000
            while (!expected(viewModel.uiState.value.translationState) && System.currentTimeMillis() < end) {
                shadowOf(Looper.getMainLooper()).idle()
                Thread.sleep(10)
            }
            val state = viewModel.uiState.value.translationState
            assertTrue(state.toString(), expected(state))
        }
        autoScan(100) { it is AiTranslationState.Active }
        reading = null
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2)) // It stays readable for a moment.
        autoScan(300) { it is AiTranslationState.Idle }
        reading = reading("Hola", 0.9f)
        autoScan(500) { it is AiTranslationState.Active }

        // The same line again: its translation must stay visible the whole time.
        val whileScanning = mutableListOf<AiTranslationState>()
        onRead = { whileScanning += viewModel.uiState.value.translationState }
        autoScan(200) { whileScanning.isNotEmpty() }
        repeat(20) {
            shadowOf(Looper.getMainLooper()).idle()
            whileScanning += viewModel.uiState.value.translationState
            Thread.sleep(10)
        }
        assertTrue(whileScanning.toString(), whileScanning.all { it is AiTranslationState.Active })
    }

    private fun scanBand(text: String?, scenery: Int, settings: OverlaySettings) =
        runBlocking { translators.translateFrame(SubtitleShapeTest.band(text, scenery), settings) }

    @Test
    fun `outlined lines in unknown letters are recognised by shape`() {
        val images = claude.copy(sendImagesToApi = true)
        fun answer(text: String) =
            """{"detected":true,"sourceLanguageCode":"ar","originalText":"x","translatedText":"$text"}"""
        reading = SubtitleReading("০&e", OcrScript.DEVANAGARI, 0.15f, Rect(300, 80, 740, 120), isLegible = false)

        answers += answer("Good morning, my friend.")
        assertEquals("Good morning, my friend.", scanBand("Sabah alkhayr ya sadiqi", 1, images).translatedText)

        // The next line at the same place must not get the previous translation.
        answers += answer("Where did the butterfly go?")
        assertEquals("Where did the butterfly go?", scanBand("Ayna dhahabat alfarasha", 2, images).translatedText)

        // Shown again over other scenery, and even when the reader overlooks it: nothing new is sent.
        reading = null
        assertEquals("Good morning, my friend.", scanBand("Sabah alkhayr ya sadiqi", 3, images).translatedText)
        assertEquals(2, prompts.size)
        assertFalse("the bubble goes as soon as the line does", scanBand(null, 3, images).detected)
    }

    @Test
    fun `a line the reader overlooks is sent by its shape`() {
        reading = null
        assertTrue(scanBand("Sabah alkhayr ya sadiqi", 1, claude.copy(sendImagesToApi = true)).detected)
        assertNotNull(prompts.single().jpegBase64)
    }

    @Test
    fun `lettering without a subtitle is not asked about over and over`() {
        reading = null
        val nothing = """{"detected":false,"sourceLanguageCode":"","originalText":"","translatedText":""}"""
        answers += List(5) { nothing }
        repeat(5) { assertFalse(scanBand("CHANNEL LOGO TEXT", it, claude.copy(sendImagesToApi = true)).detected) }
        assertEquals(2, prompts.size)
    }

    @Test
    fun `an unknown line survives one missed scan, but not two`() {
        val images = claude.copy(sendImagesToApi = true)
        reading = SubtitleReading("০&e", OcrScript.DEVANAGARI, 0.15f, Rect(300, 14, 460, 46), isLegible = false)
        scan(images)
        reading = null
        assertTrue(scan(images).detected)
        assertFalse(scan(images).detected)
        assertEquals(1, prompts.size)
    }

    @Test
    fun `text already in the viewer's language is left alone`() {
        identified = "en"
        reading = reading("Directed by John Smith", 0.9f)
        assertFalse(scan(claude).detected)
        assertTrue(prompts.isEmpty())
        assertTrue("a scan by hand still answers", scan(claude, manual = true).detected)

        // Too short to be sure, so it is translated.
        prompts.clear()
        reading = reading("No.", 0.9f)
        assertTrue(scan(claude).detected)

        // Names alone can't be identified on the phone; then the API's answer decides, once.
        identified = null
        reading = null
        prompts.clear()
        repeat(3) {
            answers += """{"detected":true,"sourceLanguageCode":"en","originalText":"x","translatedText":"x"}"""
            assertFalse(scanBand("JOHN SMITH PICTURES", it, claude.copy(sendImagesToApi = true)).detected)
        }
        assertEquals(1, prompts.size)
    }

    @Test
    fun `a short line over a still scene counts as a change`() {
        val scene = ByteArray(576) { 100 }
        val withLine = scene.copyOf().apply { for (i in 300 until 322) this[i] = 160.toByte() }
        assertTrue(FrameDiffDetector.hasMeaningfulChange(scene, withLine))
        assertFalse(FrameDiffDetector.hasMeaningfulChange(scene, ByteArray(576) { 103 }))
    }

    @Test
    fun `keys are stored encrypted and can be removed`() {
        val secret = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        ApiKeyStore(app) { secret }.save(TranslationEngine.CLAUDE, "sk-test-123")

        val stored = app.getSharedPreferences("api_keys", 0).all.values.single().toString()
        assertFalse("sk-test" in stored || "sk-test" in String(android.util.Base64.decode(stored, 0)))

        val reopened = ApiKeyStore(app) { secret }
        assertEquals(setOf(TranslationEngine.CLAUDE), reopened.saved.value)
        assertEquals("sk-test-123", reopened.get(TranslationEngine.CLAUDE))

        val other = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val unreadable = ApiKeyStore(app) { other }
        assertNull(unreadable.get(TranslationEngine.CLAUDE))
        assertTrue(unreadable.saved.value.isEmpty())
    }
}
