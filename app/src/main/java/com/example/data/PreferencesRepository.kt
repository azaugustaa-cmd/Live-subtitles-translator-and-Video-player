package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.core.BackdropStyle
import com.example.core.CaptureSourceMode
import com.example.core.ClaudeEffort
import com.example.core.ClaudeModel
import com.example.core.DisplayMode
import com.example.core.OverlaySettings
import com.example.core.ScanZoneBounds
import com.example.core.SubtitleColorPreset
import com.example.core.TranslationEngine
import com.example.core.TranslationTone
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.subGlassDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "subglass_prefs"
)

class PreferencesRepository(private val context: Context) {

    private object Keys {
        val SOURCE_LANG = stringPreferencesKey("source_lang")
        val TARGET_LANG = stringPreferencesKey("target_lang")
        val RECENT_TARGETS = stringPreferencesKey("recent_targets")
        val TONE = stringPreferencesKey("translation_tone")
        val ENGINE = stringPreferencesKey("translation_engine")
        val FALLBACK_ENGINE = stringPreferencesKey("fallback_engine")
        val CLAUDE_MODEL = stringPreferencesKey("claude_model")
        val CLAUDE_EFFORT = stringPreferencesKey("claude_effort")
        val QUICK_DRAFT = booleanPreferencesKey("show_quick_draft")
        val SEND_IMAGES = booleanPreferencesKey("send_images_to_api")
        val BACKDROP_STYLE = stringPreferencesKey("backdrop_style")
        val DISPLAY_MODE = stringPreferencesKey("display_mode")
        val COLOR_PRESET = stringPreferencesKey("color_preset")
        val FONT_SIZE = floatPreferencesKey("font_size_sp")
        val BACKDROP_OPACITY = floatPreferencesKey("backdrop_opacity")
        val BOTTOM_OFFSET = floatPreferencesKey("bottom_offset_pct")
        val SCAN_BAND_TOP = floatPreferencesKey("scan_band_top_pct")
        val SCAN_BAND_HEIGHT = floatPreferencesKey("scan_band_height_pct")
        val SCAN_BAND_LEFT = floatPreferencesKey("scan_band_left_pct")
        val SCAN_BAND_RIGHT = floatPreferencesKey("scan_band_right_pct")
        val AUTO_SCAN = booleanPreferencesKey("auto_scan_hardcoded")
        val SCAN_INTERVAL = longPreferencesKey("scan_interval_ms_3") // Renamed when the default became shorter.
        val SHOW_SHADOW = booleanPreferencesKey("show_text_shadow")
        val CAPTURE_MODE = stringPreferencesKey("capture_source_mode")
        val PASS_THROUGH = booleanPreferencesKey("pass_through_overlay")
        val BUBBLE_POS_X = floatPreferencesKey("bubble_pos_x")
        val BUBBLE_POS_Y = floatPreferencesKey("bubble_pos_y")
        val BUBBLE_LOCKED = booleanPreferencesKey("bubble_locked")
    }

    private fun Preferences.toOverlaySettings(): OverlaySettings {
        val recentsRaw = this[Keys.RECENT_TARGETS].orEmpty()
        val recents = if (recentsRaw.isBlank()) {
            listOf("en", "es", "ja", "ko", "fr")
        } else {
            recentsRaw.split(",").filter { it.isNotBlank() }.distinct().take(6)
        }
        val scanBounds = ScanZoneBounds.fromTopHeightLeftRight(
            top = this[Keys.SCAN_BAND_TOP] ?: ScanZoneBounds.DEFAULT_TOP,
            height = this[Keys.SCAN_BAND_HEIGHT] ?: ScanZoneBounds.DEFAULT_HEIGHT,
            left = this[Keys.SCAN_BAND_LEFT] ?: ScanZoneBounds.DEFAULT_LEFT,
            right = this[Keys.SCAN_BAND_RIGHT] ?: ScanZoneBounds.DEFAULT_RIGHT,
        )
        return OverlaySettings(
            sourceLanguageCode = this[Keys.SOURCE_LANG] ?: "auto",
            targetLanguageCode = this[Keys.TARGET_LANG] ?: "en",
            recentTargetCodes = recents,
            translationTone = TranslationTone.fromId(this[Keys.TONE] ?: "cinematic"),
            translationEngine = TranslationEngine.fromId(this[Keys.ENGINE].orEmpty()),
            fallbackEngine = TranslationEngine.HOSTED.firstOrNull { it.id == this[Keys.FALLBACK_ENGINE] },
            claudeModel = ClaudeModel.fromId(this[Keys.CLAUDE_MODEL].orEmpty()),
            claudeEffort = ClaudeEffort.fromId(this[Keys.CLAUDE_EFFORT].orEmpty()),
            showQuickDraft = this[Keys.QUICK_DRAFT] ?: true,
            sendImagesToApi = this[Keys.SEND_IMAGES] ?: false,
            backdropStyle = BackdropStyle.fromId(this[Keys.BACKDROP_STYLE] ?: "cover"),
            displayMode = DisplayMode.fromId(this[Keys.DISPLAY_MODE] ?: "dual"),
            colorPreset = SubtitleColorPreset.fromId(this[Keys.COLOR_PRESET] ?: "white"),
            fontSizeSp = this[Keys.FONT_SIZE] ?: 18f,
            backdropOpacity = this[Keys.BACKDROP_OPACITY] ?: 0.82f,
            bottomOffsetPercent = this[Keys.BOTTOM_OFFSET] ?: 0.08f,
            scanBandTopPercent = scanBounds.top,
            scanBandHeightPercent = scanBounds.height,
            scanBandLeftPercent = scanBounds.left,
            scanBandRightPercent = scanBounds.right,
            autoScanHardcoded = this[Keys.AUTO_SCAN] ?: true,
            scanIntervalMs = this[Keys.SCAN_INTERVAL] ?: 350L,
            showTextShadow = this[Keys.SHOW_SHADOW] ?: true,
            captureMode = CaptureSourceMode.fromId(this[Keys.CAPTURE_MODE] ?: "vision"),
            passThroughOverlay = this[Keys.PASS_THROUGH] ?: false,
            bubblePosX = (this[Keys.BUBBLE_POS_X] ?: 0.5f).let { if (it.isFinite()) it.coerceIn(0f, 1f) else 0.5f },
            bubblePosY = (this[Keys.BUBBLE_POS_Y] ?: 0.88f).let { if (it.isFinite()) it.coerceIn(0f, 1f) else 0.88f },
            bubbleLocked = this[Keys.BUBBLE_LOCKED] ?: false,
        )
    }

    val settingsFlow: Flow<OverlaySettings> = context.subGlassDataStore.data.map { prefs ->
        prefs.toOverlaySettings()
    }

    suspend fun updateSettings(transform: (OverlaySettings) -> OverlaySettings) {
        context.subGlassDataStore.edit { prefs ->
            val next = transform(prefs.toOverlaySettings())
            prefs[Keys.SOURCE_LANG] = next.sourceLanguageCode
            prefs[Keys.TARGET_LANG] = next.targetLanguageCode
            prefs[Keys.RECENT_TARGETS] = next.recentTargetCodes.take(6).joinToString(",")
            prefs[Keys.TONE] = next.translationTone.id
            prefs[Keys.ENGINE] = next.translationEngine.id
            prefs[Keys.FALLBACK_ENGINE] = next.fallbackEngine?.id.orEmpty()
            prefs[Keys.CLAUDE_MODEL] = next.claudeModel.id
            prefs[Keys.CLAUDE_EFFORT] = next.claudeEffort.id
            prefs[Keys.QUICK_DRAFT] = next.showQuickDraft
            prefs[Keys.SEND_IMAGES] = next.sendImagesToApi
            prefs[Keys.BACKDROP_STYLE] = next.backdropStyle.id
            prefs[Keys.DISPLAY_MODE] = next.displayMode.id
            prefs[Keys.COLOR_PRESET] = next.colorPreset.id
            prefs[Keys.FONT_SIZE] = next.fontSizeSp
            prefs[Keys.BACKDROP_OPACITY] = next.backdropOpacity
            prefs[Keys.BOTTOM_OFFSET] = next.bottomOffsetPercent
            val safeBounds = ScanZoneBounds.fromTopHeightLeftRight(
                top = next.scanBandTopPercent,
                height = next.scanBandHeightPercent,
                left = next.scanBandLeftPercent,
                right = next.scanBandRightPercent,
            )
            prefs[Keys.SCAN_BAND_TOP] = safeBounds.top
            prefs[Keys.SCAN_BAND_HEIGHT] = safeBounds.height
            prefs[Keys.SCAN_BAND_LEFT] = safeBounds.left
            prefs[Keys.SCAN_BAND_RIGHT] = safeBounds.right
            prefs[Keys.AUTO_SCAN] = next.autoScanHardcoded
            prefs[Keys.SCAN_INTERVAL] = next.scanIntervalMs
            prefs[Keys.SHOW_SHADOW] = next.showTextShadow
            prefs[Keys.CAPTURE_MODE] = next.captureMode.id
            prefs[Keys.PASS_THROUGH] = next.passThroughOverlay
            prefs[Keys.BUBBLE_POS_X] = next.bubblePosX.let { if (it.isFinite()) it.coerceIn(0f, 1f) else 0.5f }
            prefs[Keys.BUBBLE_POS_Y] = next.bubblePosY.let { if (it.isFinite()) it.coerceIn(0f, 1f) else 0.88f }
            prefs[Keys.BUBBLE_LOCKED] = next.bubbleLocked
        }
    }
}
