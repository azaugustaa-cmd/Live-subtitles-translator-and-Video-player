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
import androidx.compose.runtime.rememberUpdatedState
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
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
import com.example.core.ScanZoneBounds
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

private enum class ScanZoneEdge { TOP, BOTTOM, LEFT, RIGHT }

@Composable
fun HardcodedScanBandOverlay(
    bandTopPercent: Float,
    bandHeightPercent: Float,
    visible: Boolean,
    modifier: Modifier = Modifier,
    videoAspect: Float = 0f,
    bandLeftPercent: Float = ScanZoneBounds.DEFAULT_LEFT,
    bandRightPercent: Float = ScanZoneBounds.DEFAULT_RIGHT,
    onAdjustBounds: ((top: Float, bottom: Float, left: Float, right: Float) -> Unit)? = null,
) {
    if (!visible) return

    val externalBounds = remember(bandTopPercent, bandHeightPercent, bandLeftPercent, bandRightPercent) {
        ScanZoneBounds.fromTopHeightLeftRight(
            top = bandTopPercent,
            height = bandHeightPercent,
            left = bandLeftPercent,
            right = bandRightPercent,
        )
    }

    var activeEdge by remember { mutableStateOf<ScanZoneEdge?>(null) }
    var localBounds by remember { mutableStateOf(externalBounds) }
    LaunchedEffect(externalBounds, activeEdge) {
        if (activeEdge == null) {
            localBounds = externalBounds
        }
    }

    val currentOnAdjust by rememberUpdatedState(onAdjustBounds)
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        // The scan zone is a share of the video frame, which can be smaller than the container.
        val validAspect = videoAspect.isFinite() && videoAspect > 0f
        val videoWidth = if (validAspect) minOf(maxWidth, maxHeight * videoAspect) else maxWidth
        val videoHeight = if (validAspect) minOf(maxHeight, maxWidth / videoAspect) else maxHeight
        val originX = (maxWidth - videoWidth) / 2
        val originY = (maxHeight - videoHeight) / 2

        val videoWidthPx = with(density) { videoWidth.toPx() }.coerceAtLeast(1f)
        val videoHeightPx = with(density) { videoHeight.toPx() }.coerceAtLeast(1f)
        val originXPx = with(density) { originX.toPx() }
        val originYPx = with(density) { originY.toPx() }
        val handleBoxSize = 48.dp
        val halfHandlePx = with(density) { (handleBoxSize / 2).toPx() }

        val boxLeft = originX + videoWidth * localBounds.left
        val boxTop = originY + videoHeight * localBounds.top
        val boxWidth = (videoWidth * localBounds.width).coerceAtLeast(24.dp)
        val boxHeight = (videoHeight * localBounds.height).coerceAtLeast(18.dp)
        val centerX = boxLeft + boxWidth / 2
        val centerY = boxTop + boxHeight / 2

        val accentColor = MaterialTheme.colorScheme.primary
        val isDraggingAny = activeEdge != null

        // Main crop rectangle (matches exact FrameDiffDetector bounds)
        Box(
            modifier = Modifier
                .offset(x = boxLeft, y = boxTop)
                .size(width = boxWidth, height = boxHeight)
                .clip(RoundedCornerShape(8.dp))
                .border(
                    width = if (isDraggingAny) 2.dp else 1.5.dp,
                    color = accentColor.copy(alpha = if (isDraggingAny) 0.95f else 0.75f),
                    shape = RoundedCornerShape(8.dp),
                )
                .background(accentColor.copy(alpha = if (isDraggingAny) 0.12f else 0.06f)),
        ) {
            Row(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(horizontal = 6.dp, vertical = 4.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(MaterialTheme.colorScheme.background.copy(alpha = 0.78f))
                    .padding(horizontal = 6.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.CenterFocusStrong,
                    contentDescription = null,
                    tint = accentColor,
                    modifier = Modifier.size(11.dp),
                )
                Text(
                    text = if (isDraggingAny) {
                        "T${(localBounds.top * 100).roundToInt()} B${(localBounds.bottom * 100).roundToInt()} " +
                            "L${(localBounds.left * 100).roundToInt()} R${(localBounds.right * 100).roundToInt()}"
                    } else {
                        "SCAN ZONE"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = accentColor,
                    maxLines = 1,
                    overflow = TextOverflow.Clip,
                )
            }
        }

        if (onAdjustBounds != null) {
            val handleColor = accentColor
            // TOP edge handle
            ScanZoneEdgeHandle(
                edge = ScanZoneEdge.TOP,
                isActive = activeEdge == ScanZoneEdge.TOP,
                accentColor = handleColor,
                description = "Drag to adjust scan zone top edge",
                testTag = "scan_zone_handle_top",
                offsetProvider = {
                    IntOffset(
                        x = (with(density) { centerX.toPx() } - halfHandlePx).roundToInt(),
                        y = (originYPx + localBounds.top * videoHeightPx - halfHandlePx).roundToInt(),
                    )
                },
                onDragStart = {
                    activeEdge = ScanZoneEdge.TOP
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                },
                onDragDelta = { _, dy ->
                    val nextTop = (localBounds.top + dy / videoHeightPx)
                        .let { if (it.isFinite()) it else localBounds.top }
                        .coerceIn(0f, (localBounds.bottom - ScanZoneBounds.MIN_HEIGHT).coerceAtLeast(0f))
                    val next = ScanZoneBounds.normalize(nextTop, localBounds.bottom, localBounds.left, localBounds.right)
                    localBounds = next
                    currentOnAdjust?.invoke(next.top, next.bottom, next.left, next.right)
                },
                onDragEnd = { activeEdge = null },
            )

            // BOTTOM edge handle
            ScanZoneEdgeHandle(
                edge = ScanZoneEdge.BOTTOM,
                isActive = activeEdge == ScanZoneEdge.BOTTOM,
                accentColor = handleColor,
                description = "Drag to adjust scan zone bottom edge",
                testTag = "scan_zone_handle_bottom",
                offsetProvider = {
                    IntOffset(
                        x = (with(density) { centerX.toPx() } - halfHandlePx).roundToInt(),
                        y = (originYPx + localBounds.bottom * videoHeightPx - halfHandlePx).roundToInt(),
                    )
                },
                onDragStart = {
                    activeEdge = ScanZoneEdge.BOTTOM
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                },
                onDragDelta = { _, dy ->
                    val nextBottom = (localBounds.bottom + dy / videoHeightPx)
                        .let { if (it.isFinite()) it else localBounds.bottom }
                        .coerceIn((localBounds.top + ScanZoneBounds.MIN_HEIGHT).coerceAtMost(1f), 1f)
                    val next = ScanZoneBounds.normalize(localBounds.top, nextBottom, localBounds.left, localBounds.right)
                    localBounds = next
                    currentOnAdjust?.invoke(next.top, next.bottom, next.left, next.right)
                },
                onDragEnd = { activeEdge = null },
            )

            // LEFT edge handle
            ScanZoneEdgeHandle(
                edge = ScanZoneEdge.LEFT,
                isActive = activeEdge == ScanZoneEdge.LEFT,
                accentColor = handleColor,
                description = "Drag to adjust scan zone left edge",
                testTag = "scan_zone_handle_left",
                offsetProvider = {
                    IntOffset(
                        x = (originXPx + localBounds.left * videoWidthPx - halfHandlePx).roundToInt(),
                        y = (with(density) { centerY.toPx() } - halfHandlePx).roundToInt(),
                    )
                },
                onDragStart = {
                    activeEdge = ScanZoneEdge.LEFT
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                },
                onDragDelta = { dx, _ ->
                    val nextLeft = (localBounds.left + dx / videoWidthPx)
                        .let { if (it.isFinite()) it else localBounds.left }
                        .coerceIn(0f, (localBounds.right - ScanZoneBounds.MIN_WIDTH).coerceAtLeast(0f))
                    val next = ScanZoneBounds.normalize(localBounds.top, localBounds.bottom, nextLeft, localBounds.right)
                    localBounds = next
                    currentOnAdjust?.invoke(next.top, next.bottom, next.left, next.right)
                },
                onDragEnd = { activeEdge = null },
            )

            // RIGHT edge handle
            ScanZoneEdgeHandle(
                edge = ScanZoneEdge.RIGHT,
                isActive = activeEdge == ScanZoneEdge.RIGHT,
                accentColor = handleColor,
                description = "Drag to adjust scan zone right edge",
                testTag = "scan_zone_handle_right",
                offsetProvider = {
                    IntOffset(
                        x = (originXPx + localBounds.right * videoWidthPx - halfHandlePx).roundToInt(),
                        y = (with(density) { centerY.toPx() } - halfHandlePx).roundToInt(),
                    )
                },
                onDragStart = {
                    activeEdge = ScanZoneEdge.RIGHT
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                },
                onDragDelta = { dx, _ ->
                    val nextRight = (localBounds.right + dx / videoWidthPx)
                        .let { if (it.isFinite()) it else localBounds.right }
                        .coerceIn((localBounds.left + ScanZoneBounds.MIN_WIDTH).coerceAtMost(1f), 1f)
                    val next = ScanZoneBounds.normalize(localBounds.top, localBounds.bottom, localBounds.left, nextRight)
                    localBounds = next
                    currentOnAdjust?.invoke(next.top, next.bottom, next.left, next.right)
                },
                onDragEnd = { activeEdge = null },
            )
        }
    }
}

@Composable
private fun ScanZoneEdgeHandle(
    edge: ScanZoneEdge,
    isActive: Boolean,
    accentColor: Color,
    description: String,
    testTag: String,
    offsetProvider: () -> IntOffset,
    onDragStart: () -> Unit,
    onDragDelta: (dx: Float, dy: Float) -> Unit,
    onDragEnd: () -> Unit,
) {
    val currentOnDragStart by rememberUpdatedState(onDragStart)
    val currentOnDragDelta by rememberUpdatedState(onDragDelta)
    val currentOnDragEnd by rememberUpdatedState(onDragEnd)
    val horizontal = edge == ScanZoneEdge.TOP || edge == ScanZoneEdge.BOTTOM

    Box(
        modifier = Modifier
            .offset { offsetProvider() }
            .size(48.dp)
            .semantics { contentDescription = description }
            .pointerInput(edge) {
                detectDragGestures(
                    onDragStart = { currentOnDragStart() },
                    onDragEnd = { currentOnDragEnd() },
                    onDragCancel = { currentOnDragEnd() },
                    onDrag = { change, dragAmount ->
                        change.consume()
                        currentOnDragDelta(dragAmount.x, dragAmount.y)
                    },
                )
            }
            .testTag(testTag),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(
                    width = if (horizontal) if (isActive) 34.dp else 26.dp else if (isActive) 8.dp else 6.dp,
                    height = if (horizontal) if (isActive) 8.dp else 6.dp else if (isActive) 34.dp else 26.dp,
                )
                .clip(RoundedCornerShape(50))
                .background(if (isActive) accentColor else Color(0xEE121620))
                .border(
                    width = 1.5.dp,
                    color = accentColor,
                    shape = RoundedCornerShape(50),
                ),
        )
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
