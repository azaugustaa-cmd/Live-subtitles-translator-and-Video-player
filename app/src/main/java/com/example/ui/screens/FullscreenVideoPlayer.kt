package com.example.ui.screens

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.view.WindowManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CenterFocusStrong
import androidx.compose.material.icons.rounded.DocumentScanner
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.FullscreenExit
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.ScreenRotation
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.example.core.AiTranslationState
import com.example.core.ImportedMediaType
import com.example.core.LanguageCatalog
import com.example.core.SrtParser
import com.example.ui.LanguagePickerTarget
import com.example.ui.MainUiState
import com.example.ui.SubGlassViewModel
import com.example.ui.components.CinemaSceneBackdrop
import com.example.ui.components.DraggableSubtitleOverlay
import com.example.ui.components.HardcodedScanBandOverlay
import com.example.ui.components.ImportedImageBackdrop
import com.example.ui.components.TextureVideoPlayer
import com.example.ui.components.VideoFrameCaptureController
import com.example.ui.components.VideoFramePollEffect
import kotlinx.coroutines.delay

@Composable
fun FullscreenVideoPlayerOverlay(
    uiState: MainUiState,
    viewModel: SubGlassViewModel,
    captureController: VideoFrameCaptureController,
    onExitFullscreen: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val view = LocalView.current
    val activity = remember(context) { context.findActivity() }
    val configuration = LocalConfiguration.current
    val isLandscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

    var controlsVisible by remember { mutableStateOf(true) }
    var interactionTick by remember { mutableIntStateOf(0) }
    var localPlaying by remember { mutableStateOf(uiState.isVideoPlaying) }
    var positionMs by remember { mutableLongStateOf(uiState.playbackPositionMs) }
    var durationMs by remember { mutableLongStateOf(uiState.videoDurationMs) }
    var isScrubbing by remember { mutableStateOf(false) }

    val settings = uiState.settings
    val targetLang = LanguageCatalog.findTarget(settings.targetLanguageCode)
    val currentCueText = uiState.cues.getOrNull(uiState.currentCueIndex)?.text.orEmpty()
    val isImage = uiState.localMediaType == ImportedMediaType.IMAGE && uiState.localVideoUri != null
    val isVideo = uiState.localMediaType == ImportedMediaType.VIDEO && uiState.localVideoUri != null

    // Enter immersive fullscreen (hide system bars & keep screen awake); restore cleanly on exit.
    DisposableEffect(Unit) {
        val window = activity?.window
        if (window != null) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            val controller = WindowCompat.getInsetsController(window, view)
            controller.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
        }
        onDispose {
            if (window != null) {
                window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                WindowCompat.getInsetsController(window, view)
                    .show(WindowInsetsCompat.Type.systemBars())
            }
            activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }

    // Auto-hide controls after 3.8s while playing so subtitles shine cinema-style.
    LaunchedEffect(controlsVisible, interactionTick, uiState.isLanguageSheetOpen, isScrubbing, localPlaying, uiState.isPlayingSample, isImage, isVideo) {
        val activelyPlaying = when {
            isImage -> false
            isVideo -> localPlaying
            else -> uiState.isPlayingSample
        }
        if (controlsVisible && activelyPlaying && !uiState.isLanguageSheetOpen && !isScrubbing) {
            delay(3800L)
            controlsVisible = false
        }
    }

    fun toggleOrientation() {
        interactionTick++
        activity?.let { act ->
            act.requestedOrientation = if (isLandscape) {
                ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            } else {
                ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            }
        }
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) {
                controlsVisible = !controlsVisible
                interactionTick++
            },
    ) {
        val stageHeight = maxHeight

        // 1. Full-bleed video / picture surface (keeps exact aspect ratio across portrait & landscape!)
        when {
            isImage && uiState.localVideoUri != null -> {
                ImportedImageBackdrop(
                    uri = uiState.localVideoUri,
                    fallbackBitmap = uiState.localImageBitmap,
                    contentDescription = "Fullscreen imported picture",
                    modifier = Modifier.fillMaxSize(),
                )
            }

            isVideo && uiState.localVideoUri != null -> {
                TextureVideoPlayer(
                    uri = uiState.localVideoUri,
                    controller = captureController,
                    onPlayingChanged = { localPlaying = it },
                    onDurationKnown = { durationMs = it },
                    onError = { viewModel.onPlaybackError(it) },
                    modifier = Modifier.fillMaxSize(),
                )
                VideoFramePollEffect(
                    localVideoUri = uiState.localVideoUri,
                    captureController = captureController,
                    settings = settings,
                    onTick = { pos, dur, playing ->
                        if (!isScrubbing) positionMs = pos
                        if (dur > 0) durationMs = dur
                        localPlaying = playing
                        viewModel.onVideoPlaybackPosition(pos, dur, playing)
                    },
                    onAutoScanFrame = { bitmap ->
                        viewModel.scanHardcodedVideoFrame(bitmap, force = false)
                    },
                )
            }

            else -> {
                CinemaSceneBackdrop(
                    scene = uiState.activeScene,
                    sampleCueText = currentCueText,
                    translationState = uiState.translationState,
                    bottomOffsetPercent = settings.bottomOffsetPercent,
                    stageHeight = stageHeight,
                )
            }
        }

        if (isVideo && !uiState.localPlaybackError.isNullOrBlank()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.72f))
                    .padding(24.dp),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ErrorOutline,
                        contentDescription = "Playback error",
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(36.dp),
                    )
                    Text(
                        text = uiState.localPlaybackError,
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color.White,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }

        // 2. Optional hardcoded subtitle scan band guide (video only)
        if (!isImage) {
            HardcodedScanBandOverlay(
                bandTopPercent = settings.scanBandTopPercent,
                bandHeightPercent = settings.scanBandHeightPercent,
                bandLeftPercent = settings.scanBandLeftPercent,
                bandRightPercent = settings.scanBandRightPercent,
                visible = uiState.showScanGuide && controlsVisible,
                videoAspect = if (isVideo) captureController.videoAspect else 0f,
                onAdjustBounds = { top, bottom, left, right ->
                    interactionTick++
                    viewModel.updateScanZone(top, bottom, left, right)
                },
            )
        }

        // 3. Draggable AI Subtitle Overlay — move anywhere on the fullscreen video!
        val density = LocalDensity.current
        val bottomReservedDp by animateDpAsState(
            targetValue = if (controlsVisible) {
                if (isLandscape) 92.dp else 128.dp
            } else {
                0.dp
            },
            label = "fullscreen_subtitle_reserved",
        )
        val bottomReservedPx = with(density) { bottomReservedDp.roundToPx() }

        val scaledSettings = remember(settings, isLandscape) {
            if (isLandscape) {
                settings.copy(fontSizeSp = (settings.fontSizeSp + 2f).coerceAtMost(28f))
            } else {
                settings
            }
        }

        if (uiState.translationState !is AiTranslationState.Idle || uiState.localVideoUri != null) {
            DraggableSubtitleOverlay(
                state = uiState.translationState,
                settings = scaledSettings,
                bottomReservedPx = bottomReservedPx,
                onPositionChange = { x, y ->
                    interactionTick++
                    viewModel.updateBubblePosition(x, y)
                },
                onResetPosition = {
                    interactionTick++
                    viewModel.resetBubblePosition()
                },
                onToggleLock = {
                    interactionTick++
                    viewModel.toggleBubbleLocked()
                },
                modifier = Modifier.fillMaxSize(),
            )
        }

        // 4. Immersive HUD Controls (auto-hides smoothly)
        AnimatedVisibility(
            visible = controlsVisible,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.fillMaxSize(),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                Color.Black.copy(alpha = 0.68f),
                                Color.Transparent,
                                Color.Transparent,
                                Color.Black.copy(alpha = 0.78f),
                            )
                        )
                    )
                    .windowInsetsPadding(WindowInsets.displayCutout),
            ) {
                // TOP BAR
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.TopCenter)
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    IconButton(
                        onClick = onExitFullscreen,
                        modifier = Modifier.testTag("exit_fullscreen_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.FullscreenExit,
                            contentDescription = "Exit fullscreen",
                            tint = Color.White,
                        )
                    }

                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = uiState.localVideoName.ifBlank { uiState.activeScene.title },
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(
                                        when (uiState.translationState) {
                                            is AiTranslationState.Translating -> MaterialTheme.colorScheme.secondary
                                            is AiTranslationState.Active -> MaterialTheme.colorScheme.tertiary
                                            is AiTranslationState.Error -> MaterialTheme.colorScheme.error
                                            is AiTranslationState.Idle -> MaterialTheme.colorScheme.primary
                                        }
                                    ),
                            )
                            Text(
                                text = when (uiState.translationState) {
                                    is AiTranslationState.Translating ->
                                        if (uiState.translationState.downloadMessage != null) "Downloading language…" else "Translating live…"
                                    is AiTranslationState.Active -> "Live AI · ${targetLang.englishName}"
                                    is AiTranslationState.Error -> "Translation error"
                                    is AiTranslationState.Idle -> "Fullscreen ready"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.White.copy(alpha = 0.85f),
                            )
                        }
                    }

                    // Quick Target Language Switcher (opens full menu over fullscreen!)
                    Surface(
                        onClick = {
                            interactionTick++
                            viewModel.openLanguageMenu(LanguagePickerTarget.TARGET)
                        },
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.85f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.7f)),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("fullscreen_language_button"),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Translate,
                                contentDescription = "Change target language",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(16.dp),
                            )
                            Text(
                                text = "${targetLang.flagEmoji} ${targetLang.code.uppercase()}",
                                style = MaterialTheme.typography.labelLarge,
                                color = Color.White,
                            )
                        }
                    }

                    if (!isImage) {
                        IconButton(
                            onClick = {
                                interactionTick++
                                viewModel.toggleScanGuide()
                            },
                            modifier = Modifier.testTag("fullscreen_scan_guide_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.CenterFocusStrong,
                                contentDescription = "Toggle hardcoded subtitle scan zone",
                                tint = if (uiState.showScanGuide) MaterialTheme.colorScheme.primary else Color.White,
                            )
                        }
                    }

                    IconButton(
                        onClick = { toggleOrientation() },
                        modifier = Modifier.testTag("fullscreen_rotate_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ScreenRotation,
                            contentDescription = "Rotate orientation",
                            tint = Color.White,
                        )
                    }
                }

                // CENTER PLAY / PAUSE BUTTON (hidden for static pictures)
                if (!isImage) {
                    Surface(
                        onClick = {
                            interactionTick++
                            if (isVideo) {
                                localPlaying = captureController.togglePlayPause()
                            } else {
                                viewModel.toggleSamplePlayback()
                            }
                        },
                        shape = CircleShape,
                        color = Color.Black.copy(alpha = 0.56f),
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.35f)),
                        modifier = Modifier
                            .align(Alignment.Center)
                            .size(64.dp)
                            .testTag("fullscreen_play_pause_button"),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            val isPlaying = if (isVideo) localPlaying else uiState.isPlayingSample
                            Icon(
                                imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                contentDescription = if (isPlaying) "Pause video" else "Play video",
                                tint = Color.White,
                                modifier = Modifier.size(34.dp),
                            )
                        }
                    }
                }

                // BOTTOM CONTROLS BAR
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.BottomCenter)
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (isVideo) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text(
                                text = SrtParser.formatTimecode(positionMs),
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.White,
                            )
                            Slider(
                                value = if (durationMs > 0L) {
                                    (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
                                } else {
                                    0f
                                },
                                onValueChange = { fraction ->
                                    isScrubbing = true
                                    interactionTick++
                                    positionMs = (fraction * durationMs).toLong()
                                },
                                onValueChangeFinished = {
                                    captureController.seekTo(positionMs)
                                    isScrubbing = false
                                    interactionTick++
                                },
                                colors = SliderDefaults.colors(
                                    thumbColor = MaterialTheme.colorScheme.primary,
                                    activeTrackColor = MaterialTheme.colorScheme.primary,
                                    inactiveTrackColor = Color.White.copy(alpha = 0.28f),
                                ),
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                text = SrtParser.formatTimecode(durationMs),
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.White.copy(alpha = 0.8f),
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        when {
                            isImage -> {
                                FilledTonalButton(
                                    onClick = {
                                        interactionTick++
                                        viewModel.scanImportedImage(force = true)
                                    },
                                    colors = ButtonDefaults.filledTonalButtonColors(
                                        containerColor = MaterialTheme.colorScheme.secondary,
                                        contentColor = MaterialTheme.colorScheme.onSecondary,
                                    ),
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .testTag("fullscreen_scan_image_button"),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.DocumentScanner,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Scan Image")
                                }
                            }

                            isVideo -> {
                                FilledTonalButton(
                                    onClick = {
                                        interactionTick++
                                        captureController.captureCurrentFrame()?.let { frame ->
                                            viewModel.scanHardcodedVideoFrame(frame, force = true)
                                        }
                                    },
                                    colors = ButtonDefaults.filledTonalButtonColors(
                                        containerColor = MaterialTheme.colorScheme.secondary,
                                        contentColor = MaterialTheme.colorScheme.onSecondary,
                                    ),
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .testTag("fullscreen_scan_frame_button"),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.DocumentScanner,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Scan Frame")
                                }

                                Surface(
                                    onClick = {
                                        interactionTick++
                                        viewModel.updateAutoScanHardcoded(!settings.autoScanHardcoded)
                                    },
                                    shape = RoundedCornerShape(12.dp),
                                    color = if (settings.autoScanHardcoded) {
                                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.9f)
                                    } else {
                                        Color.White.copy(alpha = 0.14f)
                                    },
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .testTag("fullscreen_autoscan_button"),
                                ) {
                                    Box(
                                        modifier = Modifier.padding(horizontal = 12.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(
                                            text = if (settings.autoScanHardcoded) "Auto: ON" else "Auto: OFF",
                                            style = MaterialTheme.typography.labelLarge,
                                            color = Color.White,
                                        )
                                    }
                                }
                            }

                            else -> {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = Color.White.copy(alpha = 0.14f),
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    IconButton(
                                        onClick = {
                                            interactionTick++
                                            viewModel.stepCue(-1)
                                        },
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.SkipPrevious,
                                            contentDescription = "Previous subtitle",
                                            tint = Color.White,
                                        )
                                    }
                                    Text(
                                        text = "${uiState.currentCueIndex + 1}/${uiState.cues.size.coerceAtLeast(1)}",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = Color.White,
                                    )
                                    IconButton(
                                        onClick = {
                                            interactionTick++
                                            viewModel.stepCue(1)
                                        },
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.SkipNext,
                                            contentDescription = "Next subtitle",
                                            tint = Color.White,
                                        )
                                    }
                                }
                            }
                            }
                        }

                        Spacer(modifier = Modifier.weight(1f))

                        // Cycle Dual / Replace / Orig+AI subtitle display mode directly in fullscreen
                        Surface(
                            onClick = {
                                interactionTick++
                                viewModel.cycleDisplayMode()
                            },
                            shape = RoundedCornerShape(12.dp),
                            color = Color.White.copy(alpha = 0.16f),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("fullscreen_display_mode_button"),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Subtitles,
                                    contentDescription = "Switch subtitle layout",
                                    tint = Color.White,
                                    modifier = Modifier.size(18.dp),
                                )
                                Text(
                                    text = settings.displayMode.label,
                                    style = MaterialTheme.typography.labelLarge,
                                    color = Color.White,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
