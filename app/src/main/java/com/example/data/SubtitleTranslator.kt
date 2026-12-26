package com.example.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.SystemClock
import android.util.Log
import com.example.core.LanguageCatalog
import com.example.core.OcrScript
import com.example.core.OnDeviceText
import com.example.core.OverlaySettings
import com.example.core.SubtitleShape
import com.example.core.TranslationEngine
import com.example.core.TranslationResult
import com.example.data.local.SubGlassDatabase
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

private const val TAG = "SubtitleTranslator"

/** Unclear lines in a row before suggesting to choose the language. */
private const val UNCLEAR_LINES_BEFORE_HINT = 4

private const val PLAIN_READ_INTERVAL_MS = 1_000L
private const val MIN_LETTERS_TO_IDENTIFY = 6

/** What [SubtitleTranslators.scan] found in a picture. */
sealed interface FrameScan {
    /** No subtitle, or none that needs translating. */
    data object Nothing : FrameScan

    /** The picture wasn't worth a closer look; whatever was there before still is. */
    data object Unchanged : FrameScan

    class Known(val result: TranslationResult) : FrameScan

    /** [picture] is only set when the phone can't read the line and [api] has to. */
    class NewLine internal constructor(
        val reading: SubtitleReading,
        val shape: SubtitleShape?,
        val picture: Bitmap?,
        internal val api: ApiSubtitleTranslator?,
        val settings: OverlaySettings,
        internal val context: Any,
        internal val manual: Boolean,
    ) : FrameScan {
        fun release() {
            picture?.recycle()
        }
    }
}

/**
 * Reads and translates subtitles. The phone always does the reading. Its text is then translated
 * on the phone or by the user's chosen API, and a picture only leaves the phone when
 * [OverlaySettings.sendImagesToApi] is on and the phone couldn't read it.
 */
class SubtitleTranslators(
    private val reader: SubtitleReader,
    private val onDevice: TextTranslator,
    private val apis: Map<TranslationEngine, ApiSubtitleTranslator>,
    private val hasKey: (TranslationEngine) -> Boolean,
    private val onHint: (String) -> Unit,
    private val nowMs: () -> Long = SystemClock::elapsedRealtime,
) : AutoCloseable {
    private val automaticRequests = AtomicInteger()
    private val unclearLines = AtomicInteger()
    private val lines = LineMemory()
    private val repeats = RepeatDetector()
    private val watermarks = WatermarkDetector()

    @Volatile
    private var likelyScripts: List<OcrScript>? = null

    @Volatile
    private var lastPlainReadMs = Long.MIN_VALUE / 2

    constructor(
        context: Context,
        onWaitingForDownload: (String) -> Unit,
        onHint: (String) -> Unit,
        keys: ApiKeyStore = ApiKeyStore.shared(context),
    ) : this(
        reader = MlKitSubtitleReader(),
        onDevice = OnDeviceTextTranslator(LanguagePacks.shared, onWaitingForDownload),
        apis = mapOf(
            TranslationEngine.GEMINI to GeminiApi(),
            TranslationEngine.CLAUDE to ClaudeApi(),
        ).mapValues { (engine, api) ->
            ApiSubtitleTranslator(engine, api, SubGlassDatabase.getInstance(context).translationCacheDao()) {
                keys.get(engine)
            }
        },
        hasKey = { it in keys.saved.value },
        onHint = onHint,
    )

    /** Starts a new count of automatic API requests and unclear lines. */
    fun onNewVideo() {
        automaticRequests.set(0)
        unclearLines.set(0)
        likelyScripts = null
        lines.clear()
        repeats.reset()
        watermarks.reset()
    }

    /** Forgets every saved translation, in memory and on the phone. */
    suspend fun clearCache() {
        lines.clear()
        repeats.reset()
        watermarks.reset()
        apis.values.forEach { it.clearCache() }
    }

    /**
     * Checks an unchanged scan-zone frame without running OCR or API calls.
     * Returns true if the persistent subtitle/watermark just crossed the 15-second threshold.
     */
    fun checkStillFrame(settings: OverlaySettings): Boolean {
        val maxGapMs = maxOf(2_500L, settings.scanIntervalMs * 2L + 500L)
        val isWatermark = watermarks.promoteIfStill(nowMs(), maxGapMs)
        if (isWatermark) repeats.reset()
        return isWatermark
    }

    /** Marks the current scan zone as having no readable subtitle/watermark. */
    fun onEmptyFrame() {
        watermarks.clearLastObserved()
    }

    /** Returns an already translated or prefetched line without doing any work. */
    fun cached(text: String, settings: OverlaySettings): TranslationResult? {
        val target = settings.target()
        apis[settings.translationEngine]?.let { return it.cached(text, target) }
        return onDevice.cached(text, target.sourceCode, target.targetCode)
            ?: fallback(settings)?.cached(text, target)
    }

    suspend fun translateText(text: String, settings: OverlaySettings): TranslationResult =
        translate(text, settings, assumedLanguage = null, fromFrame = false)

    /** Translates an upcoming line early. Never spends automatic fallback requests. */
    suspend fun prefetch(text: String, settings: OverlaySettings) {
        if (text.isBlank()) return
        try {
            translateText(text, settings.copy(fallbackEngine = null))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.d(TAG, "Prefetch skipped for upcoming cue", e)
        }
    }

    /** Translates a line again with an API because the user asked for a better version. */
    suspend fun retranslate(result: TranslationResult, engine: TranslationEngine, settings: OverlaySettings) =
        apis.getValue(engine).translateText(result.originalText, settings.target(), result.fromFrameVision)

    /**
     * Reads and translates one picture. [manual] is true when the user asked for this scan instead
     * of it running automatically.
     */
    suspend fun translateFrame(frame: Bitmap, settings: OverlaySettings, manual: Boolean = false): TranslationResult =
        when (val found = scan(frame, settings, manual)) {
            is FrameScan.Known -> found.result
            is FrameScan.NewLine -> try {
                translate(found)
            } finally {
                found.release()
            }
            else -> nothingFound(settings.sourceLanguageCode)
        }

    /** Finds out what is in the picture without translating it, which is quick. */
    suspend fun scan(frame: Bitmap, settings: OverlaySettings, manual: Boolean = false): FrameScan {
        val source = settings.sourceLanguageCode
        val scripts = OnDeviceText.scriptsFor(source)
        val canReadSource = scripts.isNotEmpty()
        if (!canReadSource) requireImagesFor(settings)

        val context = listOf(
            settings.target(), settings.translationEngine, settings.fallbackEngine, settings.sendImagesToApi,
            settings.scanBandTopPercent, settings.scanBandHeightPercent,
            settings.scanBandLeftPercent, settings.scanBandRightPercent,
        )
        val now = nowMs()
        val maxGapMs = maxOf(2_500L, settings.scanIntervalMs * 2L + 500L)
        val shape = SubtitleShape.of(frame).takeIf { it.isPresent }
        if (!manual) {
            if (shape != null) {
                if (watermarks.isConfirmed(shape, textFingerprint = null, visualPatch = null)) {
                    repeats.reset()
                    return FrameScan.Nothing
                }
                lines.find(shape, context)?.let { cached ->
                    if (watermarks.observeAndCheck(shape, reading = null, visualPatch = null, nowMs = now, maxGapMs = maxGapMs)) {
                        repeats.reset()
                        return FrameScan.Nothing
                    }
                    return known(cached)
                }
            }
            // Once a video turned out to have outlined subtitles, pictures without any rarely need reading.
            if (shape == null && !lines.isEmpty()) {
                if (now - lastPlainReadMs < PLAIN_READ_INTERVAL_MS) {
                    return if (repeats.isEmpty()) FrameScan.Nothing else FrameScan.Unchanged
                }
                lastPlainReadMs = now
            }
        }

        // Readers for other scripts still find where unknown letters are, though not what they say.
        val reading = read(frame, scripts.ifEmpty { OcrScript.entries })
            ?.let { if (canReadSource) it else it.copy(isLegible = false) }
            // Readers overlook unknown letters now and then, but the shape shows where they are.
            ?: shape?.let { SubtitleReading("", OcrScript.LATIN, 0f, it.bounds(), isLegible = false) }
        if (reading == null) {
            if (!manual) watermarks.clearLastObserved()
            // The user can see a subtitle that the phone can't find, so let the API look for it.
            val api = imageApi(settings).takeIf { manual && !canReadSource }
            if (api != null) return FrameScan.Known(api.translateImage(frame, null, settings.target()))
            return repeats.findAfterMiss(context, now)?.let(::known) ?: FrameScan.Nothing
        }

        if (!manual) {
            val visualPatch = if (shape == null) {
                WatermarkDetector.computeVisualPatch(frame, reading.bounds)
            } else {
                null
            }
            if (watermarks.observeAndCheck(shape, reading, visualPatch, nowMs = now, maxGapMs = maxGapMs)) {
                repeats.reset()
                return FrameScan.Nothing
            }
        }

        val api = if (reading.isUnclear) imageApi(settings) else null
        if (source == "auto") suggestLanguageIfUnclear(reading.isUnclear && api == null)

        // Place alone can't tell two unknown lines apart, so it only counts when there is no shape.
        if (!manual && (reading.isLegible || shape == null)) {
            repeats.find(reading, context, now)?.let { return known(it) }
        }
        if (!reading.isLegible && api == null) {
            if (!manual) return FrameScan.Nothing
            throw OnDeviceException(
                "This phone doesn't know these letters. Add an API key and turn on \"Send subtitle images\" in the Style tab."
            )
        }
        if (!manual && isInTargetLanguage(reading, settings)) {
            if (shape != null) lines.ignore(shape, context, nothingFound(source))
            return FrameScan.Nothing
        }
        val picture = api?.let {
            val area = Rect(reading.bounds).apply { if (shape != null) union(shape.bounds()) }
            val crop = cropTo(frame, area, isPartial = !reading.isLegible && shape == null)
            // The caller recycles the frame while this line may still be waiting to be sent.
            if (crop === frame) frame.copy(Bitmap.Config.ARGB_8888, false) else crop
        }
        return FrameScan.NewLine(reading, shape, picture, api, settings, context, manual)
    }

    private fun known(result: TranslationResult): FrameScan =
        if (result.detected) FrameScan.Known(result.copy(latencyMs = 0L)) else FrameScan.Nothing

    /** Reads with the script of the last line first, as trying every script takes much longer. */
    private suspend fun read(frame: Bitmap, scripts: List<OcrScript>): SubtitleReading? {
        val likely = likelyScripts
        if (likely != null && scripts.size > likely.size) {
            reader.read(frame, likely)?.takeIf { !it.isUnclear }?.let { return it }
        }
        return reader.read(frame, scripts)?.also {
            if (scripts.size > 1 && !it.isUnclear) {
                likelyScripts = when (it.script) {
                    // Each of these readers accepts part of the other's text.
                    OcrScript.CHINESE, OcrScript.JAPANESE -> listOf(OcrScript.JAPANESE, OcrScript.CHINESE)
                    else -> listOf(it.script)
                }
            }
        }
    }

    /** Opening credits and signs are often in the viewer's own language already. */
    private suspend fun isInTargetLanguage(reading: SubtitleReading, settings: OverlaySettings): Boolean {
        // Very short lines, such as "No", exist in several languages.
        val isLongEnough = reading.text.count(Char::isLetter) >= MIN_LETTERS_TO_IDENTIFY
        if (reading.isUnclear || !isLongEnough || settings.sourceLanguageCode == settings.targetLanguageCode) return false
        return onDevice.identify(reading.text) == OnDeviceText.toMlKitTag(settings.targetLanguageCode)
    }

    fun isSameLine(a: FrameScan.NewLine, b: FrameScan.NewLine): Boolean = when {
        a.context != b.context -> false
        a.shape != null && b.shape != null -> a.shape.similarityIfSameLine(b.shape) != null
        else -> RepeatDetector.isSameLine(a.reading, b.reading)
    }

    /**
     * Translates a line found by [scan]. If an API does that and the phone knows the language too,
     * [onDraft] gets the phone's own version first, on any thread.
     */
    suspend fun translate(line: FrameScan.NewLine, onDraft: (TranslationResult) -> Unit = {}): TranslationResult {
        val reading = line.reading
        val settings = line.settings
        val answer = coroutineScope {
            val draft = launch { draft(line)?.let(onDraft) }
            val picture = line.picture
            if (line.api != null && picture != null) {
                line.api.translateImage(picture, reading.text.takeIf { reading.isLegible }, settings.target()) {
                    if (!line.manual) countAutomaticRequest()
                }
            } else {
                translate(
                    reading.text, settings, reading.script.fallbackLanguage, fromFrame = true,
                    mayBeMisread = reading.isUnclear,
                )
            }.also { draft.cancel() }
        }

        val isAlreadyTranslated = !line.manual && answer.sentTo != null &&
            OnDeviceText.toMlKitTag(answer.sourceLanguageCode) == OnDeviceText.toMlKitTag(settings.targetLanguageCode)
        val result = if (isAlreadyTranslated) answer.copy(detected = false) else answer

        val shape = line.shape
        when {
            shape == null -> Unit
            isAlreadyTranslated -> lines.ignore(shape, line.context, result)
            result.detected || line.api != null -> lines.remember(shape, line.context, result)
        }
        if (shape != null && !reading.isLegible) {
            repeats.reset() // The shape tells reliably when this line is gone.
        } else {
            repeats.remember(reading, line.context, result, nowMs())
        }
        return result
    }

    private suspend fun draft(line: FrameScan.NewLine): TranslationResult? {
        val settings = line.settings
        val isUseful = settings.showQuickDraft && !line.reading.isUnclear &&
            settings.translationEngine != TranslationEngine.ON_DEVICE
        if (!isUseful) return null
        return try {
            onDevice.translateIfReady(
                line.reading.text, settings.sourceLanguageCode, settings.targetLanguageCode,
                line.reading.script.fallbackLanguage,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.d(TAG, "No draft for this line", e)
            null
        }
    }

    private suspend fun translate(
        text: String,
        settings: OverlaySettings,
        assumedLanguage: String?,
        fromFrame: Boolean,
        mayBeMisread: Boolean = false,
    ): TranslationResult {
        val target = settings.target()
        apis[settings.translationEngine]?.let { return it.translateText(text, target, fromFrame, mayBeMisread) }
        return try {
            onDevice.translate(text, target.sourceCode, target.targetCode, assumedLanguage, fromFrame)
        } catch (e: OnDeviceException) {
            val api = fallback(settings) ?: throw e
            Log.i(TAG, "On-device translation failed; using the API", e)
            api.translateText(text, target, fromFrame, mayBeMisread, beforeRequest = ::countAutomaticRequest)
        }
    }

    /** The API to send a picture to, if the user allows that. */
    private fun imageApi(settings: OverlaySettings): ApiSubtitleTranslator? =
        if (settings.sendImagesToApi) apis[settings.translationEngine] ?: fallback(settings) else null

    /** The source language uses letters the phone can't read, so only a picture can help. */
    private fun requireImagesFor(settings: OverlaySettings) {
        val name = LanguageCatalog.findSource(settings.sourceLanguageCode).englishName
        if (apis[settings.translationEngine] == null && fallback(settings) == null) {
            throw OnDeviceException(
                "This phone can't read $name from the screen. Use a subtitle file, or set up an API key in the Style tab."
            )
        }
        if (!settings.sendImagesToApi) {
            throw OnDeviceException(
                "This phone can't read $name. Turn on \"Send subtitle images\" in the Style tab, or use a subtitle file."
            )
        }
    }

    private fun fallback(settings: OverlaySettings): ApiSubtitleTranslator? =
        settings.fallbackEngine?.takeIf(hasKey)?.let(apis::get)

    private fun countAutomaticRequest() {
        if (automaticRequests.incrementAndGet() > MAX_AUTOMATIC_REQUESTS) {
            throw ApiException(
                "Stopped using your API key after $MAX_AUTOMATIC_REQUESTS automatic requests for this video."
            )
        }
    }

    private fun suggestLanguageIfUnclear(unclear: Boolean) {
        if (!unclear) {
            unclearLines.set(0)
        } else if (unclearLines.incrementAndGet() == UNCLEAR_LINES_BEFORE_HINT) {
            onHint("These subtitles are hard to read. Try choosing the source language.")
        }
    }

    private fun nothingFound(source: String) = TranslationResult(
        detected = false,
        sourceLanguageCode = source,
        originalText = "",
        translatedText = "",
        modelUsed = "",
        latencyMs = 0L,
        fromFrameVision = true,
    )

    private fun OverlaySettings.target() = TranslationTarget(
        sourceLanguageCode, targetLanguageCode, translationTone, ClaudeOptions(claudeModel, claudeEffort),
    )

    override fun close() {
        reader.close()
        onDevice.close()
    }

    companion object {
        const val MAX_AUTOMATIC_REQUESTS = 300

        /**
         * Cuts out the text plus a small margin, as the reader can clip accents and descenders. With
         * [isPartial] it may have found only some of the words, so the cut-out is made wider, and
         * symmetrical because subtitles are centred.
         */
        fun cropTo(frame: Bitmap, text: Rect, isPartial: Boolean = false): Bitmap {
            val margin = maxOf(8, text.height() / if (isPartial) 2 else 4)
            val area = Rect(text).apply {
                inset(-margin, -margin)
                if (isPartial) {
                    val edge = minOf(left, frame.width - right) - frame.width / 10
                    left = edge
                    right = frame.width - edge
                }
                if (!intersect(0, 0, frame.width, frame.height)) set(0, 0, frame.width, frame.height)
            }
            return Bitmap.createBitmap(frame, area.left, area.top, area.width(), area.height())
        }
    }
}
