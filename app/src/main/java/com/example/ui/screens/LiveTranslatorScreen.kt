package com.example.ui.screens

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CenterFocusStrong
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DocumentScanner
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PermMedia
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.core.AiTranslationState
import com.example.core.ImportedMediaType
import com.example.core.LanguageCatalog
import com.example.core.SampleScenes
import com.example.overlay.SubtitleOverlayService
import com.example.ui.LanguagePickerTarget
import com.example.ui.MainUiState
import com.example.ui.SubGlassViewModel
import com.example.ui.components.CinemaVideoPlayerStage
import com.example.ui.components.LanguagePairBar
import com.example.ui.components.LanguageQuickChipRow
import com.example.ui.components.VideoFrameCaptureController

private enum class PendingMediaAccess { MEDIA, SUBTITLE }

@Composable
fun LiveTranslatorScreen(
    uiState: MainUiState,
    viewModel: SubGlassViewModel,
    captureController: VideoFrameCaptureController,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var pendingMediaAccess by remember { mutableStateOf<PendingMediaAccess?>(null) }
    val savedKeys by viewModel.savedApiKeys.collectAsStateWithLifecycle()
    val retranslateEngine = viewModel.retranslateEngine(uiState, savedKeys)

    // Refresh overlay draw permission whenever user returns from system settings.
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshOverlayPermission()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // Zero-permission SAF Document Picker for any video or picture format
    // (including MKV, AVI, FLV, TS, WMV, OGV, HEIC, AVIF, BMP, TIFF, etc.).
    val mediaPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
        onResult = { uri: Uri? ->
            uri?.let { viewModel.onMediaPicked(it) }
        },
    )

    // SAF Document Picker for .srt / .vtt subtitle files
    val srtPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
        onResult = { uri: Uri? ->
            uri?.let { viewModel.onSrtFilePicked(it) }
        },
    )

    // MediaProjection screen capture consent launcher (for hardcoded subs in other apps)
    val projectionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult(),
        onResult = { result ->
            if (result.resultCode == Activity.RESULT_OK && result.data != null) {
                SubtitleOverlayService.start(context, result.resultCode, result.data)
            } else {
                viewModel.notifyUser("Screen capture cancelled. You can still use Open Media to translate videos or pictures.")
            }
        },
    )

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
        onResult = { _ ->
            launchScreenProjection(context) { intent ->
                projectionLauncher.launch(intent)
            }
        },
    )

    fun startOverlayFlow() {
        if (!Settings.canDrawOverlays(context)) {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:${context.packageName}"),
            )
            context.startActivity(intent)
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            return
        }
        launchScreenProjection(context) { intent ->
            projectionLauncher.launch(intent)
        }
    }

    val detectedCode = (uiState.translationState as? AiTranslationState.Active)?.result?.sourceLanguageCode
        ?: uiState.overlayStatus.lastDetectedLanguage
    val currentCueText = uiState.cues.getOrNull(uiState.currentCueIndex)?.text.orEmpty()

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.22f),
                        MaterialTheme.colorScheme.background,
                        MaterialTheme.colorScheme.background,
                    )
                )
            ),
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 680.dp)
                .align(Alignment.TopCenter),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // Header
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = "SubGlass",
                                style = MaterialTheme.typography.headlineMedium,
                                color = MaterialTheme.colorScheme.onBackground,
                            )
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = MaterialTheme.colorScheme.primaryContainer,
                            ) {
                                Text(
                                    text = "AI LIVE",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                                )
                            }
                        }
                        Text(
                            text = "Translates soft & hardcoded subtitles seamlessly",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    // Scan Zone toggle icon button (48dp target)
                    IconButton(
                        onClick = { viewModel.toggleScanGuide() },
                        modifier = Modifier.testTag("toggle_scan_guide_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.CenterFocusStrong,
                            contentDescription = "Toggle hardcoded subtitle scan zone",
                            tint = if (uiState.showScanGuide) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                    }
                }
            }

            // Prominent Target / Source Language Selection Bar
            item {
                LanguagePairBar(
                    settings = uiState.settings,
                    detectedLanguageCode = detectedCode,
                    onSourceClick = { viewModel.openLanguageMenu(LanguagePickerTarget.SOURCE) },
                    onTargetClick = { viewModel.openLanguageMenu(LanguagePickerTarget.TARGET) },
                    onSwapClick = { viewModel.swapLanguages() },
                )
            }

            // One-tap quick target language chips
            item {
                LanguageQuickChipRow(
                    selectedCode = uiState.settings.targetLanguageCode,
                    recentCodes = uiState.settings.recentTargetCodes,
                    onSelect = { viewModel.selectTargetLanguage(it) },
                    onMoreClick = { viewModel.openLanguageMenu(LanguagePickerTarget.TARGET) },
                )
            }

            // Live Cinema Video Stage with Seamless AI Subtitle Overlay
            item {
                CinemaVideoPlayerStage(
                    scene = uiState.activeScene,
                    localVideoUri = uiState.localVideoUri,
                    localMediaType = uiState.localMediaType,
                    localImageBitmap = uiState.localImageBitmap,
                    playbackError = uiState.localPlaybackError,
                    sampleCueText = currentCueText,
                    translationState = uiState.translationState,
                    settings = uiState.settings,
                    showScanGuide = uiState.showScanGuide,
                    captureController = captureController,
                    onPositionUpdate = { pos, dur, playing ->
                        viewModel.onVideoPlaybackPosition(pos, dur, playing)
                    },
                    onPlaybackError = { error ->
                        viewModel.onPlaybackError(error)
                    },
                    onAutoScanFrame = { bitmap ->
                        viewModel.scanHardcodedVideoFrame(bitmap, force = false)
                    },
                    onEnterFullscreen = { viewModel.enterFullscreen() },
                    onBubblePositionChange = { x, y -> viewModel.updateBubblePosition(x, y) },
                    onBubbleResetPosition = { viewModel.resetBubblePosition() },
                    onToggleBubbleLock = { viewModel.toggleBubbleLocked() },
                    onScanZoneChange = { top, bottom, left, right ->
                        viewModel.updateScanZone(top, bottom, left, right)
                    },
                )
            }

            // Player action controls (Adapts for local hardcoded video vs demo scene)
            item {
                if (uiState.localVideoUri != null) {
                    val isImage = uiState.localMediaType == ImportedMediaType.IMAGE
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Icon(
                                        imageVector = if (isImage) Icons.Rounded.Image else Icons.Rounded.DocumentScanner,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.secondary,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Column {
                                        Text(
                                            text = uiState.localVideoName.ifBlank {
                                                if (isImage) "Imported picture" else "Local video"
                                            },
                                            style = MaterialTheme.typography.titleSmall,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            text = when {
                                                isImage -> "Full-picture text & subtitle scan"
                                                uiState.settings.autoScanHardcoded ->
                                                    "Auto-scanning hardcoded subs every ${uiState.settings.scanIntervalMs / 1000.0}s"
                                                else -> "Manual frame scan mode"
                                            },
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                                IconButton(
                                    onClick = { viewModel.clearLocalVideo() },
                                    modifier = Modifier.testTag("close_local_video_button"),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Close,
                                        contentDescription = if (isImage) "Close imported picture" else "Close local video",
                                    )
                                }
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                if (isImage) {
                                    Button(
                                        onClick = { viewModel.scanImportedImage(force = true) },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(min = 48.dp)
                                            .testTag("scan_image_now_button"),
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = MaterialTheme.colorScheme.secondary,
                                            contentColor = MaterialTheme.colorScheme.onSecondary,
                                        ),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.DocumentScanner,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp),
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            if (uiState.translationState is AiTranslationState.Active) {
                                                "Re-scan Picture"
                                            } else {
                                                "Translate Image"
                                            }
                                        )
                                    }
                                } else {
                                    Button(
                                        onClick = {
                                            val frame = captureController.captureCurrentFrame()
                                            if (frame != null) {
                                                viewModel.scanHardcodedVideoFrame(frame, force = true)
                                            }
                                        },
                                        modifier = Modifier
                                            .weight(1f)
                                            .heightIn(min = 48.dp)
                                            .testTag("scan_frame_now_button"),
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = MaterialTheme.colorScheme.secondary,
                                            contentColor = MaterialTheme.colorScheme.onSecondary,
                                        ),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.DocumentScanner,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp),
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text("Scan Frame Now")
                                    }
                                    Switch(
                                        checked = uiState.settings.autoScanHardcoded,
                                        onCheckedChange = { viewModel.updateAutoScanHardcoded(it) },
                                        colors = SwitchDefaults.colors(
                                            checkedThumbColor = MaterialTheme.colorScheme.onPrimary,
                                            checkedTrackColor = MaterialTheme.colorScheme.primary,
                                        ),
                                        modifier = Modifier.testTag("auto_scan_switch"),
                                    )
                                }
                            }
                        }
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Button(
                            onClick = { viewModel.toggleSamplePlayback() },
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("play_live_demo_button"),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (uiState.isPlayingSample) {
                                    MaterialTheme.colorScheme.surfaceContainerHigh
                                } else {
                                    MaterialTheme.colorScheme.primary
                                },
                                contentColor = if (uiState.isPlayingSample) {
                                    MaterialTheme.colorScheme.onSurface
                                } else {
                                    MaterialTheme.colorScheme.onPrimary
                                },
                            ),
                        ) {
                            Icon(
                                imageVector = if (uiState.isPlayingSample) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                contentDescription = null,
                                modifier = Modifier.size(20.dp),
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(if (uiState.isPlayingSample) "Pause Live AI" else "Translate Scene")
                        }
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surfaceContainer,
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                IconButton(
                                    onClick = { viewModel.stepCue(-1) },
                                    modifier = Modifier.testTag("prev_cue_button"),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.SkipPrevious,
                                        contentDescription = "Previous subtitle",
                                    )
                                }
                                Text(
                                    text = "${uiState.currentCueIndex + 1}/${uiState.cues.size.coerceAtLeast(1)}",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                IconButton(
                                    onClick = { viewModel.stepCue(1) },
                                    modifier = Modifier.testTag("next_cue_button"),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.SkipNext,
                                        contentDescription = "Next subtitle",
                                    )
                                }
                            }
                        }
                    }
                }
            }

            retranslateEngine?.let { engine ->
                item {
                    OutlinedButton(
                        onClick = { viewModel.retranslateWith(engine) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("retranslate_button"),
                    ) {
                        Text("Retranslate with ${engine.label}")
                    }
                }
            }

            // Scene Switcher pills (when viewing live preview)
            if (uiState.localVideoUri == null) {
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        SampleScenes.ALL.forEach { scene ->
                            val selected = scene.id == uiState.activeScene.id
                            val sourceLang = LanguageCatalog.findSource(scene.sourceHintCode)
                            Surface(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(14.dp))
                                    .clickable { viewModel.selectSampleScene(scene) }
                                    .testTag("scene_card_${scene.id}"),
                                shape = RoundedCornerShape(14.dp),
                                color = if (selected) {
                                    MaterialTheme.colorScheme.surfaceContainerHighest
                                } else {
                                    MaterialTheme.colorScheme.surfaceContainer
                                },
                                border = BorderStroke(
                                    width = if (selected) 1.dp else 0.75.dp,
                                    color = if (selected) {
                                        MaterialTheme.colorScheme.secondary
                                    } else {
                                        MaterialTheme.colorScheme.outlineVariant
                                    },
                                ),
                            ) {
                                Column(modifier = Modifier.padding(11.dp)) {
                                    Text(
                                        text = "${sourceLang.flagEmoji} ${sourceLang.englishName.uppercase()}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (selected) {
                                            MaterialTheme.colorScheme.secondary
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                    )
                                    Spacer(modifier = Modifier.height(2.dp))
                                    Text(
                                        text = scene.title,
                                        style = MaterialTheme.typography.titleSmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Hero Card: System-Wide Floating Overlay for Other Video Apps
            item {
                val running = uiState.overlayStatus.isServiceRunning
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(
                        width = 1.dp,
                        color = if (running) {
                            MaterialTheme.colorScheme.tertiary.copy(alpha = 0.7f)
                        } else {
                            MaterialTheme.colorScheme.outline.copy(alpha = 0.65f)
                        },
                    ),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(44.dp)
                                    .clip(RoundedCornerShape(13.dp))
                                    .background(
                                        if (running) {
                                            MaterialTheme.colorScheme.tertiaryContainer
                                        } else {
                                            MaterialTheme.colorScheme.primaryContainer
                                        }
                                    ),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Layers,
                                    contentDescription = null,
                                    tint = if (running) {
                                        MaterialTheme.colorScheme.tertiary
                                    } else {
                                        MaterialTheme.colorScheme.primary
                                    },
                                    modifier = Modifier.size(22.dp),
                                )
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Text(
                                        text = "Floating Screen Overlay",
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold,
                                    )
                                    if (running) {
                                        Surface(
                                            shape = RoundedCornerShape(6.dp),
                                            color = MaterialTheme.colorScheme.tertiaryContainer,
                                        ) {
                                            Text(
                                                text = if (uiState.overlayStatus.isCapturingScreen) "SCANNING" else "ACTIVE",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.tertiary,
                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                            )
                                        }
                                    }
                                }
                                Text(
                                    text = if (running) {
                                        "Frames scanned: ${uiState.overlayStatus.framesScanned} · Tap pill over any video app to switch language"
                                    } else {
                                        "Reads burned-in & hardcoded subtitles over YouTube, Netflix, VLC, or browsers"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }

                        if (!uiState.overlayStatus.lastError.isNullOrBlank()) {
                            Text(
                                text = uiState.overlayStatus.lastError,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            if (running) {
                                Button(
                                    onClick = { SubtitleOverlayService.stop(context) },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 48.dp)
                                        .testTag("stop_overlay_button"),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = MaterialTheme.colorScheme.errorContainer,
                                        contentColor = MaterialTheme.colorScheme.error,
                                    ),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Stop,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text("Stop Floating Overlay")
                                }
                            } else {
                                Button(
                                    onClick = { startOverlayFlow() },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 48.dp)
                                        .testTag("start_overlay_button"),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = MaterialTheme.colorScheme.primary,
                                        contentColor = MaterialTheme.colorScheme.onPrimary,
                                    ),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.AutoAwesome,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        if (uiState.canDrawOverlays) {
                                            "Start Hardsub Overlay"
                                        } else {
                                            "Enable Overlay Permission"
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Pick Video / Import SRT Buttons
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    FilledTonalButton(
                        onClick = {
                            pendingMediaAccess = PendingMediaAccess.MEDIA
                        },
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("pick_video_button"),
                        shape = RoundedCornerShape(14.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.PermMedia,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Open Media", maxLines = 1)
                    }
                    OutlinedButton(
                        onClick = {
                            pendingMediaAccess = PendingMediaAccess.SUBTITLE
                        },
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("import_srt_button"),
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Subtitles,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = uiState.importedSrtName.ifBlank { "Import SRT" },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            // Quick Manual Subtitle Line Translator
            item {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = "Instant Subtitle Check",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            OutlinedTextField(
                                value = uiState.manualInputText,
                                onValueChange = { viewModel.onManualInputChanged(it) },
                                placeholder = {
                                    Text(
                                        "Paste any subtitle line to preview live…",
                                        style = MaterialTheme.typography.bodySmall,
                                    )
                                },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                                keyboardActions = KeyboardActions(
                                    onSend = { viewModel.translateManualInput() }
                                ),
                                shape = RoundedCornerShape(13.dp),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = MaterialTheme.colorScheme.primary,
                                    unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
                                    focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("manual_subtitle_input"),
                            )
                            Surface(
                                onClick = { viewModel.translateManualInput() },
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier
                                    .size(48.dp)
                                    .testTag("manual_translate_button"),
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Rounded.Send,
                                        contentDescription = "Translate subtitle line",
                                        tint = MaterialTheme.colorScheme.onPrimary,
                                        modifier = Modifier.size(20.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }

            item { Spacer(modifier = Modifier.height(12.dp)) }
        }
    }

    // Explicit pre-access file permission prompt before launching Android's scoped document picker.
    // Keeps full Google Play policy compliance (no broad READ_EXTERNAL_STORAGE / READ_MEDIA_* permissions).
    pendingMediaAccess?.let { request ->
        val deniedNotice = stringResource(R.string.media_permission_denied_notice)
        AlertDialog(
            onDismissRequest = {
                pendingMediaAccess = null
                viewModel.notifyUser(deniedNotice)
            },
            icon = {
                Icon(
                    imageVector = Icons.Rounded.FolderOpen,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                )
            },
            title = {
                Text(stringResource(R.string.media_permission_title))
            },
            text = {
                Text(
                    text = stringResource(
                        if (request == PendingMediaAccess.MEDIA) {
                            R.string.media_permission_body_media
                        } else {
                            R.string.media_permission_body_subtitle
                        }
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        pendingMediaAccess = null
                        if (request == PendingMediaAccess.MEDIA) {
                            mediaPickerLauncher.launch(
                                arrayOf("video/*", "image/*", "application/octet-stream")
                            )
                        } else {
                            srtPickerLauncher.launch(
                                arrayOf("text/*", "application/x-subrip", "*/*")
                            )
                        }
                    },
                    modifier = Modifier.testTag("media_permission_allow_button"),
                ) {
                    Text(stringResource(R.string.media_permission_allow))
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        pendingMediaAccess = null
                        viewModel.notifyUser(deniedNotice)
                    },
                    modifier = Modifier.testTag("media_permission_deny_button"),
                ) {
                    Text(stringResource(R.string.media_permission_deny))
                }
            },
        )
    }
}

private fun launchScreenProjection(
    context: Context,
    launch: (Intent) -> Unit,
) {
    val mgr = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
    launch(mgr.createScreenCaptureIntent())
}
