package com.example.data

import android.icu.text.Transliterator
import android.os.Build
import android.os.SystemClock
import android.util.LruCache
import com.example.core.OnDeviceText
import com.example.core.TranslationResult
import com.google.mlkit.nl.languageid.LanguageIdentification
import com.google.mlkit.nl.languageid.LanguageIdentifier
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import kotlinx.coroutines.tasks.await
import java.util.concurrent.ConcurrentHashMap

private const val MODEL_NAME = "on-device"

/** The phone can't translate this line, though a hosted model might. */
class OnDeviceException(message: String) : Exception(message)

interface TextTranslator : AutoCloseable {
    /** The ML Kit tag of the language [text] is in, or null when that isn't clear. */
    suspend fun identify(text: String): String?

    /** Translates only if the languages are on the phone already; otherwise returns null. */
    suspend fun translateIfReady(
        text: String,
        sourceCode: String,
        targetCode: String,
        fallbackTag: String?,
    ): TranslationResult?

    fun cached(text: String, sourceCode: String, targetCode: String): TranslationResult?

    /** [fallbackTag] is assumed when the language can't be identified. */
    suspend fun translate(
        text: String,
        sourceCode: String,
        targetCode: String,
        fallbackTag: String?,
        fromFrame: Boolean,
    ): TranslationResult
}

/** Translates on the phone with ML Kit; the network is only used to download languages. */
class OnDeviceTextTranslator(
    private val packs: LanguagePacks,
    private val onWaitingForDownload: (String) -> Unit,
) : TextTranslator {
    private val cache = LruCache<String, TranslationResult>(400)
    private val translators = ConcurrentHashMap<String, Translator>()
    private val identifierDelegate = lazy { LanguageIdentification.getClient() }
    private val identifier: LanguageIdentifier by identifierDelegate

    /** Short lines such as "No!" are often unidentifiable, so reuse what the video last spoke. */
    @Volatile
    private var lastDetectedTag: String? = null

    private fun cacheKey(text: String, source: String, target: String) = "$source|$target|$text"

    override fun cached(text: String, sourceCode: String, targetCode: String): TranslationResult? =
        cache.get(cacheKey(OnDeviceText.joinWrappedLines(text), sourceCode, targetCode))
            ?.copy(latencyMs = 0L, fromFrameVision = false)

    override suspend fun translate(
        text: String,
        sourceCode: String,
        targetCode: String,
        fallbackTag: String?,
        fromFrame: Boolean,
    ): TranslationResult {
        val startMs = SystemClock.elapsedRealtime()
        val cleaned = OnDeviceText.joinWrappedLines(text)
        require(cleaned.isNotEmpty()) { "Subtitle text is empty." }
        val key = cacheKey(cleaned, sourceCode, targetCode)
        cache.get(key)?.let { return it.copy(latencyMs = 0L, fromFrameVision = fromFrame) }

        val source = OnDeviceText.toMlKitTag(sourceCode) ?: detectLanguage(cleaned, fallbackTag)
        val target = requireNotNull(OnDeviceText.toMlKitTag(targetCode)) { "Choose a target language." }

        val translated = if (source == target) {
            cleaned
        } else {
            val translator = readyTranslator(source, target)
            cleaned.split('\n').map { translator.translate(it).await() }.joinToString("\n")
        }

        val result = TranslationResult(
            detected = translated.isNotBlank(),
            sourceLanguageCode = source,
            originalText = cleaned,
            translatedText = if (targetCode == "zh-Hant") toTraditional(translated) else translated,
            modelUsed = MODEL_NAME,
            latencyMs = SystemClock.elapsedRealtime() - startMs,
            fromFrameVision = fromFrame,
        )
        if (result.detected) cache.put(key, result)
        return result
    }

    override suspend fun identify(text: String): String? =
        OnDeviceText.toMlKitTag(identifier.identifyLanguage(text).await())
            ?.takeIf { TranslateLanguage.fromLanguageTag(it) != null }

    override suspend fun translateIfReady(
        text: String,
        sourceCode: String,
        targetCode: String,
        fallbackTag: String?,
    ): TranslationResult? {
        val source = OnDeviceText.toMlKitTag(sourceCode) ?: identify(text) ?: fallbackTag ?: return null
        val target = OnDeviceText.toMlKitTag(targetCode) ?: return null
        if (source == target || !packs.areReady(listOf(source, target))) return null
        return translate(text, sourceCode, targetCode, fallbackTag, fromFrame = true)
    }

    private suspend fun detectLanguage(text: String, fallbackTag: String?): String {
        val detected = identify(text)
        if (detected != null) {
            lastDetectedTag = detected
            return detected
        }
        return fallbackTag
            ?: lastDetectedTag
            ?: throw OnDeviceException("Couldn't tell which language this is. Choose the source language.")
    }

    private suspend fun readyTranslator(source: String, target: String): Translator {
        val sourceLanguage = requireSupported(source)
        val targetLanguage = requireSupported(target)
        val ready = packs.ensure(listOf(sourceLanguage, targetLanguage)) { missing ->
            onWaitingForDownload(OnDeviceText.downloadingMessage(missing))
        }
        if (!ready) {
            throw OnDeviceException(
                "Couldn't download the language. Check your connection and free space, then try again."
            )
        }
        return translators.getOrPut("$source>$target") {
            Translation.getClient(
                TranslatorOptions.Builder()
                    .setSourceLanguage(sourceLanguage)
                    .setTargetLanguage(targetLanguage)
                    .build()
            )
        }
    }

    private fun requireSupported(tag: String): String =
        TranslateLanguage.fromLanguageTag(tag)
            ?: throw OnDeviceException("On-device mode doesn't support this language ($tag).")

    /** ML Kit only outputs Simplified Chinese; Android can convert the characters from API 29. */
    private fun toTraditional(text: String): String =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            Transliterator.getInstance("Hans-Hant").transliterate(text)
        } else {
            text
        }

    override fun close() {
        translators.values.forEach { it.close() }
        if (identifierDelegate.isInitialized()) identifier.close()
    }
}
