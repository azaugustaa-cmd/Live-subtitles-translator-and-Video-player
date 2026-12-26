package com.example.ui

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import android.provider.Settings
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.core.AiTranslationState
import com.example.core.BackdropStyle
import com.example.core.CaptureSourceMode
import com.example.core.ClaudeEffort
import com.example.core.ClaudeModel
import com.example.core.DisplayMode
import com.example.core.FrameDiffDetector
import com.example.core.ImportedMediaType
import com.example.core.LanguageCatalog
import com.example.core.MediaImportHelper
import com.example.core.OnDeviceText
import com.example.core.OverlaySettings
import com.example.core.SampleScene
import com.example.core.SampleScenes
import com.example.core.SrtParser
import com.example.core.SubtitleColorPreset
import com.example.core.SubtitleCue
import com.example.core.TranslationResult
import com.example.core.TranslationEngine
import com.example.core.TranslationTone
import com.example.data.ApiException
import com.example.data.ApiKeyStore
import com.example.data.ClaudeApi
import com.example.data.GeminiApi
import com.example.data.LanguagePacks
import com.example.data.LiveLine
import com.example.data.LiveScanner
import com.example.data.PackStatus
import com.example.data.PreferencesRepository
import com.example.data.SubtitleTranslators
import com.example.data.local.SubGlassDatabase
import com.example.data.local.TranslationRecordEntity
import com.example.overlay.OverlayRuntimeStatus
import com.example.overlay.OverlayStateBridge
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class LanguagePickerTarget { SOURCE, TARGET }

/** Progress of checking a newly entered key, or why it was turned down. */
data class ApiKeyCheck(val engine: TranslationEngine, val isChecking: Boolean, val error: String? = null)

data class MainUiState(
    val settings: OverlaySettings = OverlaySettings(),
    val activeScene: SampleScene = SampleScenes.ALL.first(),
    val localVideoUri: Uri? = null,
    val localVideoName: String = "",
    val localMediaType: ImportedMediaType = ImportedMediaType.NONE,
    val localImageBitmap: Bitmap? = null,
    val localPlaybackError: String? = null,
    val importedSrtName: String = "",
    val cues: List<SubtitleCue> = SampleScenes.ALL.first().cues,
    val currentCueIndex: Int = 0,
    val isPlayingSample: Boolean = false,
    val isVideoPlaying: Boolean = false,
    val isFullscreen: Boolean = false,
    val playbackPositionMs: Long = 0L,
    val videoDurationMs: Long = 0L,
    val showScanGuide: Boolean = true,
    val translationState: AiTranslationState = AiTranslationState.Idle,
    val overlayStatus: OverlayRuntimeStatus = OverlayRuntimeStatus(),
    val canDrawOverlays: Boolean = false,
    val isLanguageSheetOpen: Boolean = false,
    val isLanguageDownloadsOpen: Boolean = false,
    val isApiKeysOpen: Boolean = false,
    val apiKeyCheck: ApiKeyCheck? = null,
    val languagePickerTarget: LanguagePickerTarget = LanguagePickerTarget.TARGET,
    val manualInputText: String = "",
    val historySearchQuery: String = "",
    val favoritesOnly: Boolean = false,
)

class SubGlassViewModel @JvmOverloads constructor(
    application: Application,
    testTranslators: SubtitleTranslators? = null,
) : AndroidViewModel(application) {
    private val prefsRepo = PreferencesRepository(application.applicationContext)
    private val translators = testTranslators ?: SubtitleTranslators(
        context = application,
        onWaitingForDownload = ::showDownloadMessage,
        onHint = ::notifyUser,
    )
    private val apiKeys = ApiKeyStore.shared(application)
    private val dao = SubGlassDatabase.getInstance(application.applicationContext).translationDao()

    private val _uiState = MutableStateFlow(MainUiState())
    val uiState: StateFlow<MainUiState> = _uiState.asStateFlow()

    private val _snackbarMessage = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val snackbarMessage: SharedFlow<String> = _snackbarMessage.asSharedFlow()

    private val historyFilterFlow = _uiState
        .map { it.historySearchQuery.trim().lowercase() to it.favoritesOnly }
        .distinctUntilChanged()

    val historyRecords: StateFlow<List<TranslationRecordEntity>> = combine(
        dao.observeAll(),
        historyFilterFlow,
    ) { records, (query, favoritesOnly) ->
        if (query.isEmpty() && !favoritesOnly) return@combine records
        records.filter { record ->
            val matchesFav = !favoritesOnly || record.isFavorite
            val matchesQuery = query.isEmpty() ||
                record.originalText.contains(query, ignoreCase = true) ||
                record.translatedText.contains(query, ignoreCase = true) ||
                record.targetLanguageCode.contains(query, ignoreCase = true) ||
                record.sourceLanguageCode.contains(query, ignoreCase = true)
            matchesFav && matchesQuery
        }
    }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000L), emptyList())

    private var sampleTickerJob: Job? = null
    private var translateJob: Job? = null
    private var liveScanJob: Job? = null
    private val liveScanner = LiveScanner(viewModelScope, translators, show = ::showLiveLine)
    private var prefetchJob: Job? = null
    private var settingsPersistJob: Job? = null
    @Volatile
    private var hasPendingSliderPersist: Boolean = false
    private var pendingSliders: PendingSliderValues = PendingSliderValues()
    private var lastInAppFrameSignature: ByteArray? = null
    private var lastVisionOriginal: String = ""
    private var lastSavedOriginal: String = ""

    init {
        refreshOverlayPermission()

        viewModelScope.launch {
            prefsRepo.settingsFlow.collectLatest { settings ->
                if (hasPendingSliderPersist) return@collectLatest
                val current = _uiState.value
                val previousTarget = current.settings.targetLanguageCode
                val previousTone = current.settings.translationTone
                val previousEngine = current.settings.translationEngine
                if (current.settings != settings) {
                    _uiState.value = current.copy(settings = settings)
                }

                // Re-translate immediately when the user switches target language, tone or engine.
                if (
                    previousTarget != settings.targetLanguageCode ||
                    previousTone != settings.translationTone ||
                    previousEngine != settings.translationEngine
                ) {
                    lastVisionOriginal = ""
                    prefetchJob?.cancel()
                    val activeText = currentActiveSourceText()
                    if (activeText.isNotBlank() && _uiState.value.translationState !is AiTranslationState.Idle) {
                        translateTextCue(
                            activeText,
                            isHardcodedSource = settings.captureMode == CaptureSourceMode.HARDCODED_VISION,
                        )
                    } else if (_uiState.value.localMediaType == ImportedMediaType.IMAGE && _uiState.value.localVideoUri != null) {
                        scanImportedImage(force = true)
                    }
                    if (_uiState.value.cues.isNotEmpty()) {
                        prefetchUpcomingCues(_uiState.value.currentCueIndex)
                    }
                }
            }
        }

        viewModelScope.launch {
            OverlayStateBridge.status.collectLatest { status ->
                _uiState.value = _uiState.value.copy(overlayStatus = status)
            }
        }

        viewModelScope.launch {
            OverlayStateBridge.overlayTranslation.collectLatest { remote ->
                if (_uiState.value.overlayStatus.isServiceRunning && remote !is AiTranslationState.Idle) {
                    _uiState.value = _uiState.value.copy(translationState = remote)
                }
            }
        }
    }

    fun refreshOverlayPermission() {
        val granted = Settings.canDrawOverlays(getApplication())
        if (_uiState.value.canDrawOverlays != granted) {
            _uiState.value = _uiState.value.copy(canDrawOverlays = granted)
        }
    }

    fun notifyUser(message: String) {
        _snackbarMessage.tryEmit(message)
    }

    fun openLanguageMenu(target: LanguagePickerTarget = LanguagePickerTarget.TARGET) {
        _uiState.value = _uiState.value.copy(
            isLanguageSheetOpen = true,
            languagePickerTarget = target,
        )
    }

    fun closeLanguageMenu() {
        _uiState.value = _uiState.value.copy(isLanguageSheetOpen = false)
    }

    fun selectTargetLanguage(code: String) {
        val lang = LanguageCatalog.findTarget(code)
        viewModelScope.launch {
            prefsRepo.updateSettings { prev ->
                val updatedRecents = (listOf(lang.code) + prev.recentTargetCodes)
                    .distinct()
                    .take(6)
                prev.copy(
                    targetLanguageCode = lang.code,
                    recentTargetCodes = updatedRecents,
                )
            }
        }
        _uiState.value = _uiState.value.copy(isLanguageSheetOpen = false)
        _snackbarMessage.tryEmit("Translating subtitles to ${lang.englishName}")
    }

    fun selectSourceLanguage(code: String) {
        val lang = LanguageCatalog.findSource(code)
        viewModelScope.launch {
            prefsRepo.updateSettings { it.copy(sourceLanguageCode = lang.code) }
        }
        _uiState.value = _uiState.value.copy(isLanguageSheetOpen = false)
        _snackbarMessage.tryEmit("Source set to ${lang.englishName}")
    }

    fun swapLanguages() {
        val current = _uiState.value.settings
        if (current.sourceLanguageCode == "auto") {
            openLanguageMenu(LanguagePickerTarget.SOURCE)
            return
        }
        viewModelScope.launch {
            prefsRepo.updateSettings { prev ->
                prev.copy(
                    sourceLanguageCode = prev.targetLanguageCode,
                    targetLanguageCode = prev.sourceLanguageCode,
                    recentTargetCodes = (listOf(prev.sourceLanguageCode) + prev.recentTargetCodes)
                        .distinct()
                        .take(6),
                )
            }
        }
    }

    fun selectTranslationTone(tone: TranslationTone) {
        viewModelScope.launch {
            prefsRepo.updateSettings { it.copy(translationTone = tone) }
        }
    }

    val languagePackStatuses: StateFlow<Map<String, PackStatus>> = LanguagePacks.shared.statuses

    fun openLanguageDownloads() {
        _uiState.value = _uiState.value.copy(isLanguageDownloadsOpen = true)
        viewModelScope.launch(Dispatchers.IO) { LanguagePacks.shared.refresh() }
    }

    fun closeLanguageDownloads() {
        _uiState.value = _uiState.value.copy(isLanguageDownloadsOpen = false)
    }

    fun downloadLanguage(tag: String) = LanguagePacks.shared.download(tag)

    fun downloadAllLanguages() = LanguagePacks.shared.downloadAll(OnDeviceText.LANGUAGE_PACKS.map { it.tag })

    fun stopDownloadingLanguages() = LanguagePacks.shared.stopDownloadAll()

    fun deleteLanguage(tag: String) = LanguagePacks.shared.delete(tag)

    private fun showDownloadMessage(message: String) {
        // Called from the translation thread; UI state is only changed on the main one.
        viewModelScope.launch {
            val waiting = _uiState.value.translationState as? AiTranslationState.Translating ?: return@launch
            _uiState.value = _uiState.value.copy(translationState = waiting.copy(downloadMessage = message))
        }
    }

    fun selectTranslationEngine(engine: TranslationEngine) = withKeyFor(engine) {
        it.copy(translationEngine = engine)
    }

    fun selectFallbackEngine(engine: TranslationEngine?) = withKeyFor(engine) {
        it.copy(fallbackEngine = engine)
    }

    fun selectClaudeModel(model: ClaudeModel) = updateSettings { it.copy(claudeModel = model) }

    fun selectClaudeEffort(effort: ClaudeEffort) = updateSettings { it.copy(claudeEffort = effort) }

    fun updateQuickDraft(enabled: Boolean) = updateSettings { it.copy(showQuickDraft = enabled) }

    fun updateSendImages(enabled: Boolean) = updateSettings { it.copy(sendImagesToApi = enabled) }

    private fun updateSettings(change: (OverlaySettings) -> OverlaySettings) {
        viewModelScope.launch { prefsRepo.updateSettings(change) }
    }

    val savedApiKeys: StateFlow<Set<TranslationEngine>> = apiKeys.saved

    /** A choice that is waiting for the user to add the key it needs. */
    private var changeAwaitingKey: Pair<TranslationEngine, (OverlaySettings) -> OverlaySettings>? = null

    private fun withKeyFor(engine: TranslationEngine?, change: (OverlaySettings) -> OverlaySettings) {
        if (engine == null || engine == TranslationEngine.ON_DEVICE || engine in savedApiKeys.value) {
            updateSettings(change)
        } else {
            openApiKeys()
            changeAwaitingKey = engine to change
        }
    }

    fun openApiKeys() {
        changeAwaitingKey = null
        _uiState.value = _uiState.value.copy(isApiKeysOpen = true, apiKeyCheck = null)
    }

    fun closeApiKeys() {
        changeAwaitingKey = null
        _uiState.value = _uiState.value.copy(isApiKeysOpen = false, apiKeyCheck = null)
    }

    fun saveApiKey(engine: TranslationEngine, input: String) {
        // Pasted keys often carry line breaks or spaces, which are never part of a key.
        val key = input.filterNot(Char::isWhitespace)
        if (key.isEmpty() || _uiState.value.apiKeyCheck?.isChecking == true) return
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(apiKeyCheck = ApiKeyCheck(engine, isChecking = true))
            val error = try {
                withContext(Dispatchers.IO) {
                    val api = if (engine == TranslationEngine.CLAUDE) ClaudeApi() else GeminiApi()
                    api.checkKey(key)
                    apiKeys.save(engine, key)
                }
                null
            } catch (e: CancellationException) {
                throw e
            } catch (e: ApiException) {
                e.message
            } catch (e: Exception) {
                Log.e(TAG, "Couldn't store the ${engine.id} key", e)
                "Couldn't save the key on this phone."
            }
            _uiState.value = _uiState.value.copy(
                apiKeyCheck = error?.let { ApiKeyCheck(engine, isChecking = false, error = it) }
            )
            if (error == null) {
                changeAwaitingKey?.takeIf { it.first == engine }?.let { updateSettings(it.second) }
                changeAwaitingKey = null
            }
        }
    }

    fun removeApiKey(engine: TranslationEngine) {
        apiKeys.remove(engine)
        updateSettings {
            it.copy(
                translationEngine = if (it.translationEngine == engine) TranslationEngine.ON_DEVICE else it.translationEngine,
                fallbackEngine = it.fallbackEngine.takeIf { fallback -> fallback != engine },
            )
        }
    }

    /** The engine a "Retranslate" button should offer for this line, if any. */
    fun retranslateEngine(state: MainUiState, saved: Set<TranslationEngine>): TranslationEngine? {
        val result = (state.translationState as? AiTranslationState.Active)?.result ?: return null
        if (result.sentTo != null || result.originalText.isBlank()) return null
        return state.settings.fallbackEngine?.takeIf { it in saved }
            ?: TranslationEngine.CLAUDE.takeIf { it in saved }
            ?: saved.firstOrNull()
    }

    fun retranslateWith(engine: TranslationEngine) {
        val current = (_uiState.value.translationState as? AiTranslationState.Active)?.result ?: return
        val settings = _uiState.value.settings
        translateJob?.cancel()
        translateJob = viewModelScope.launch {
            _uiState.value = _uiState.value.copy(
                translationState = AiTranslationState.Translating(previewText = current.originalText)
            )
            val next = try {
                AiTranslationState.Active(
                    withContext(Dispatchers.IO) { translators.retranslate(current, engine, settings) }
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Retranslation failed", e)
                notifyUser(e.localizedMessage ?: "Couldn't retranslate this line.")
                AiTranslationState.Active(current)
            }
            _uiState.value = _uiState.value.copy(translationState = next)
        }
    }

    fun updateBackdropStyle(style: BackdropStyle) {
        viewModelScope.launch { prefsRepo.updateSettings { it.copy(backdropStyle = style) } }
    }

    fun updateDisplayMode(mode: DisplayMode) {
        viewModelScope.launch { prefsRepo.updateSettings { it.copy(displayMode = mode) } }
    }

    fun updateColorPreset(preset: SubtitleColorPreset) {
        viewModelScope.launch { prefsRepo.updateSettings { it.copy(colorPreset = preset) } }
    }

    private data class PendingSliderValues(
        val fontSizeSp: Float? = null,
        val backdropOpacity: Float? = null,
        val bottomOffsetPercent: Float? = null,
        val bubblePosY: Float? = null,
        val scanBandTopPercent: Float? = null,
        val scanBandHeightPercent: Float? = null,
        val scanBandLeftPercent: Float? = null,
        val scanBandRightPercent: Float? = null,
        val scanIntervalMs: Long? = null,
    )

    private fun updateSliderDebounced(
        transform: (OverlaySettings) -> OverlaySettings,
        updatePending: (PendingSliderValues) -> PendingSliderValues,
    ) {
        val next = transform(_uiState.value.settings)
        _uiState.value = _uiState.value.copy(settings = next)
        pendingSliders = updatePending(pendingSliders)
        hasPendingSliderPersist = true
        settingsPersistJob?.cancel()
        settingsPersistJob = viewModelScope.launch {
            delay(120L)
            val snapshot = pendingSliders
            pendingSliders = PendingSliderValues()
            prefsRepo.updateSettings { latest ->
                latest.copy(
                    fontSizeSp = snapshot.fontSizeSp ?: latest.fontSizeSp,
                    backdropOpacity = snapshot.backdropOpacity ?: latest.backdropOpacity,
                    bottomOffsetPercent = snapshot.bottomOffsetPercent ?: latest.bottomOffsetPercent,
                    bubblePosY = snapshot.bubblePosY ?: latest.bubblePosY,
                    scanBandTopPercent = snapshot.scanBandTopPercent ?: latest.scanBandTopPercent,
                    scanBandHeightPercent = snapshot.scanBandHeightPercent ?: latest.scanBandHeightPercent,
                    scanBandLeftPercent = snapshot.scanBandLeftPercent ?: latest.scanBandLeftPercent,
                    scanBandRightPercent = snapshot.scanBandRightPercent ?: latest.scanBandRightPercent,
                    scanIntervalMs = snapshot.scanIntervalMs ?: latest.scanIntervalMs,
                )
            }
            hasPendingSliderPersist = false
        }
    }

    fun updateFontSize(sizeSp: Float) {
        val safe = sizeSp.safeCoerceIn(12f, 36f, 18f)
        updateSliderDebounced(
            transform = { it.copy(fontSizeSp = safe) },
            updatePending = { it.copy(fontSizeSp = safe) },
        )
    }

    fun updateBackdropOpacity(opacity: Float) {
        val safe = opacity.safeCoerceIn(0.10f, 0.98f, 0.72f)
        updateSliderDebounced(
            transform = { it.copy(backdropOpacity = safe) },
            updatePending = { it.copy(backdropOpacity = safe) },
        )
    }

    private fun Float.safeCoerceIn(min: Float, max: Float, fallback: Float): Float =
        if (isFinite()) coerceIn(min, max) else fallback

    fun updateBottomOffset(offsetPercent: Float) {
        val clamped = offsetPercent.safeCoerceIn(0.04f, 0.45f, 0.08f)
        val nextPosY = (1f - clamped).safeCoerceIn(0f, 1f, 0.88f)
        updateSliderDebounced(
            transform = { it.copy(bottomOffsetPercent = clamped, bubblePosY = nextPosY) },
            updatePending = { it.copy(bottomOffsetPercent = clamped, bubblePosY = nextPosY) },
        )
    }

    fun updateBubblePosition(posX: Float, posY: Float) {
        val safeX = posX.safeCoerceIn(0f, 1f, _uiState.value.settings.bubblePosX.safeCoerceIn(0f, 1f, 0.5f))
        val safeY = posY.safeCoerceIn(0f, 1f, _uiState.value.settings.bubblePosY.safeCoerceIn(0f, 1f, 0.88f))
        _uiState.value = _uiState.value.copy(
            settings = _uiState.value.settings.copy(
                bubblePosX = safeX,
                bubblePosY = safeY,
            )
        )
        viewModelScope.launch {
            prefsRepo.updateSettings {
                it.copy(bubblePosX = safeX, bubblePosY = safeY)
            }
        }
    }

    fun resetBubblePosition() {
        updateBubblePosition(0.5f, 0.88f)
        _snackbarMessage.tryEmit("Subtitle bubble reset to original position")
    }

    fun toggleBubbleLocked() {
        val nextLocked = !_uiState.value.settings.bubbleLocked
        _uiState.value = _uiState.value.copy(
            settings = _uiState.value.settings.copy(bubbleLocked = nextLocked)
        )
        viewModelScope.launch {
            prefsRepo.updateSettings {
                it.copy(bubbleLocked = nextLocked)
            }
        }
        _snackbarMessage.tryEmit(
            if (nextLocked) "Subtitle bubble locked in place" else "Subtitle bubble unlocked — drag to move"
        )
    }

    fun updateScanBand(topPercent: Float, heightPercent: Float) {
        val current = _uiState.value.settings
        val bounds = com.example.core.ScanZoneBounds.fromTopHeightLeftRight(
            top = topPercent,
            height = heightPercent,
            left = current.scanBandLeftPercent,
            right = current.scanBandRightPercent,
        )
        applyScanZone(bounds)
    }

    fun updateScanZone(
        topPercent: Float,
        bottomPercent: Float,
        leftPercent: Float,
        rightPercent: Float,
    ) {
        val bounds = com.example.core.ScanZoneBounds.normalize(
            top = topPercent,
            bottom = bottomPercent,
            left = leftPercent,
            right = rightPercent,
        )
        applyScanZone(bounds)
    }

    fun resetScanZone() {
        applyScanZone(
            com.example.core.ScanZoneBounds(
                top = com.example.core.ScanZoneBounds.DEFAULT_TOP,
                bottom = com.example.core.ScanZoneBounds.DEFAULT_BOTTOM,
                left = com.example.core.ScanZoneBounds.DEFAULT_LEFT,
                right = com.example.core.ScanZoneBounds.DEFAULT_RIGHT,
            )
        )
        _snackbarMessage.tryEmit("Scan zone reset to default")
    }

    private fun applyScanZone(bounds: com.example.core.ScanZoneBounds) {
        lastInAppFrameSignature = null
        updateSliderDebounced(
            transform = {
                it.copy(
                    scanBandTopPercent = bounds.top,
                    scanBandHeightPercent = bounds.height,
                    scanBandLeftPercent = bounds.left,
                    scanBandRightPercent = bounds.right,
                )
            },
            updatePending = {
                it.copy(
                    scanBandTopPercent = bounds.top,
                    scanBandHeightPercent = bounds.height,
                    scanBandLeftPercent = bounds.left,
                    scanBandRightPercent = bounds.right,
                )
            },
        )
    }

    fun updateShowTextShadow(enabled: Boolean) {
        viewModelScope.launch { prefsRepo.updateSettings { it.copy(showTextShadow = enabled) } }
    }

    fun updateAutoScanHardcoded(enabled: Boolean) {
        viewModelScope.launch { prefsRepo.updateSettings { it.copy(autoScanHardcoded = enabled) } }
    }

    fun updateScanInterval(intervalMs: Long) {
        val safe = intervalMs.coerceIn(250L, 4000L)
        updateSliderDebounced(
            transform = { it.copy(scanIntervalMs = safe) },
            updatePending = { it.copy(scanIntervalMs = safe) },
        )
    }

    fun updateCaptureMode(mode: CaptureSourceMode) {
        viewModelScope.launch { prefsRepo.updateSettings { it.copy(captureMode = mode) } }
    }

    fun toggleScanGuide() {
        _uiState.value = _uiState.value.copy(showScanGuide = !_uiState.value.showScanGuide)
    }

    fun enterFullscreen() {
        _uiState.value = _uiState.value.copy(isFullscreen = true)
    }

    fun exitFullscreen() {
        _uiState.value = _uiState.value.copy(isFullscreen = false)
    }

    fun cycleDisplayMode() {
        val all = DisplayMode.entries
        val currentIdx = all.indexOf(_uiState.value.settings.displayMode)
        val next = all[(currentIdx + 1) % all.size]
        updateDisplayMode(next)
        _snackbarMessage.tryEmit("Subtitle layout: ${next.label}")
    }

    fun selectSampleScene(scene: SampleScene) {
        stopSamplePlayback()
        translateJob?.cancel()
        prefetchJob?.cancel()
        _uiState.value = _uiState.value.copy(
            localVideoUri = null,
            localVideoName = "",
            localMediaType = ImportedMediaType.NONE,
            localImageBitmap = null,
            localPlaybackError = null,
            importedSrtName = "",
            activeScene = scene,
            cues = scene.cues,
            currentCueIndex = 0,
            playbackPositionMs = 0L,
            videoDurationMs = 0L,
            translationState = AiTranslationState.Idle,
        )
    }

    fun onMediaPicked(uri: Uri) {
        stopSamplePlayback()
        prefetchJob?.cancel()
        translateJob?.cancel()
        liveScanJob?.cancel()
        liveScanner.reset()
        lastInAppFrameSignature = null
        lastVisionOriginal = ""
        translators.onNewVideo()

        viewModelScope.launch {
            val app = getApplication<Application>()
            val (displayName, mediaType) = withContext(Dispatchers.IO) {
                MediaImportHelper.tryPersistReadPermission(app, uri)
                val name = MediaImportHelper.resolveDisplayName(app, uri)
                val type = MediaImportHelper.resolveMediaType(app, uri, name)
                name to type
            }

            if (mediaType == ImportedMediaType.IMAGE) {
                val decoded = withContext(Dispatchers.IO) {
                    MediaImportHelper.decodeImageBitmap(app, uri)
                }
                _uiState.value = _uiState.value.copy(
                    localVideoUri = uri,
                    localVideoName = displayName,
                    localMediaType = ImportedMediaType.IMAGE,
                    localImageBitmap = decoded,
                    localPlaybackError = null,
                    cues = emptyList(),
                    importedSrtName = "",
                    currentCueIndex = 0,
                    isVideoPlaying = false,
                    playbackPositionMs = 0L,
                    videoDurationMs = 0L,
                    translationState = AiTranslationState.Idle,
                )
                if (decoded != null) {
                    _snackbarMessage.tryEmit("Picture loaded — scanning text & subtitles")
                    scanImportedImage(force = true)
                } else {
                    _snackbarMessage.tryEmit("Picture loaded, but format couldn't be decoded for text scan.")
                }
            } else {
                _uiState.value = _uiState.value.copy(
                    localVideoUri = uri,
                    localVideoName = displayName,
                    localMediaType = ImportedMediaType.VIDEO,
                    localImageBitmap = null,
                    localPlaybackError = null,
                    cues = emptyList(),
                    importedSrtName = "",
                    currentCueIndex = 0,
                    isVideoPlaying = true,
                    playbackPositionMs = 0L,
                    videoDurationMs = 0L,
                    translationState = AiTranslationState.Idle,
                )
                // Automatically switch into hardcoded subtitle vision scan mode when opening a video without SRT.
                updateCaptureMode(CaptureSourceMode.HARDCODED_VISION)
                _snackbarMessage.tryEmit("Video loaded — playing with Media3")
            }
        }
    }

    fun onPlaybackError(message: String?) {
        if (_uiState.value.localPlaybackError != message) {
            _uiState.value = _uiState.value.copy(localPlaybackError = message)
        }
    }

    fun scanImportedImage(force: Boolean = true) {
        val state = _uiState.value
        val uri = state.localVideoUri ?: return
        if (state.localMediaType != ImportedMediaType.IMAGE) return
        if (state.translationState is AiTranslationState.Translating && !force) return

        val settings = state.settings
        translateJob?.cancel()
        translateJob = viewModelScope.launch {
            try {
                _uiState.value = _uiState.value.copy(
                    translationState = AiTranslationState.Translating(isVisionScan = true)
                )
                val bitmap = state.localImageBitmap ?: withContext(Dispatchers.IO) {
                    MediaImportHelper.decodeImageBitmap(getApplication<Application>(), uri)
                }
                if (bitmap == null) {
                    _uiState.value = _uiState.value.copy(
                        translationState = AiTranslationState.Error(
                            "Could not decode this picture format for text translation."
                        )
                    )
                    return@launch
                }
                if (_uiState.value.localImageBitmap == null && _uiState.value.localVideoUri == uri) {
                    _uiState.value = _uiState.value.copy(localImageBitmap = bitmap)
                }

                val result = withContext(Dispatchers.IO) {
                    translators.translateFrame(bitmap, settings, manual = true)
                }

                if (result.detected && result.translatedText.isNotBlank()) {
                    val isNewLine = result.originalText != lastVisionOriginal
                    lastVisionOriginal = result.originalText
                    _uiState.value = _uiState.value.copy(
                        translationState = AiTranslationState.Active(result)
                    )
                    if (isNewLine) {
                        saveToHistoryIfNew(result, sourceLabel = _uiState.value.localVideoName.ifBlank { "Imported Picture" })
                    }
                } else {
                    _snackbarMessage.tryEmit("No readable text or subtitles found in this picture.")
                    _uiState.value = _uiState.value.copy(translationState = AiTranslationState.Idle)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Imported picture scan failed", e)
                _uiState.value = _uiState.value.copy(
                    translationState = AiTranslationState.Error(
                        e.localizedMessage ?: "Could not scan text from this picture."
                    )
                )
            }
        }
    }

    fun onSrtFilePicked(uri: Uri) {
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    getApplication<Application>().contentResolver.openInputStream(uri)?.use { stream ->
                        stream.bufferedReader().readText()
                    }.orEmpty()
                }
            }
            result.onSuccess { raw ->
                val parsed = SrtParser.parse(raw)
                if (parsed.isEmpty()) {
                    _snackbarMessage.tryEmit("Could not find valid SRT/VTT cues in that file.")
                } else {
                    val fileName = uri.lastPathSegment?.substringAfterLast("/") ?: "Subtitles.srt"
                    _uiState.value = _uiState.value.copy(
                        cues = parsed,
                        importedSrtName = fileName,
                        currentCueIndex = 0,
                        translationState = AiTranslationState.Idle,
                    )
                    updateCaptureMode(CaptureSourceMode.SUBTITLE_TRACK)
                    _snackbarMessage.tryEmit("Loaded ${parsed.size} subtitles from $fileName")
                    translateTextCue(parsed.first().text, isHardcodedSource = false)
                    prefetchUpcomingCues(0)
                }
            }.onFailure { err ->
                _snackbarMessage.tryEmit(err.localizedMessage ?: "Failed to read subtitle file.")
            }
        }
    }

    fun clearLocalVideo() {
        stopSamplePlayback()
        prefetchJob?.cancel()
        translateJob?.cancel()
        liveScanJob?.cancel()
        liveScanner.reset()
        lastVisionOriginal = ""
        val defaultScene = _uiState.value.activeScene
        _uiState.value = _uiState.value.copy(
            localVideoUri = null,
            localVideoName = "",
            localMediaType = ImportedMediaType.NONE,
            localImageBitmap = null,
            localPlaybackError = null,
            cues = defaultScene.cues,
            currentCueIndex = 0,
            isVideoPlaying = false,
            playbackPositionMs = 0L,
            videoDurationMs = 0L,
            translationState = AiTranslationState.Idle,
        )
    }

    fun toggleSamplePlayback() {
        if (_uiState.value.isPlayingSample) {
            stopSamplePlayback()
        } else {
            startSamplePlayback()
        }
    }

    private fun startSamplePlayback() {
        val cues = _uiState.value.cues
        if (cues.isEmpty()) return
        _uiState.value = _uiState.value.copy(isPlayingSample = true)
        sampleTickerJob?.cancel()
        sampleTickerJob = viewModelScope.launch {
            while (isActive) {
                val state = _uiState.value
                val cue = state.cues.getOrNull(state.currentCueIndex)
                if (cue != null) {
                    translateTextCue(cue.text, isHardcodedSource = cue.isHardcodedSource)
                    prefetchUpcomingCues(state.currentCueIndex)
                }
                delay(5600L)
                if (!isActive) break
                val nextIndex = (_uiState.value.currentCueIndex + 1) % _uiState.value.cues.size
                _uiState.value = _uiState.value.copy(currentCueIndex = nextIndex)
            }
        }
    }

    fun stopSamplePlayback() {
        sampleTickerJob?.cancel()
        sampleTickerJob = null
        _uiState.value = _uiState.value.copy(isPlayingSample = false)
    }

    fun stepCue(delta: Int) {
        val cues = _uiState.value.cues
        if (cues.isEmpty()) return
        val next = (_uiState.value.currentCueIndex + delta + cues.size) % cues.size
        _uiState.value = _uiState.value.copy(currentCueIndex = next)
        val cue = cues[next]
        translateTextCue(cue.text, isHardcodedSource = cue.isHardcodedSource)
        prefetchUpcomingCues(next)
    }

    fun onVideoPlaybackPosition(positionMs: Long, durationMs: Long, isPlaying: Boolean) {
        val state = _uiState.value
        val changed = state.playbackPositionMs != positionMs ||
            state.videoDurationMs != durationMs ||
            state.isVideoPlaying != isPlaying
        if (changed) {
            _uiState.value = state.copy(
                playbackPositionMs = positionMs,
                videoDurationMs = durationMs,
                isVideoPlaying = isPlaying,
            )
        }
        if (state.cues.isNotEmpty() && state.settings.captureMode == CaptureSourceMode.SUBTITLE_TRACK) {
            val matchIndex = state.cues.indexOfFirst { positionMs in it.startMs..it.endMs }
            if (matchIndex != -1 && matchIndex != state.currentCueIndex) {
                _uiState.value = _uiState.value.copy(currentCueIndex = matchIndex)
                translateTextCue(state.cues[matchIndex].text, isHardcodedSource = false)
                prefetchUpcomingCues(matchIndex)
            }
        }
    }

    /**
     * Captures a live frame from an in-app playing local video TextureView,
     * crops the subtitle band, checks pixel changes, and runs text recognition + translation
     * for hardcoded / burned-in subtitles!
     */
    fun scanHardcodedVideoFrame(frameBitmap: Bitmap, force: Boolean = false) {
        if (_uiState.value.localMediaType == ImportedMediaType.IMAGE) {
            if (!frameBitmap.isRecycled) frameBitmap.recycle()
            return
        }
        val settings = _uiState.value.settings
        if (!force && (!settings.autoScanHardcoded || translateJob?.isActive == true || liveScanJob?.isActive == true)) {
            frameBitmap.recycle()
            return
        }
        if (force) {
            translateJob?.cancel()
            liveScanner.reset()
            translateJob = viewModelScope.launch { useBand(frameBitmap, settings) { scanOnRequest(it, settings) } }
        } else {
            liveScanJob = viewModelScope.launch { useBand(frameBitmap, settings) { scanAutomatically(it, settings) } }
        }
    }

    /** Runs [use] on the part of the frame that subtitles are in, and recycles both. */
    private suspend fun useBand(frame: Bitmap, settings: OverlaySettings, use: suspend (Bitmap) -> Unit) {
        val band = try {
            withContext(Dispatchers.Default) {
                FrameDiffDetector.cropSubtitleBand(
                    source = frame,
                    bandTopPercent = settings.scanBandTopPercent,
                    bandHeightPercent = settings.scanBandHeightPercent,
                    bandLeftPercent = settings.scanBandLeftPercent,
                    bandRightPercent = settings.scanBandRightPercent,
                )
            }
        } finally {
            frame.recycle()
        }
        try {
            use(band)
        } finally {
            band.recycle()
        }
    }

    private suspend fun scanAutomatically(band: Bitmap, settings: OverlaySettings) {
        val signature = withContext(Dispatchers.Default) { FrameDiffDetector.computeSignature(band) }
        // Solid or unchanged pictures aren't worth reading.
        if (!FrameDiffDetector.hasReadableContrast(signature)) {
            liveScanner.onEmptyFrame()
            return
        }
        if (!FrameDiffDetector.hasMeaningfulChange(lastInAppFrameSignature, signature)) {
            liveScanner.checkStillFrame(settings)
            return
        }
        lastInAppFrameSignature = signature
        // Look again even if the picture stays still: the reader can overlook a line.
        if (!liveScanner.scan(band, settings)) lastInAppFrameSignature = null
    }

    private fun showLiveLine(line: LiveLine) {
        val next = when (line) {
            LiveLine.Cleared -> AiTranslationState.Idle
            LiveLine.Working -> AiTranslationState.Translating(isVisionScan = true, isAutomatic = true)
            is LiveLine.Failed -> AiTranslationState.Error(line.message)
            is LiveLine.Shown -> AiTranslationState.Active(line.result)
        }
        _uiState.value = _uiState.value.copy(translationState = next)
        if (line is LiveLine.Shown && !line.isDraft) onFrameTranslated(line.result)
    }

    private fun onFrameTranslated(result: TranslationResult) {
        if (result.originalText == lastVisionOriginal) return
        lastVisionOriginal = result.originalText
        saveToHistoryIfNew(result, sourceLabel = _uiState.value.localVideoName.ifBlank { "Hardcoded Video" })
    }

    private suspend fun scanOnRequest(band: Bitmap, settings: OverlaySettings) {
        _uiState.value = _uiState.value.copy(translationState = AiTranslationState.Translating(isVisionScan = true))
        val next = try {
            val result = withContext(Dispatchers.IO) { translators.translateFrame(band, settings, manual = true) }
            if (result.detected && result.translatedText.isNotBlank()) {
                onFrameTranslated(result)
                AiTranslationState.Active(result)
            } else {
                _snackbarMessage.tryEmit("No hardcoded subtitle detected in the scan band.")
                AiTranslationState.Idle
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Hardcoded video frame scan failed", e)
            AiTranslationState.Error(e.localizedMessage ?: "Could not scan video subtitle frame.")
        }
        _uiState.value = _uiState.value.copy(translationState = next)
    }

    fun onManualInputChanged(text: String) {
        _uiState.value = _uiState.value.copy(manualInputText = text)
    }

    fun translateManualInput() {
        val text = _uiState.value.manualInputText.trim()
        if (text.isEmpty()) {
            _snackbarMessage.tryEmit("Type or paste a subtitle line first.")
            return
        }
        translateTextCue(text, isHardcodedSource = false)
    }

    private fun translateTextCue(text: String, isHardcodedSource: Boolean) {
        val settings = _uiState.value.settings
        translateJob?.cancel()

        // Zero-latency path: bypass spinner completely when already cached or prefetched.
        val cached = translators.cached(text, settings)
        if (cached != null) {
            _uiState.value = _uiState.value.copy(
                translationState = AiTranslationState.Active(cached)
            )
            saveToHistoryIfNew(
                cached,
                sourceLabel = when {
                    _uiState.value.localVideoName.isNotBlank() -> _uiState.value.localVideoName
                    _uiState.value.importedSrtName.isNotBlank() -> _uiState.value.importedSrtName
                    else -> _uiState.value.activeScene.title
                },
            )
            return
        }

        translateJob = viewModelScope.launch {
            _uiState.value = _uiState.value.copy(
                translationState = AiTranslationState.Translating(
                    previewText = text,
                    isVisionScan = isHardcodedSource,
                )
            )
            try {
                val result = withContext(Dispatchers.IO) {
                    translators.translateText(text, settings)
                }
                _uiState.value = _uiState.value.copy(
                    translationState = AiTranslationState.Active(result)
                )
                saveToHistoryIfNew(
                    result,
                    sourceLabel = when {
                        _uiState.value.localVideoName.isNotBlank() -> _uiState.value.localVideoName
                        _uiState.value.importedSrtName.isNotBlank() -> _uiState.value.importedSrtName
                        else -> _uiState.value.activeScene.title
                    },
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Subtitle translation failed", e)
                _uiState.value = _uiState.value.copy(
                    translationState = AiTranslationState.Error(
                        e.localizedMessage ?: "Translation failed. Please retry."
                    )
                )
            }
        }
    }

    /**
     * Silently translates the next 2 subtitle cues into cache while the current cue is displayed
     * so upcoming cues render instantly with zero network wait.
     */
    private fun prefetchUpcomingCues(currentIndex: Int) {
        val state = _uiState.value
        val cues = state.cues
        if (cues.size <= 1) return
        val settings = state.settings
        val upcoming = (1..2).mapNotNull { offset ->
            val idx = currentIndex + offset
            if (idx in cues.indices) {
                val text = cues[idx].text
                if (translators.cached(text, settings) == null
                ) {
                    text
                } else {
                    null
                }
            } else {
                null
            }
        }
        if (upcoming.isEmpty()) return

        prefetchJob?.cancel()
        prefetchJob = viewModelScope.launch(Dispatchers.IO) {
            for (line in upcoming) {
                if (!isActive) break
                translators.prefetch(line, settings)
            }
        }
    }

    private fun saveToHistoryIfNew(result: TranslationResult, sourceLabel: String) {
        if (result.originalText.isBlank() || result.translatedText.isBlank()) return
        val signature = "${result.originalText}|${_uiState.value.settings.targetLanguageCode}"
        if (signature == lastSavedOriginal) return
        lastSavedOriginal = signature

        viewModelScope.launch(Dispatchers.IO) {
            dao.insert(
                TranslationRecordEntity(
                    originalText = result.originalText,
                    translatedText = result.translatedText,
                    sourceLanguageCode = result.sourceLanguageCode,
                    targetLanguageCode = _uiState.value.settings.targetLanguageCode,
                    sourceLabel = sourceLabel,
                    fromFrameVision = result.fromFrameVision,
                    latencyMs = result.latencyMs,
                )
            )
        }
    }

    fun updateHistorySearch(query: String) {
        _uiState.value = _uiState.value.copy(historySearchQuery = query)
    }

    fun toggleFavoritesOnly() {
        _uiState.value = _uiState.value.copy(favoritesOnly = !_uiState.value.favoritesOnly)
    }

    fun toggleFavorite(record: TranslationRecordEntity) {
        viewModelScope.launch(Dispatchers.IO) {
            dao.setFavorite(record.id, !record.isFavorite)
        }
    }

    fun deleteRecord(record: TranslationRecordEntity) {
        viewModelScope.launch(Dispatchers.IO) {
            dao.deleteById(record.id)
        }
    }

    fun clearAllHistory() {
        viewModelScope.launch(Dispatchers.IO) {
            dao.clearAll()
            translators.clearCache()
        }
        _snackbarMessage.tryEmit("Transcript log cleared")
    }

    private fun currentActiveSourceText(): String {
        val state = _uiState.value
        val activeText = (state.translationState as? AiTranslationState.Active)?.result?.originalText
        return when {
            !activeText.isNullOrBlank() -> activeText
            state.manualInputText.isNotBlank() -> state.manualInputText
            else -> state.cues.getOrNull(state.currentCueIndex)?.text.orEmpty()
        }
    }

    override fun onCleared() {
        stopSamplePlayback()
        prefetchJob?.cancel()
        settingsPersistJob?.cancel()
        translators.close()
        super.onCleared()
    }

    companion object {
        private const val TAG = "SubGlassViewModel"
    }
}
