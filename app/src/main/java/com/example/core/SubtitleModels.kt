package com.example.core

import androidx.annotation.DrawableRes
import com.example.R

data class SubtitleCue(
    val index: Int,
    val startMs: Long,
    val endMs: Long,
    val text: String,
    val isHardcodedSource: Boolean = false,
)

enum class BackdropStyle(val id: String, val label: String) {
    FROSTED_GLASS("glass", "Glass"),
    CINEMA_BOX("box", "Cinema Box"),
    COVER_MASK("cover", "Cover Hardsub"),
    SHADOW_ONLY("shadow", "Clear");

    companion object {
        fun fromId(id: String): BackdropStyle =
            entries.firstOrNull { it.id == id } ?: FROSTED_GLASS
    }
}

enum class DisplayMode(val id: String, val label: String) {
    TRANSLATED_ONLY("translated", "Replace"),
    DUAL_STACKED("dual", "Dual"),
    ORIGINAL_ABOVE("orig_above", "Orig + AI");

    companion object {
        fun fromId(id: String): DisplayMode =
            entries.firstOrNull { it.id == id } ?: DUAL_STACKED
    }
}

enum class SubtitleColorPreset(val id: String, val label: String, val colorArgb: Long) {
    WHITE("white", "White", 0xFFFFFFFFL),
    AMBER("amber", "Amber", 0xFFFFD166L),
    CYAN("cyan", "Cyan", 0xFF7CE8FFL),
    MINT("mint", "Mint", 0xFF8EF6CCL);

    companion object {
        fun fromId(id: String): SubtitleColorPreset =
            entries.firstOrNull { it.id == id } ?: WHITE
    }
}

enum class CaptureSourceMode(val id: String, val label: String) {
    HARDCODED_VISION("vision", "Hardcoded Scan"),
    SUBTITLE_TRACK("track", "Subtitle Track");

    companion object {
        fun fromId(id: String): CaptureSourceMode =
            entries.firstOrNull { it.id == id } ?: HARDCODED_VISION
    }
}

/** [keyPageUrl] is where the user creates a key, for engines that need one. */
enum class TranslationEngine(val id: String, val label: String, val keyPageUrl: String? = null) {
    ON_DEVICE("on_device", "On-device"),
    GEMINI("gemini", "Gemini", "https://aistudio.google.com/apikey"),
    CLAUDE("claude", "Claude", "https://platform.claude.com/settings/keys");

    companion object {
        /** Engines that send text to a service, using the user's own key. */
        val HOSTED: List<TranslationEngine> = entries - ON_DEVICE

        fun fromId(id: String): TranslationEngine =
            entries.firstOrNull { it.id == id } ?: ON_DEVICE
    }
}

/** [supportsFallback]: another model may answer if this one declines a line. */
enum class ClaudeModel(val id: String, val label: String, val note: String, val supportsFallback: Boolean) {
    HAIKU("claude-haiku-5-5", "Haiku", "Haiku 5.5: fastest and by far the cheapest.", false),
    SONNET("claude-sonnet-5-6", "Sonnet", "Sonnet 5.6: costs about 20 times as much as Haiku.", true),
    OPUS("claude-opus-5-6", "Opus", "Opus 5.6: the most capable, at about 40 times the cost of Haiku.", true);

    companion object {
        fun fromId(id: String): ClaudeModel = entries.firstOrNull { it.id == id } ?: HAIKU
    }
}

enum class ClaudeEffort(val id: String, val label: String) {
    LOW("low", "Low"),
    MEDIUM("medium", "Medium"),
    HIGH("high", "High");

    companion object {
        fun fromId(id: String): ClaudeEffort = entries.firstOrNull { it.id == id } ?: LOW
    }
}

enum class ImportedMediaType {
    NONE,
    VIDEO,
    IMAGE,
}

data class OverlaySettings(
    val sourceLanguageCode: String = "auto",
    val targetLanguageCode: String = "en",
    val recentTargetCodes: List<String> = listOf("en", "es", "ja", "ko", "fr"),
    val translationTone: TranslationTone = TranslationTone.CINEMATIC,
    val translationEngine: TranslationEngine = TranslationEngine.ON_DEVICE,
    /** Used when [translationEngine] is on-device and fails; null to skip the line. */
    val fallbackEngine: TranslationEngine? = null,
    val claudeModel: ClaudeModel = ClaudeModel.HAIKU,
    val claudeEffort: ClaudeEffort = ClaudeEffort.LOW,
    val sendImagesToApi: Boolean = false,
    /** Shows the on-device translation until the one from an API arrives. */
    val showQuickDraft: Boolean = true,
    val backdropStyle: BackdropStyle = BackdropStyle.COVER_MASK,
    val displayMode: DisplayMode = DisplayMode.DUAL_STACKED,
    val colorPreset: SubtitleColorPreset = SubtitleColorPreset.WHITE,
    val fontSizeSp: Float = 18f,
    val backdropOpacity: Float = 0.82f,
    val bottomOffsetPercent: Float = 0.08f,
    val scanBandTopPercent: Float = 0.72f,
    val scanBandHeightPercent: Float = 0.22f,
    val scanBandLeftPercent: Float = 0.0f,
    val scanBandRightPercent: Float = 1.0f,
    val autoScanHardcoded: Boolean = true,
    val scanIntervalMs: Long = 350L,
    val showTextShadow: Boolean = true,
    val captureMode: CaptureSourceMode = CaptureSourceMode.HARDCODED_VISION,
    val passThroughOverlay: Boolean = false,
    val bubblePosX: Float = 0.5f,
    val bubblePosY: Float = 0.88f,
    val bubbleLocked: Boolean = false,
) {
    val scanBandBottomPercent: Float
        get() = (scanBandTopPercent + scanBandHeightPercent).let {
            if (it.isFinite()) it.coerceIn(ScanZoneBounds.MIN_HEIGHT, 1f) else ScanZoneBounds.DEFAULT_BOTTOM
        }
}

/** Normalized [0..1] rectangle for the hardcoded subtitle scan zone. */
data class ScanZoneBounds(
    val top: Float,
    val bottom: Float,
    val left: Float,
    val right: Float,
) {
    val height: Float get() = (bottom - top).coerceAtLeast(MIN_HEIGHT)
    val width: Float get() = (right - left).coerceAtLeast(MIN_WIDTH)

    companion object {
        const val DEFAULT_TOP = 0.72f
        const val DEFAULT_BOTTOM = 0.94f
        const val DEFAULT_HEIGHT = 0.22f
        const val DEFAULT_LEFT = 0.0f
        const val DEFAULT_RIGHT = 1.0f
        const val MIN_HEIGHT = 0.08f
        const val MIN_WIDTH = 0.12f

        private fun Float.finiteOr(fallback: Float): Float = if (isFinite()) this else fallback

        fun normalize(
            top: Float,
            bottom: Float,
            left: Float,
            right: Float,
        ): ScanZoneBounds {
            val rawTop = top.finiteOr(DEFAULT_TOP).coerceIn(0f, 1f)
            val rawBottom = bottom.finiteOr(DEFAULT_BOTTOM).coerceIn(0f, 1f)
            val rawLeft = left.finiteOr(DEFAULT_LEFT).coerceIn(0f, 1f)
            val rawRight = right.finiteOr(DEFAULT_RIGHT).coerceIn(0f, 1f)

            val maxTop = (1f - MIN_HEIGHT).coerceAtLeast(0f)
            val safeTop = rawTop.coerceIn(0f, maxTop)
            val safeBottom = rawBottom.coerceIn((safeTop + MIN_HEIGHT).coerceAtMost(1f), 1f)
            val maxLeft = (1f - MIN_WIDTH).coerceAtLeast(0f)
            val safeLeft = rawLeft.coerceIn(0f, maxLeft)
            val safeRight = rawRight.coerceIn((safeLeft + MIN_WIDTH).coerceAtMost(1f), 1f)

            return ScanZoneBounds(
                top = safeTop,
                bottom = safeBottom,
                left = safeLeft,
                right = safeRight,
            )
        }

        fun fromTopHeightLeftRight(
            top: Float,
            height: Float,
            left: Float = DEFAULT_LEFT,
            right: Float = DEFAULT_RIGHT,
        ): ScanZoneBounds {
            val maxTop = (1f - MIN_HEIGHT).coerceAtLeast(0f)
            val safeTop = top.finiteOr(DEFAULT_TOP).coerceIn(0f, maxTop)
            val maxHeight = (1f - safeTop).coerceAtLeast(MIN_HEIGHT)
            val safeHeight = height.finiteOr(DEFAULT_HEIGHT).coerceIn(MIN_HEIGHT, maxHeight)
            return normalize(
                top = safeTop,
                bottom = safeTop + safeHeight,
                left = left,
                right = right,
            )
        }
    }
}

data class TranslationResult(
    val detected: Boolean,
    val sourceLanguageCode: String,
    val originalText: String,
    val translatedText: String,
    val modelUsed: String,
    val latencyMs: Long,
    val fromFrameVision: Boolean,
    /** The service this line was sent to; null when it stayed on the phone. */
    val sentTo: TranslationEngine? = null,
)

sealed interface AiTranslationState {
    data object Idle : AiTranslationState
    data class Translating(
        val previewText: String = "",
        val isVisionScan: Boolean = false,
        val downloadMessage: String? = null,
        /** Started by itself, so it is shown as discreetly as possible. */
        val isAutomatic: Boolean = false,
    ) : AiTranslationState
    data class Active(val result: TranslationResult) : AiTranslationState
    data class Error(val message: String) : AiTranslationState
}

data class SampleScene(
    val id: String,
    val title: String,
    val subtitle: String,
    val sourceHintCode: String,
    @DrawableRes val backdropRes: Int,
    val cues: List<SubtitleCue>,
)

object SampleScenes {
    val ALL: List<SampleScene> = listOf(
        SampleScene(
            id = "tokyo_rain",
            title = "Midnight Rain in Shimokitazawa",
            subtitle = "Japanese · Burned-in film dialogue",
            sourceHintCode = "ja",
            backdropRes = R.drawable.img_cinema_scene,
            cues = listOf(
                SubtitleCue(1, 0L, 5500L, "雨が止むまで、ここで少し待っていようか。", isHardcodedSource = true),
                SubtitleCue(2, 5500L, 11000L, "終電はもう行ってしまったみたいだね。", isHardcodedSource = true),
                SubtitleCue(3, 11000L, 16500L, "でも、この静かな夜が少しだけ好きになったよ。", isHardcodedSource = true),
                SubtitleCue(4, 16500L, 22000L, "いつかまた同じ場所で会えたらいいね。", isHardcodedSource = true),
            ),
        ),
        SampleScene(
            id = "coastal_express",
            title = "Last Train to Amalfi",
            subtitle = "Spanish · Coastal drama captions",
            sourceHintCode = "es",
            backdropRes = R.drawable.img_studio_scene,
            cues = listOf(
                SubtitleCue(1, 0L, 5500L, "Mira cómo cambia el mar justo antes del anochecer.", isHardcodedSource = true),
                SubtitleCue(2, 5500L, 11000L, "Nunca imaginé que el silencio pudiera sonar tan fuerte.", isHardcodedSource = true),
                SubtitleCue(3, 11000L, 16500L, "Guarda este instante antes de que lleguemos a la estación.", isHardcodedSource = true),
                SubtitleCue(4, 16500L, 22000L, "A veces los desvíos nos llevan exactamente adonde pertenecemos.", isHardcodedSource = true),
            ),
        ),
    )
}
