package com.example.overlay

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.text.TextUtils
import android.text.SpannableString
import android.text.Spanned
import android.text.style.RelativeSizeSpan
import android.util.DisplayMetrics
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.example.MainActivity
import com.example.R
import com.example.core.AiTranslationState
import com.example.core.BackdropStyle
import com.example.core.DisplayMode
import com.example.core.FrameDiffDetector
import com.example.core.LanguageCatalog
import com.example.core.OverlaySettings
import com.example.core.TranslationResult
import com.example.data.LiveLine
import com.example.data.LiveScanner
import com.example.data.PreferencesRepository
import com.example.data.SubtitleTranslators
import com.example.data.local.SubGlassDatabase
import com.example.data.local.TranslationRecordEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class SubtitleOverlayService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var windowManager: WindowManager
    private lateinit var translators: SubtitleTranslators
    private lateinit var liveScanner: LiveScanner
    private lateinit var prefsRepository: PreferencesRepository
    private lateinit var database: SubGlassDatabase

    private var controlPillView: View? = null
    private var controlPillParams: WindowManager.LayoutParams? = null
    private var quickLanguageMenuView: View? = null
    private var subtitleBannerView: FrameLayout? = null
    private var subtitleContentBox: LinearLayout? = null
    private var bubbleLockTouchWrapper: FrameLayout? = null
    private var bubbleLockButton: ImageView? = null
    private var subtitleBannerParams: WindowManager.LayoutParams? = null
    private var originalTextView: TextView? = null
    private var translatedTextView: TextView? = null
    private var pillLangTextView: TextView? = null
    private var pillStatusDot: View? = null

    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var scanJob: Job? = null
    private var lastFrameSignature: ByteArray? = null
    private var lastOriginalLine: String = ""
    private var isShowingDownloadMessage = false
    private var isQuickMenuVisible = false
    private var isLockButtonVisible = false
    private var currentSettings: OverlaySettings = OverlaySettings()

    private val mainHandler = Handler(Looper.getMainLooper())
    private val hideLockRunnable = Runnable { hideBubbleLockButton() }
    private val virtualDisplayCallback = object : VirtualDisplay.Callback() {
        override fun onStopped() {
            Log.i(TAG, "VirtualDisplay stopped")
        }
    }

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            Log.i(TAG, "MediaProjection stopped by system")
            stopScreenCapture()
            stopSelf()
        }

        override fun onCapturedContentResize(width: Int, height: Int) {
            if (width <= 0 || height <= 0) return
            val evenW = maxOf(320, (width / 2) * 2)
            val evenH = maxOf(240, (height / 2) * 2)
            val vd = virtualDisplay ?: return
            val currentReader = imageReader
            if (currentReader != null && currentReader.width == evenW && currentReader.height == evenH) {
                return
            }
            Log.d(TAG, "Resizing VirtualDisplay capture surface to ${evenW}x${evenH}")
            try {
                val (_, _, density) = resolveScreenMetrics()
                val newReader = ImageReader.newInstance(evenW, evenH, PixelFormat.RGBA_8888, 2)
                vd.resize(evenW, evenH, density)
                vd.surface = newReader.surface
                imageReader = newReader
                currentReader?.close()
                lastFrameSignature = null
            } catch (e: Exception) {
                Log.w(TAG, "Failed resizing VirtualDisplay surface", e)
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        translators = SubtitleTranslators(
            context = this,
            onWaitingForDownload = { message -> mainHandler.post { showDownloadMessage(message) } },
            onHint = { message ->
                mainHandler.post { Toast.makeText(this, message, Toast.LENGTH_LONG).show() }
            },
        )
        liveScanner = LiveScanner(serviceScope, translators, show = ::showLiveLine)
        prefsRepository = PreferencesRepository(applicationContext)
        database = SubGlassDatabase.getInstance(applicationContext)
        createNotificationChannel()

        serviceScope.launch {
            prefsRepository.settingsFlow.collectLatest { settings ->
                val targetChanged = settings.targetLanguageCode != currentSettings.targetLanguageCode ||
                    settings.translationTone != currentSettings.translationTone ||
                    settings.translationEngine != currentSettings.translationEngine
                currentSettings = settings
                applyOverlayAppearance(settings)
                updatePillLanguageLabel(settings)
                if (targetChanged && lastOriginalLine.isNotBlank()) {
                    retranslateActiveLine(lastOriginalLine, settings)
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }

        if (!Settings.canDrawOverlays(this)) {
            OverlayStateBridge.updateStatus {
                it.copy(lastError = "Overlay permission required to draw subtitles over video apps.")
            }
            stopSelf()
            return START_NOT_STICKY
        }

        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
            ?: Activity.RESULT_CANCELED
        val projectionData: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent?.getParcelableExtra(EXTRA_PROJECTION_DATA, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent?.getParcelableExtra(EXTRA_PROJECTION_DATA)
        }

        if (resultCode != Activity.RESULT_OK || projectionData == null) {
            OverlayStateBridge.updateStatus {
                it.copy(
                    isCapturingScreen = false,
                    lastError = "Screen capture permission is required to read hardcoded subtitles.",
                )
            }
            stopSelf()
            return START_NOT_STICKY
        }

        val notification = buildNotification()
        val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
        } else {
            0
        }
        try {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, fgsType)
        } catch (e: SecurityException) {
            Log.e(TAG, "Cannot start mediaProjection foreground service", e)
            OverlayStateBridge.updateStatus {
                it.copy(
                    isServiceRunning = false,
                    isCapturingScreen = false,
                    lastError = "Screen capture permission denied by system.",
                )
            }
            stopSelf()
            return START_NOT_STICKY
        }

        setupOverlayViews()
        OverlayStateBridge.updateStatus {
            it.copy(isServiceRunning = true, lastError = null)
        }
        startScreenCapture(resultCode, projectionData)

        return START_NOT_STICKY
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val (rawW, rawH, rawDensity) = resolveScreenMetrics()
        // Reposition subtitle banner cleanly for new portrait/landscape screen height.
        applyOverlayAppearance(currentSettings)
        // Clamp floating control pill inside the rotated viewport.
        controlPillView?.let { pill ->
            controlPillParams?.let { params ->
                params.x = params.x.coerceIn(0, maxOf(0, rawW - dp(88)))
                params.y = params.y.coerceIn(dp(24), maxOf(dp(24), rawH - dp(80)))
                runCatching { windowManager.updateViewLayout(pill, params) }
            }
        }
        // Resize VirtualDisplay capture surface to match rotated screen aspect ratio.
        val vd = virtualDisplay ?: return
        val currentReader = imageReader ?: return
        val screenW = maxOf(320, (rawW / 2) * 2)
        val screenH = maxOf(240, (rawH / 2) * 2)
        val scale = minOf(1f, 768f / maxOf(screenW, screenH).toFloat())
        val targetW = maxOf(320, ((screenW * scale).toInt() / 2) * 2)
        val targetH = maxOf(240, ((screenH * scale).toInt() / 2) * 2)
        val targetDensity = maxOf(DisplayMetrics.DENSITY_LOW, (rawDensity * scale).toInt())
        if (currentReader.width != targetW || currentReader.height != targetH) {
            runCatching {
                val newReader = ImageReader.newInstance(targetW, targetH, PixelFormat.RGBA_8888, 2)
                vd.resize(targetW, targetH, targetDensity)
                vd.surface = newReader.surface
                imageReader = newReader
                currentReader.close()
                lastFrameSignature = null
                Log.d(TAG, "Rotated overlay capture surface to ${targetW}x${targetH}")
            }.onFailure { err ->
                Log.w(TAG, "Failed resizing overlay capture on orientation change", err)
            }
        }
    }

    override fun onDestroy() {
        stopScreenCapture()
        removeOverlayViews()
        OverlayStateBridge.resetServiceState()
        serviceScope.cancel()
        translators.close()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun overlayWindowType(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

    private fun setupOverlayViews() {
        if (controlPillView != null) return

        // 1. Draggable floating control pill
        val pill = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(24).toFloat()
                setColor(Color.parseColor("#E6121620"))
                setStroke(dp(1), Color.parseColor("#5529D3FF"))
            }
            elevation = dp(8).toFloat()
        }

        val statusDot = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(8), dp(8)).apply {
                marginEnd = dp(8)
            }
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#30E3A2"))
            }
        }
        pillStatusDot = statusDot

        val langLabel = TextView(this).apply {
            setTextColor(Color.parseColor("#F4F7FC"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
            text = "${LanguageCatalog.findTarget(currentSettings.targetLanguageCode).flagEmoji} ${currentSettings.targetLanguageCode.uppercase()}"
            setPadding(0, 0, dp(8), 0)
        }
        pillLangTextView = langLabel

        val stopLabel = TextView(this).apply {
            setTextColor(Color.parseColor("#FF8A8A"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
            text = "✕"
            setPadding(dp(8), dp(2), dp(2), dp(2))
            setOnClickListener { stopSelf() }
        }

        pill.addView(statusDot)
        pill.addView(langLabel)
        pill.addView(stopLabel)

        val pillParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayWindowType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            x = dp(16)
            y = dp(96)
        }

        attachDragAndTapHandler(pill, pillParams) {
            toggleQuickLanguageMenu()
        }

        controlPillParams = pillParams
        controlPillView = pill
        runCatching { windowManager.addView(pill, pillParams) }
            .onFailure { Log.e(TAG, "Failed to add control pill", it) }

        // 2. Seamless floating subtitle overlay banner with tap-to-reveal top-right lock/unlock button
        val bannerContainer = FrameLayout(this).apply {
            clipChildren = false
            clipToPadding = false
            visibility = View.GONE
        }

        val contentBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(18), dp(10), dp(18), dp(10))
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                gravity = Gravity.BOTTOM or Gravity.START
                topMargin = dp(10)
                marginEnd = dp(10)
            }
        }
        subtitleContentBox = contentBox

        val origTv = TextView(this).apply {
            setTextColor(Color.parseColor("#CBD5E1"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            gravity = Gravity.CENTER
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            visibility = View.GONE
        }
        originalTextView = origTv

        val transTv = TextView(this).apply {
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, currentSettings.fontSizeSp)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setLineSpacing(dp(2).toFloat(), 1.05f)
            setShadowLayer(dp(5).toFloat(), 0f, dp(1).toFloat(), Color.BLACK)
        }
        translatedTextView = transTv

        contentBox.addView(origTv)
        contentBox.addView(transTv)
        bannerContainer.addView(contentBox)

        // Top-right circular Lock / Unlock icon button wrapped in a 44dp+ touch area
        val lockTouchWrapper = FrameLayout(this).apply {
            layoutParams = FrameLayout.LayoutParams(dp(44), dp(44)).apply {
                gravity = Gravity.TOP or Gravity.END
            }
            visibility = View.GONE
            elevation = dp(8).toFloat()
            setOnClickListener {
                val nextLocked = !currentSettings.bubbleLocked
                currentSettings = currentSettings.copy(bubbleLocked = nextLocked)
                updateBubbleLockButtonUi(currentSettings)
                applyOverlayAppearance(currentSettings)
                showBubbleLockButton()
                serviceScope.launch {
                    prefsRepository.updateSettings { it.copy(bubbleLocked = nextLocked) }
                }
            }
        }
        val lockBtn = ImageView(this).apply {
            layoutParams = FrameLayout.LayoutParams(dp(28), dp(28)).apply {
                gravity = Gravity.TOP or Gravity.END
            }
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dp(6), dp(6), dp(6), dp(6))
        }
        lockTouchWrapper.addView(lockBtn)
        bannerContainer.addView(lockTouchWrapper)
        bubbleLockTouchWrapper = lockTouchWrapper
        bubbleLockButton = lockBtn
        updateBubbleLockButtonUi(currentSettings)

        val bannerFlags = if (currentSettings.passThroughOverlay) {
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
        } else {
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
        }

        val bannerParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayWindowType(),
            bannerFlags,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            val (screenW, screenH, _) = resolveScreenMetrics()
            x = (currentSettings.bubblePosX.coerceIn(0f, 1f) * maxOf(0, screenW - dp(220))).toInt()
            y = (currentSettings.bubblePosY.coerceIn(0f, 1f) * maxOf(0, screenH - dp(120))).toInt()
        }

        attachSubtitleBubbleDragHandler(bannerContainer, bannerParams)

        subtitleBannerParams = bannerParams
        subtitleBannerView = bannerContainer
        applyOverlayAppearance(currentSettings)
        runCatching { windowManager.addView(bannerContainer, bannerParams) }
            .onFailure { Log.e(TAG, "Failed to add subtitle banner", it) }
    }

    private fun attachSubtitleBubbleDragHandler(
        view: View,
        params: WindowManager.LayoutParams,
    ) {
        var initialX = 0
        var initialY = 0
        var touchX = 0f
        var touchY = 0f
        var moved = false
        var lastTapAt = 0L
        val dragSlopPx = dp(6)

        view.setOnTouchListener { v, event ->
            if (currentSettings.passThroughOverlay) return@setOnTouchListener false
            val (screenW, screenH, _) = resolveScreenMetrics()
            val maxW = maxOf(1, screenW - v.width.coerceAtLeast(dp(100)))
            val maxH = maxOf(1, screenH - v.height.coerceAtLeast(dp(60)))
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    touchX = event.rawX
                    touchY = event.rawY
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - touchX).toInt()
                    val dy = (event.rawY - touchY).toInt()
                    if (!moved && kotlin.math.hypot(dx.toDouble(), dy.toDouble()) > dragSlopPx) {
                        moved = true
                    }
                    if (!currentSettings.bubbleLocked && moved) {
                        hideBubbleLockButton()
                        params.x = (initialX + dx).coerceIn(0, maxW)
                        params.y = (initialY + dy).coerceIn(dp(16), maxH)
                        runCatching { windowManager.updateViewLayout(v, params) }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (moved && !currentSettings.bubbleLocked) {
                        val normX = (params.x.toFloat() / maxW.toFloat()).coerceIn(0f, 1f)
                        val normY = (params.y.toFloat() / maxH.toFloat()).coerceIn(0f, 1f)
                        currentSettings = currentSettings.copy(bubblePosX = normX, bubblePosY = normY)
                        persistBubblePosition(normX, normY)
                    } else if (currentSettings.bubbleLocked) {
                        // Ignore double-tap while locked; single tap reveals/hides the unlock button.
                        lastTapAt = 0L
                        if (isLockButtonVisible) {
                            hideBubbleLockButton()
                        } else {
                            showBubbleLockButton()
                        }
                    } else {
                        val now = SystemClock.elapsedRealtime()
                        if (now - lastTapAt < 280L) {
                            // Double-tap resets the unlocked subtitle bubble back to its original position.
                            params.x = (0.5f * maxW).toInt().coerceIn(0, maxW)
                            params.y = (0.88f * maxH).toInt().coerceIn(dp(16), maxH)
                            runCatching { windowManager.updateViewLayout(v, params) }
                            currentSettings = currentSettings.copy(bubblePosX = 0.5f, bubblePosY = 0.88f)
                            persistBubblePosition(0.5f, 0.88f)
                            hideBubbleLockButton()
                            lastTapAt = 0L
                        } else {
                            lastTapAt = now
                            if (isLockButtonVisible) {
                                hideBubbleLockButton()
                            } else {
                                showBubbleLockButton()
                            }
                        }
                    }
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    if (moved && !currentSettings.bubbleLocked) {
                        val normX = (params.x.toFloat() / maxW.toFloat()).coerceIn(0f, 1f)
                        val normY = (params.y.toFloat() / maxH.toFloat()).coerceIn(0f, 1f)
                        currentSettings = currentSettings.copy(bubblePosX = normX, bubblePosY = normY)
                        persistBubblePosition(normX, normY)
                    }
                    true
                }
                else -> false
            }
        }
    }

    private fun showBubbleLockButton() {
        mainHandler.removeCallbacks(hideLockRunnable)
        isLockButtonVisible = true
        updateBubbleLockButtonUi(currentSettings)
        bubbleLockTouchWrapper?.visibility = View.VISIBLE
        applyBubbleBorder(currentSettings)
        mainHandler.postDelayed(hideLockRunnable, LOCK_BUTTON_AUTO_HIDE_MS)
    }

    private fun hideBubbleLockButton() {
        mainHandler.removeCallbacks(hideLockRunnable)
        isLockButtonVisible = false
        bubbleLockTouchWrapper?.visibility = View.GONE
        applyBubbleBorder(currentSettings)
    }

    private fun updateBubbleLockButtonUi(settings: OverlaySettings) {
        val lockBtn = bubbleLockButton ?: return
        val locked = settings.bubbleLocked
        val ringColor = if (locked) Color.parseColor("#FFB648") else Color.parseColor("#29D3FF")
        lockBtn.setImageResource(if (locked) R.drawable.ic_overlay_lock else R.drawable.ic_overlay_unlock)
        lockBtn.contentDescription = if (locked) {
            "Unlock subtitle bubble position"
        } else {
            "Lock subtitle bubble position"
        }
        lockBtn.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.parseColor("#F0121620"))
            setStroke(dp(1), ringColor)
        }
    }

    private fun applyBubbleBorder(settings: OverlaySettings) {
        val contentBox = subtitleContentBox ?: return
        val alphaInt = (settings.backdropOpacity.coerceIn(0f, 0.98f) * 255).toInt()
        val showLockedHighlight = settings.bubbleLocked && isLockButtonVisible
        val bgColor = when (settings.backdropStyle) {
            BackdropStyle.COVER_MASK -> Color.argb(maxOf(alphaInt, 210), 6, 8, 14)
            BackdropStyle.CINEMA_BOX -> Color.argb(alphaInt, 10, 12, 18)
            BackdropStyle.FROSTED_GLASS -> Color.argb((alphaInt * 0.78f).toInt(), 18, 22, 34)
            BackdropStyle.SHADOW_ONLY -> if (showLockedHighlight) Color.argb(95, 20, 26, 41) else Color.TRANSPARENT
        }

        contentBox.background = if (settings.backdropStyle == BackdropStyle.SHADOW_ONLY && !showLockedHighlight) {
            null
        } else {
            GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(if (settings.backdropStyle == BackdropStyle.COVER_MASK) 8 else 14).toFloat()
                setColor(bgColor)
                when {
                    showLockedHighlight -> setStroke(dp(1), Color.parseColor("#E6FFB648"))
                    settings.backdropStyle == BackdropStyle.FROSTED_GLASS -> setStroke(dp(1), Color.parseColor("#44FFFFFF"))
                    settings.backdropStyle == BackdropStyle.COVER_MASK -> setStroke(dp(1), Color.parseColor("#4429D3FF"))
                }
            }
        }
    }

    private fun persistBubblePosition(posX: Float, posY: Float) {
        serviceScope.launch {
            prefsRepository.updateSettings {
                it.copy(bubblePosX = posX, bubblePosY = posY)
            }
        }
    }

    private fun toggleQuickLanguageMenu() {
        if (isQuickMenuVisible) {
            removeQuickLanguageMenu()
            return
        }
        val menu = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(18).toFloat()
                setColor(Color.parseColor("#F0121620"))
                setStroke(dp(1), Color.parseColor("#6629D3FF"))
            }
            elevation = dp(12).toFloat()
        }

        val header = TextView(this).apply {
            text = "Target Language"
            setTextColor(Color.parseColor("#29D3FF"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(4), 0, dp(4), dp(6))
        }
        menu.addView(header)

        val quickCodes = (currentSettings.recentTargetCodes + LanguageCatalog.QUICK_CHIPS)
            .distinct()
            .take(6)

        for (code in quickCodes) {
            val lang = LanguageCatalog.findTarget(code)
            val isSelected = lang.code == currentSettings.targetLanguageCode
            val row = TextView(this).apply {
                text = "${lang.flagEmoji}  ${lang.englishName} (${lang.nativeName})${if (isSelected) "  ✓" else ""}"
                setTextColor(
                    if (isSelected) Color.parseColor("#29D3FF") else Color.parseColor("#F4F7FC")
                )
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setPadding(dp(10), dp(10), dp(10), dp(10))
                setOnClickListener {
                    serviceScope.launch {
                        prefsRepository.updateSettings { prev ->
                            val updatedRecents = (listOf(lang.code) + prev.recentTargetCodes)
                                .distinct()
                                .take(6)
                            prev.copy(
                                targetLanguageCode = lang.code,
                                recentTargetCodes = updatedRecents,
                            )
                        }
                    }
                    removeQuickLanguageMenu()
                }
            }
            menu.addView(row)
        }

        val lockRow = TextView(this).apply {
            val locked = currentSettings.bubbleLocked
            text = if (locked) "🔓 Unlock bubble position" else "🔒 Lock bubble position"
            setTextColor(if (locked) Color.parseColor("#FFB648") else Color.parseColor("#29D3FF"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(10), dp(8), dp(10), dp(6))
            setOnClickListener {
                serviceScope.launch {
                    prefsRepository.updateSettings { it.copy(bubbleLocked = !it.bubbleLocked) }
                }
                removeQuickLanguageMenu()
            }
        }
        menu.addView(lockRow)

        val passThroughRow = TextView(this).apply {
            val passThrough = currentSettings.passThroughOverlay
            text = if (passThrough) "👆 Pass taps through video: ON" else "👆 Pass taps through video: OFF"
            setTextColor(Color.parseColor("#A2AEC6"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(dp(10), dp(6), dp(10), dp(6))
            setOnClickListener {
                serviceScope.launch {
                    prefsRepository.updateSettings { it.copy(passThroughOverlay = !it.passThroughOverlay) }
                }
                removeQuickLanguageMenu()
            }
        }
        menu.addView(passThroughRow)

        val centerRow = TextView(this).apply {
            text = "↺ Center subtitle bubble"
            setTextColor(Color.parseColor("#A2AEC6"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(dp(10), dp(6), dp(10), dp(6))
            setOnClickListener {
                persistBubblePosition(0.5f, 0.88f)
                removeQuickLanguageMenu()
            }
        }
        menu.addView(centerRow)

        val pauseRow = TextView(this).apply {
            val paused = OverlayStateBridge.status.value.isPaused
            text = if (paused) "▶ Resume scanning" else "⏸ Pause scanning"
            setTextColor(Color.parseColor("#FFB648"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(10), dp(8), dp(10), dp(4))
            setOnClickListener {
                OverlayStateBridge.updateStatus { it.copy(isPaused = !it.isPaused) }
                updatePillStatusIndicator()
                removeQuickLanguageMenu()
            }
        }
        menu.addView(pauseRow)

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayWindowType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            x = dp(16)
            y = (controlPillParams?.y ?: dp(96)) + dp(48)
        }

        quickLanguageMenuView = menu
        isQuickMenuVisible = true
        runCatching { windowManager.addView(menu, params) }
    }

    private fun removeQuickLanguageMenu() {
        quickLanguageMenuView?.let { view ->
            runCatching { windowManager.removeView(view) }
        }
        quickLanguageMenuView = null
        isQuickMenuVisible = false
    }

    private fun attachDragAndTapHandler(
        view: View,
        params: WindowManager.LayoutParams,
        onTap: () -> Unit,
    ) {
        var initialX = 0
        var initialY = 0
        var touchX = 0f
        var touchY = 0f
        var moved = false

        view.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    touchX = event.rawX
                    touchY = event.rawY
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (touchX - event.rawX).toInt()
                    val dy = (event.rawY - touchY).toInt()
                    if (kotlin.math.abs(dx) > dp(6) || kotlin.math.abs(dy) > dp(6)) {
                        moved = true
                    }
                    params.x = (initialX + dx).coerceAtLeast(0)
                    params.y = (initialY + dy).coerceAtLeast(dp(24))
                    runCatching { windowManager.updateViewLayout(view, params) }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) {
                        onTap()
                    }
                    true
                }
                else -> false
            }
        }
    }

    private fun startScreenCapture(resultCode: Int, data: Intent) {
        stopScreenCapture()
        try {
            val mgr = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            val projection = mgr.getMediaProjection(resultCode, data) ?: run {
                OverlayStateBridge.updateStatus {
                    it.copy(
                        isCapturingScreen = false,
                        lastError = "Screen capture permission was not granted.",
                    )
                }
                return
            }
            mediaProjection = projection
            projection.registerCallback(projectionCallback, mainHandler)

            val (rawW, rawH, rawDensity) = resolveScreenMetrics()
            val screenW = maxOf(320, (rawW / 2) * 2)
            val screenH = maxOf(240, (rawH / 2) * 2)
            val density = maxOf(DisplayMetrics.DENSITY_LOW, rawDensity)

            // Attempt 1: proportionally scaled 768px even resolution for low memory & fast OCR.
            val scale = minOf(1f, 768f / maxOf(screenW, screenH).toFloat())
            val scaledW = maxOf(320, ((screenW * scale).toInt() / 2) * 2)
            val scaledH = maxOf(240, ((screenH * scale).toInt() / 2) * 2)
            val scaledDensity = maxOf(DisplayMetrics.DENSITY_LOW, (density * scale).toInt())

            val vd = createCaptureVirtualDisplay(projection, scaledW, scaledH, scaledDensity)
                ?: createCaptureVirtualDisplay(projection, screenW, screenH, density)

            if (vd == null) {
                Log.e(TAG, "DisplayManager returned null VirtualDisplay for both scaled and native dimensions.")
                stopScreenCapture()
                OverlayStateBridge.updateStatus {
                    it.copy(
                        isCapturingScreen = false,
                        lastError = "Screen capture unavailable on this device/emulator. Try the built-in Open Media scanner instead.",
                    )
                }
                updatePillStatusIndicator()
                return
            }

            virtualDisplay = vd
            OverlayStateBridge.updateStatus {
                it.copy(isCapturingScreen = true, isPaused = false, lastError = null)
            }
            updatePillStatusIndicator()
            startScanLoop()
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start MediaProjection", e)
            stopScreenCapture()
            OverlayStateBridge.updateStatus {
                it.copy(
                    isCapturingScreen = false,
                    lastError = e.localizedMessage ?: "Could not start screen capture.",
                )
            }
            updatePillStatusIndicator()
        }
    }

    private fun createCaptureVirtualDisplay(
        projection: MediaProjection,
        width: Int,
        height: Int,
        densityDpi: Int,
    ): VirtualDisplay? {
        val reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
        val displayName = "SubGlassCapture_${SystemClock.elapsedRealtime()}"
        val vd = runCatching {
            projection.createVirtualDisplay(
                displayName,
                width,
                height,
                densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                reader.surface,
                virtualDisplayCallback,
                mainHandler,
            )
        }.onFailure { err ->
            Log.w(TAG, "createVirtualDisplay(${width}x${height} @ ${densityDpi}dpi) threw", err)
        }.getOrNull()

        if (vd != null) {
            imageReader?.close()
            imageReader = reader
        } else {
            reader.close()
        }
        return vd
    }

    private fun startScanLoop() {
        scanJob?.cancel()
        scanJob = serviceScope.launch {
            while (isActive) {
                val settings = currentSettings
                val status = OverlayStateBridge.status.value
                if (!status.isPaused && settings.autoScanHardcoded) {
                    val bitmap = withContext(Dispatchers.Default) { acquireLatestBitmap() }
                    if (bitmap != null) {
                        val band = withContext(Dispatchers.Default) {
                            FrameDiffDetector.cropSubtitleBand(
                                bitmap,
                                settings.scanBandTopPercent,
                                settings.scanBandHeightPercent,
                                settings.scanBandLeftPercent,
                                settings.scanBandRightPercent,
                            )
                        }
                        bitmap.recycle()

                        val signature = withContext(Dispatchers.Default) {
                            FrameDiffDetector.computeSignature(band)
                        }
                        val hasContrast = FrameDiffDetector.hasReadableContrast(signature)
                        val changed = hasContrast && FrameDiffDetector.hasMeaningfulChange(lastFrameSignature, signature)
                        when {
                            !hasContrast -> liveScanner.onEmptyFrame()
                            changed -> {
                                lastFrameSignature = signature
                                // Look again even if the screen stays still: the reader can overlook a line.
                                if (!liveScanner.scan(band, settings)) lastFrameSignature = null
                            }
                            else -> liveScanner.checkStillFrame(settings)
                        }
                        band.recycle()
                    }
                }
                delay(settings.scanIntervalMs.coerceIn(250L, 4000L))
            }
        }
    }

    private fun acquireLatestBitmap(): Bitmap? {
        val reader = imageReader ?: return null
        val image = try {
            reader.acquireLatestImage()
        } catch (e: Exception) {
            Log.w(TAG, "acquireLatestImage failed", e)
            null
        } ?: return null

        return try {
            val plane = image.planes[0]
            val buffer = plane.buffer
            val pixelStride = plane.pixelStride
            val rowStride = plane.rowStride
            val rowPadding = rowStride - pixelStride * image.width
            val fullWidth = image.width + rowPadding / pixelStride
            val bitmap = Bitmap.createBitmap(fullWidth, image.height, Bitmap.Config.ARGB_8888)
            bitmap.copyPixelsFromBuffer(buffer)
            if (rowPadding == 0) {
                bitmap
            } else {
                val cropped = Bitmap.createBitmap(bitmap, 0, 0, image.width, image.height)
                if (cropped != bitmap) bitmap.recycle()
                cropped
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed converting ImageReader frame to Bitmap", e)
            null
        } finally {
            image.close()
        }
    }

    private fun showLiveLine(line: LiveLine) {
        updatePillStatusIndicator(isBusy = line == LiveLine.Working)
        when (line) {
            // The previous translation makes way at once, so it can't be taken for the new line's.
            LiveLine.Working -> {
                hideBanner()
                OverlayStateBridge.updateTranslation(AiTranslationState.Translating(isVisionScan = true, isAutomatic = true))
            }
            LiveLine.Cleared -> hideBanner()
            is LiveLine.Failed -> {
                hideBanner()
                OverlayStateBridge.updateTranslation(AiTranslationState.Error(line.message))
                OverlayStateBridge.updateStatus { it.copy(lastError = line.message) }
            }
            is LiveLine.Shown -> {
                val result = line.result
                OverlayStateBridge.updateTranslation(AiTranslationState.Active(result))
                renderSubtitleResult(result, currentSettings)
                if (line.isDraft) return
                OverlayStateBridge.updateStatus {
                    it.copy(
                        lastDetectedLanguage = result.sourceLanguageCode,
                        framesScanned = it.framesScanned + 1,
                        lastError = null,
                    )
                }
                if (result.originalText != lastOriginalLine) {
                    lastOriginalLine = result.originalText
                    val settings = currentSettings
                    serviceScope.launch { saveRecord(result, settings, sourceLabel = "Screen Overlay") }
                }
            }
        }
    }

    private fun hideBanner() {
        isShowingDownloadMessage = false
        subtitleBannerView?.visibility = View.GONE
    }

    private fun retranslateActiveLine(original: String, settings: OverlaySettings) {
        val cached = translators.cached(original, settings)
        if (cached != null) {
            OverlayStateBridge.updateTranslation(AiTranslationState.Active(cached))
            renderSubtitleResult(cached, settings)
            return
        }
        serviceScope.launch {
            try {
                updatePillStatusIndicator(isBusy = true)
                val result = withContext(Dispatchers.IO) {
                    translators.translateText(original, settings)
                }
                if (result.translatedText.isNotBlank()) {
                    OverlayStateBridge.updateTranslation(AiTranslationState.Active(result))
                    renderSubtitleResult(result, settings)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Re-translation on language switch failed", e)
                hideDownloadMessage()
                OverlayStateBridge.updateStatus {
                    it.copy(lastError = e.localizedMessage ?: "Re-translation failed.")
                }
            } finally {
                updatePillStatusIndicator(isBusy = false)
            }
        }
    }

    private suspend fun saveRecord(
        result: TranslationResult,
        settings: OverlaySettings,
        sourceLabel: String,
    ) {
        withContext(Dispatchers.IO) {
            database.translationDao().insert(
                TranslationRecordEntity(
                    originalText = result.originalText,
                    translatedText = result.translatedText,
                    sourceLanguageCode = result.sourceLanguageCode,
                    targetLanguageCode = settings.targetLanguageCode,
                    sourceLabel = sourceLabel,
                    fromFrameVision = result.fromFrameVision,
                    latencyMs = result.latencyMs,
                )
            )
        }
    }

    /** Marks lines that left the phone, e.g. "via Claude" in small print under the translation. */
    private fun withServiceLabel(result: TranslationResult): CharSequence {
        val service = result.sentTo ?: return result.translatedText
        val text = SpannableString("${result.translatedText}\nvia ${service.label}")
        text.setSpan(
            RelativeSizeSpan(0.55f), result.translatedText.length, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
        )
        return text
    }

    /** Shown in the subtitle bubble until the line that needed the download is rendered. */
    private fun showDownloadMessage(message: String) {
        val banner = subtitleBannerView ?: return
        originalTextView?.visibility = View.GONE
        translatedTextView?.textDirection = View.TEXT_DIRECTION_LTR
        translatedTextView?.text = message
        banner.visibility = View.VISIBLE
        isShowingDownloadMessage = true
    }

    private fun hideDownloadMessage() {
        if (!isShowingDownloadMessage) return
        subtitleBannerView?.visibility = View.GONE
        isShowingDownloadMessage = false
    }

    private fun renderSubtitleResult(result: TranslationResult, settings: OverlaySettings) {
        val banner = subtitleBannerView ?: return
        val origTv = originalTextView ?: return
        val transTv = translatedTextView ?: return

        val targetLang = LanguageCatalog.findTarget(settings.targetLanguageCode)
        isShowingDownloadMessage = false
        transTv.text = withServiceLabel(result)
        transTv.textDirection = if (targetLang.isRtl) View.TEXT_DIRECTION_RTL else View.TEXT_DIRECTION_LTR

        if (settings.displayMode != DisplayMode.TRANSLATED_ONLY && result.originalText.isNotBlank()) {
            origTv.text = result.originalText
            origTv.visibility = View.VISIBLE
        } else {
            origTv.visibility = View.GONE
        }

        banner.visibility = View.VISIBLE
    }

    private fun applyOverlayAppearance(settings: OverlaySettings) {
        val banner = subtitleBannerView ?: return
        val contentBox = subtitleContentBox ?: return
        val transTv = translatedTextView ?: return
        val params = subtitleBannerParams ?: return

        applyBubbleBorder(settings)
        updateBubbleLockButtonUi(settings)

        val (screenW, screenH, _) = resolveScreenMetrics()
        val maxTextWidth = maxOf(dp(180), screenW - dp(42))
        transTv.maxWidth = maxTextWidth
        originalTextView?.maxWidth = maxTextWidth

        val horizontalPadding = dp(if (settings.backdropStyle == BackdropStyle.COVER_MASK) 12 else 18)
        contentBox.setPadding(horizontalPadding, dp(10), horizontalPadding, dp(10))

        val nextFlags = if (settings.passThroughOverlay) {
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
        } else {
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
        }
        val estW = banner.width.takeIf { it > 0 } ?: dp(220)
        val estH = banner.height.takeIf { it > 0 } ?: dp(68)
        val maxW = maxOf(1, screenW - estW)
        val maxH = maxOf(1, screenH - estH)
        val nextX = (settings.bubblePosX.coerceIn(0f, 1f) * maxW).toInt().coerceIn(0, maxW)
        val nextY = (settings.bubblePosY.coerceIn(0f, 1f) * maxH).toInt().coerceIn(dp(16), maxH)
        val layoutChanged = params.flags != nextFlags ||
            params.gravity != (Gravity.TOP or Gravity.START) ||
            params.x != nextX ||
            params.y != nextY

        params.flags = nextFlags
        params.gravity = Gravity.TOP or Gravity.START
        params.x = nextX
        params.y = nextY

        transTv.setTextColor(settings.colorPreset.colorArgb.toInt())
        transTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, settings.fontSizeSp)
        if (settings.showTextShadow) {
            transTv.setShadowLayer(dp(6).toFloat(), 0f, dp(1).toFloat(), Color.BLACK)
        } else {
            transTv.setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
        }

        if (layoutChanged && banner.isAttachedToWindow) {
            runCatching { windowManager.updateViewLayout(banner, params) }
        }
    }

    private fun updatePillLanguageLabel(settings: OverlaySettings) {
        val lang = LanguageCatalog.findTarget(settings.targetLanguageCode)
        pillLangTextView?.text = "${lang.flagEmoji} ${lang.code.uppercase()}"
    }

    private fun updatePillStatusIndicator(isBusy: Boolean = false) {
        val dot = pillStatusDot?.background as? GradientDrawable ?: return
        val status = OverlayStateBridge.status.value
        val colorHex = when {
            status.lastError != null -> "#FF6B6B"
            isBusy -> "#FFB648"
            status.isPaused -> "#6B7791"
            status.isCapturingScreen -> "#30E3A2"
            else -> "#29D3FF"
        }
        dot.setColor(Color.parseColor(colorHex))
    }

    private fun stopScreenCapture() {
        scanJob?.cancel()
        scanJob = null
        virtualDisplay?.release()
        virtualDisplay = null
        imageReader?.close()
        imageReader = null
        mediaProjection?.unregisterCallback(projectionCallback)
        mediaProjection?.stop()
        mediaProjection = null
    }

    private fun removeOverlayViews() {
        mainHandler.removeCallbacks(hideLockRunnable)
        isLockButtonVisible = false
        removeQuickLanguageMenu()
        controlPillView?.let { runCatching { windowManager.removeView(it) } }
        subtitleBannerView?.let { runCatching { windowManager.removeView(it) } }
        controlPillView = null
        subtitleBannerView = null
        subtitleContentBox = null
        bubbleLockTouchWrapper = null
        bubbleLockButton = null
    }

    private fun resolveScreenMetrics(): Triple<Int, Int, Int> {
        val metrics = DisplayMetrics()
        val displayManager = getSystemService(DisplayManager::class.java)
        val display = displayManager?.getDisplay(android.view.Display.DEFAULT_DISPLAY)
        val density = maxOf(DisplayMetrics.DENSITY_LOW, resources.displayMetrics.densityDpi)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = windowManager.maximumWindowMetrics.bounds
            val w = if (bounds.width() > 0) bounds.width() else resources.displayMetrics.widthPixels
            val h = if (bounds.height() > 0) bounds.height() else resources.displayMetrics.heightPixels
            Triple(w, h, density)
        } else {
            @Suppress("DEPRECATION")
            display?.getRealMetrics(metrics)
            Triple(
                if (metrics.widthPixels > 0) metrics.widthPixels else resources.displayMetrics.widthPixels,
                if (metrics.heightPixels > 0) metrics.heightPixels else resources.displayMetrics.heightPixels,
                density,
            )
        }
    }

    private fun dp(value: Int): Int =
        TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            resources.displayMetrics,
        ).toInt()

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.overlay_channel_name),
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = getString(R.string.overlay_channel_description)
                setShowBadge(false)
            }
            val manager = getSystemService(NotificationManager::class.java)
            manager?.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification {
        val openIntent = Intent(this, MainActivity::class.java)
        val openPending = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val stopIntent = Intent(this, SubtitleOverlayService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPending = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .setContentTitle(getString(R.string.overlay_notif_title))
            .setContentText(getString(R.string.overlay_notif_text))
            .setContentIntent(openPending)
            .setOngoing(true)
            .addAction(0, getString(R.string.overlay_action_stop), stopPending)
            .build()
    }

    companion object {
        private const val TAG = "SubtitleOverlayService"
        private const val CHANNEL_ID = "subglass_overlay_channel"
        private const val NOTIFICATION_ID = 4201
        private const val LOCK_BUTTON_AUTO_HIDE_MS = 3200L
        const val ACTION_START = "com.example.overlay.START"
        const val ACTION_STOP = "com.example.overlay.STOP"
        const val EXTRA_RESULT_CODE = "extra_result_code"
        const val EXTRA_PROJECTION_DATA = "extra_projection_data"

        fun start(context: Context, resultCode: Int, projectionData: Intent?) {
            val intent = Intent(context, SubtitleOverlayService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_RESULT_CODE, resultCode)
                if (projectionData != null) {
                    putExtra(EXTRA_PROJECTION_DATA, projectionData)
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            val intent = Intent(context, SubtitleOverlayService::class.java).apply {
                action = ACTION_STOP
            }
            context.startService(intent)
        }
    }
}
