package com.example.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CenterFocusStrong
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.core.AiTranslationState
import com.example.core.BackdropStyle
import com.example.core.DisplayMode
import com.example.core.LanguageCatalog
import com.example.core.OverlaySettings
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

@Composable
fun HardcodedScanBandOverlay(
    bandTopPercent: Float,
    bandHeightPercent: Float,
    visible: Boolean,
    modifier: Modifier = Modifier,
    videoAspect: Float = 0f,
) {
    if (!visible) return
    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        // The band is a share of the video, which can be smaller than the space it is shown in.
        val videoWidth = if (videoAspect > 0f) minOf(maxWidth, maxHeight * videoAspect) else maxWidth
        val videoHeight = if (videoAspect > 0f) minOf(maxHeight, maxWidth / videoAspect) else maxHeight
        val sidePadding = (maxWidth - videoWidth) / 2 + 14.dp
        val topPadding = (maxHeight - videoHeight) / 2 + videoHeight * bandTopPercent.coerceIn(0.05f, 0.88f)
        val bandHeight = videoHeight * bandHeightPercent.coerceIn(0.10f, 0.40f)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = topPadding, start = sidePadding, end = sidePadding)
                .height(bandHeight)
                .clip(RoundedCornerShape(10.dp))
                .border(
                    width = 1.25.dp,
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.65f),
                    shape = RoundedCornerShape(10.dp),
                )
                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.06f)),
        ) {
            Row(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(horizontal = 8.dp, vertical = 4.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(MaterialTheme.colorScheme.background.copy(alpha = 0.72f))
                    .padding(horizontal = 6.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.CenterFocusStrong,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(11.dp),
                )
                Text(
                    text = "HARDSUB SCAN ZONE",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
    }
}

/**
 * Wraps SeamlessSubtitleOverlay so users can freely drag the translated subtitle bubble
 * anywhere across the playing video. Tap reveals a compact lock/unlock button in the
 * top-right corner to pin the bubble in place or unlock it for dragging.
 * Double-tap resets it to its original bottom-center position (only when unlocked).
 * Normalized (0..1, 0..1) coordinates survive portrait <-> landscape rotations seamlessly.
 */
@Composable
fun DraggableSubtitleOverlay(
    state: AiTranslationState,
    settings: OverlaySettings,
    onPositionChange: (posX: Float, posY: Float) -> Unit,
    onResetPosition: () -> Unit,
    onToggleLock: () -> Unit = {},
    modifier: Modifier = Modifier,
    bottomReservedPx: Int = 0,
) {
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    var bubbleSize by remember { mutableStateOf(IntSize.Zero) }
    var isDragging by remember { mutableStateOf(false) }
    var showLockButton by remember { mutableStateOf(false) }
    var lockInteractionTick by remember { mutableIntStateOf(0) }
    var localPosX by remember { mutableFloatStateOf(settings.bubblePosX) }
    var localPosY by remember { mutableFloatStateOf(settings.bubblePosY) }

    // Keep local drag coordinates synced with persisted settings whenever not actively dragging.
    LaunchedEffect(settings.bubblePosX, settings.bubblePosY, isDragging) {
        if (!isDragging) {
            localPosX = settings.bubblePosX.coerceIn(0f, 1f)
            localPosY = settings.bubblePosY.coerceIn(0f, 1f)
        }
    }

    // Auto-hide the corner lock/unlock icon button after 3.2 seconds of inactivity.
    LaunchedEffect(showLockButton, lockInteractionTick) {
        if (showLockButton) {
            delay(3200L)
            showLockButton = false
        }
    }

    val hasVisibleBubble = state !is AiTranslationState.Idle

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val marginPx = with(density) { 8.dp.roundToPx() }
        val containerW = constraints.maxWidth
        val containerH = constraints.maxHeight
        val maxOffsetX = (containerW - bubbleSize.width - marginPx * 2).coerceAtLeast(0)
        val effectiveMaxH = (containerH - bottomReservedPx - bubbleSize.height - marginPx * 2).coerceAtLeast(0)

        val dragModifier = if (!settings.bubbleLocked) {
            Modifier.pointerInput(containerW, containerH, bubbleSize, bottomReservedPx, settings.bubbleLocked) {
                detectDragGestures(
                    onDragStart = {
                        isDragging = true
                        showLockButton = false
                    },
                    onDragEnd = {
                        isDragging = false
                        val safeX = if (localPosX.isFinite()) localPosX.coerceIn(0f, 1f) else 0.5f
                        val safeY = if (localPosY.isFinite()) localPosY.coerceIn(0f, 1f) else 0.88f
                        localPosX = safeX
                        localPosY = safeY
                        onPositionChange(safeX, safeY)
                    },
                    onDragCancel = {
                        isDragging = false
                        val safeX = if (localPosX.isFinite()) localPosX.coerceIn(0f, 1f) else 0.5f
                        val safeY = if (localPosY.isFinite()) localPosY.coerceIn(0f, 1f) else 0.88f
                        localPosX = safeX
                        localPosY = safeY
                        onPositionChange(safeX, safeY)
                    },
                    onDrag = { change, dragAmount ->
                        change.consume()
                        val rangeX = (containerW - bubbleSize.width - marginPx * 2).coerceAtLeast(1)
                        val rangeY = (containerH - bottomReservedPx - bubbleSize.height - marginPx * 2).coerceAtLeast(1)
                        val nextX = localPosX + dragAmount.x / rangeX.toFloat()
                        val nextY = localPosY + dragAmount.y / rangeY.toFloat()
                        if (nextX.isFinite()) localPosX = nextX.coerceIn(0f, 1f)
                        if (nextY.isFinite()) localPosY = nextY.coerceIn(0f, 1f)
                    },
                )
            }
        } else {
            Modifier
        }

        Box(
            modifier = Modifier
                .offset {
                    val safeX = if (localPosX.isFinite()) localPosX.coerceIn(0f, 1f) else 0.5f
                    val safeY = if (localPosY.isFinite()) localPosY.coerceIn(0f, 1f) else 0.88f
                    IntOffset(
                        x = (marginPx + safeX * maxOffsetX).roundToInt(),
                        y = (marginPx + safeY * effectiveMaxH).roundToInt(),
                    )
                }
                .widthIn(max = maxWidth - 20.dp)
                .onSizeChanged { bubbleSize = it }
                .pointerInput(settings.bubbleLocked) {
                    detectTapGestures(
                        onTap = {
                            showLockButton = !showLockButton
                            lockInteractionTick++
                        },
                        onDoubleTap = if (!settings.bubbleLocked) {
                            {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                localPosX = 0.5f
                                localPosY = 0.88f
                                showLockButton = false
                                onResetPosition()
                            }
                        } else {
                            null
                        },
                    )
                }
                .then(dragModifier)
                .testTag("draggable_subtitle_bubble"),
        ) {
            SeamlessSubtitleOverlay(
                state = state,
                settings = settings,
                isDragging = isDragging,
                isLocked = settings.bubbleLocked,
                showLockHint = showLockButton,
                fillWidth = false,
                modifier = Modifier.padding(top = 6.dp, end = 6.dp),
            )

            // Compact circular Lock / Unlock button in top-right corner (48.dp min touch target).
            AnimatedVisibility(
                visible = showLockButton && hasVisibleBubble,
                enter = fadeIn() + scaleIn(initialScale = 0.78f),
                exit = fadeOut() + scaleOut(targetScale = 0.78f),
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .offset(x = 10.dp, y = (-10).dp),
            ) {
                val ringColor = if (settings.bubbleLocked) {
                    MaterialTheme.colorScheme.secondary
                } else {
                    MaterialTheme.colorScheme.primary
                }
                Box(
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(Color(0xEE121620))
                        .border(width = 1.25.dp, color = ringColor, shape = CircleShape)
                        .clickable {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onToggleLock()
                            lockInteractionTick++
                        }
                        .testTag("bubble_lock_toggle_button"),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = if (settings.bubbleLocked) {
                            Icons.Rounded.Lock
                        } else {
                            Icons.Rounded.LockOpen
                        },
                        contentDescription = if (settings.bubbleLocked) {
                            "Unlock subtitle bubble position"
                        } else {
                            "Lock subtitle bubble position"
                        },
                        tint = ringColor,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        }
    }
}

@Composable
fun SeamlessSubtitleOverlay(
    state: AiTranslationState,
    settings: OverlaySettings,
    modifier: Modifier = Modifier,
    isDragging: Boolean = false,
    isLocked: Boolean = false,
    showLockHint: Boolean = false,
    fillWidth: Boolean = true,
) {
    val targetLang = LanguageCatalog.findTarget(settings.targetLanguageCode)
    val layoutDir = if (targetLang.isRtl) LayoutDirection.Rtl else LayoutDirection.Ltr
    val textColor = Color(settings.colorPreset.colorArgb)
    val shadow = if (settings.showTextShadow) {
        Shadow(
            color = Color.Black.copy(alpha = 0.92f),
            offset = Offset(0f, 2f),
            blurRadius = 10f,
        )
    } else {
        null
    }

    val backdropAlpha = when (settings.backdropStyle) {
        BackdropStyle.COVER_MASK -> maxOf(settings.backdropOpacity, 0.88f)
        BackdropStyle.CINEMA_BOX -> settings.backdropOpacity
        BackdropStyle.FROSTED_GLASS -> settings.backdropOpacity * 0.74f
        BackdropStyle.SHADOW_ONLY -> if (isDragging || (isLocked && showLockHint)) 0.35f else 0f
    }

    val containerBg = when (settings.backdropStyle) {
        BackdropStyle.COVER_MASK -> Color(0xFF06080E).copy(alpha = backdropAlpha)
        BackdropStyle.CINEMA_BOX -> Color(0xFF0A0D14).copy(alpha = backdropAlpha)
        BackdropStyle.FROSTED_GLASS -> Color(0xFF141A29).copy(alpha = backdropAlpha)
        BackdropStyle.SHADOW_ONLY -> if (isDragging || (isLocked && showLockHint)) Color(0xFF141A29).copy(alpha = 0.35f) else Color.Transparent
    }

    val borderStroke = when {
        isDragging -> BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary)
        isLocked && showLockHint -> BorderStroke(1.5.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.9f))
        settings.backdropStyle == BackdropStyle.FROSTED_GLASS -> BorderStroke(1.dp, Color.White.copy(alpha = 0.22f))
        settings.backdropStyle == BackdropStyle.COVER_MASK -> BorderStroke(0.5.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.28f))
        else -> null
    }

    val sizingMod = if (fillWidth) {
        modifier
            .fillMaxWidth()
            .padding(horizontal = if (settings.backdropStyle == BackdropStyle.COVER_MASK) 10.dp else 16.dp)
    } else {
        modifier
    }

    AnimatedContent(
        targetState = state,
        transitionSpec = { fadeIn() togetherWith fadeOut() },
        label = "subtitle_overlay_transition",
        modifier = sizingMod,
    ) { currentState ->
        when (currentState) {
            is AiTranslationState.Idle -> Unit

            is AiTranslationState.Translating -> if (currentState.isAutomatic && currentState.downloadMessage == null) {
                // Only a spinner, so the original subtitle stays readable while waiting.
                Surface(shape = CircleShape, color = containerBg.copy(alpha = maxOf(backdropAlpha, 0.72f))) {
                    CircularProgressIndicator(
                        modifier = Modifier.padding(7.dp).size(14.dp).testTag("translating_spinner"),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            } else {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = containerBg.copy(alpha = maxOf(backdropAlpha, 0.72f)),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(14.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = currentState.downloadMessage ?: if (currentState.isVisionScan) {
                                "Reading hardcoded subtitle & translating to ${targetLang.englishName}…"
                            } else {
                                "Translating to ${targetLang.englishName}…"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = if (currentState.downloadMessage != null) 2 else 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            is AiTranslationState.Active -> {
                val result = currentState.result
                CompositionLocalProvider(LocalLayoutDirection provides layoutDir) {
                    Surface(
                        shape = RoundedCornerShape(
                            if (settings.backdropStyle == BackdropStyle.COVER_MASK) 8.dp else 14.dp
                        ),
                        color = containerBg,
                        border = borderStroke,
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            DragHandlePill(visible = isDragging)

                            if (settings.displayMode == DisplayMode.ORIGINAL_ABOVE && result.originalText.isNotBlank()) {
                                Text(
                                    text = result.originalText,
                                    style = MaterialTheme.typography.bodySmall.copy(
                                        fontSize = maxOf(11f, settings.fontSizeSp - 5f).sp,
                                        shadow = shadow,
                                    ),
                                    color = Color(0xFFD1DAE9),
                                    textAlign = TextAlign.Center,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }

                            Text(
                                text = result.translatedText,
                                style = MaterialTheme.typography.bodyLarge.copy(
                                    fontSize = settings.fontSizeSp.sp,
                                    lineHeight = (settings.fontSizeSp * 1.32f).sp,
                                    fontWeight = FontWeight.Bold,
                                    shadow = shadow,
                                ),
                                color = textColor,
                                textAlign = TextAlign.Center,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis,
                            )

                            if (settings.displayMode == DisplayMode.DUAL_STACKED && result.originalText.isNotBlank()) {
                                Text(
                                    text = result.originalText,
                                    style = MaterialTheme.typography.bodySmall.copy(
                                        fontSize = maxOf(11f, settings.fontSizeSp - 6f).sp,
                                        shadow = shadow,
                                    ),
                                    color = Color(0xFFB8C4DA),
                                    textAlign = TextAlign.Center,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }

                            if (settings.backdropStyle != BackdropStyle.SHADOW_ONLY || isDragging || result.sentTo != null) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                    modifier = Modifier.padding(top = 1.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.AutoAwesome,
                                        contentDescription = null,
                                        tint = if (result.fromFrameVision) {
                                            MaterialTheme.colorScheme.secondary
                                        } else {
                                            MaterialTheme.colorScheme.primary
                                        },
                                        modifier = Modifier.size(10.dp),
                                    )
                                    Text(
                                        text = if (isDragging) {
                                            "RELEASE TO PLACE · DOUBLE-TAP RESET"
                                        } else {
                                            buildString {
                                                append(result.sourceLanguageCode.uppercase())
                                                append(" → ")
                                                append(targetLang.code.uppercase())
                                                result.sentTo?.let { append(" · VIA ${it.label.uppercase()}") }
                                                if (result.fromFrameVision) append(" · VISION")
                                                if (result.latencyMs > 0L) append(" · ${result.latencyMs}ms")
                                            }
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (isDragging) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f)
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }

            is AiTranslationState.Error -> {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.92f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.7f)),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ErrorOutline,
                            contentDescription = "Translation error",
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = currentState.message,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DragHandlePill(visible: Boolean) {
    if (!visible) return
    Box(
        modifier = Modifier
            .padding(bottom = 4.dp)
            .width(34.dp)
            .height(4.dp)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.9f)),
    )
}
