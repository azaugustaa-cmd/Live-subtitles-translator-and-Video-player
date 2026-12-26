package com.example.ui.components

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.net.Uri
import android.view.TextureView
import androidx.annotation.OptIn
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.extractor.DefaultExtractorsFactory
import coil.compose.AsyncImage
import com.example.core.AiTranslationState
import com.example.core.ImportedMediaType
import com.example.core.OverlaySettings
import com.example.core.SampleScene
import com.example.core.SrtParser
import kotlinx.coroutines.delay

/**
 * Persistent Media3 ExoPlayer playback & frame-capture controller supporting broad video
 * containers/codecs (MP4, MKV, WebM, MOV, AVI, FLV, TS, M2TS, 3GP, OGV, MPEG, HLS, DASH, RTSP)
 * with decoder fallback. Survives inline <-> fullscreen transitions and orientation rotations
 * without resetting playback position or losing live translation state.
 */
@OptIn(UnstableApi::class)
class VideoFrameCaptureController {
    internal var textureViewRef: TextureView? = null
    internal var exoPlayerRef: ExoPlayer? = null
    internal var preparedUri: Uri? = null
    internal var videoWidth: Int = 0
    internal var videoHeight: Int = 0
    internal var pixelWidthHeightRatio: Float = 1f

    /** Width divided by height of the video as displayed; 0 until it is known. */
    var videoAspect: Float by mutableFloatStateOf(0f)
        private set
    private var lastTransformKey: String = ""
    private var activeListener: Player.Listener? = null

    fun ensurePlayer(
        context: Context,
        uri: Uri,
        textureView: TextureView,
        onPlayingChanged: (Boolean) -> Unit,
        onDurationKnown: (Long) -> Unit,
        onError: (String?) -> Unit,
    ) {
        textureViewRef = textureView
        val existing = exoPlayerRef
        if (existing != null && preparedUri == uri) {
            existing.setVideoTextureView(textureView)
            applyAspectFitTransform(textureView)
            val dur = existing.duration
            if (dur > 0L) onDurationKnown(dur)
            onPlayingChanged(existing.isPlaying)
            return
        }

        releasePlayer()
        preparedUri = uri
        onError(null)

        val appContext = context.applicationContext
        val renderersFactory = DefaultRenderersFactory(appContext)
            .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER)
            .setEnableDecoderFallback(true)

        val extractorsFactory = DefaultExtractorsFactory()
            .setConstantBitrateSeekingEnabled(true)

        val mediaSourceFactory = DefaultMediaSourceFactory(appContext, extractorsFactory)

        val player = ExoPlayer.Builder(appContext, renderersFactory)
            .setMediaSourceFactory(mediaSourceFactory)
            .build()
            .apply {
                repeatMode = Player.REPEAT_MODE_ONE
                playWhenReady = true
            }

        val listener = object : Player.Listener {
            override fun onVideoSizeChanged(videoSize: VideoSize) {
                videoWidth = videoSize.width
                videoHeight = videoSize.height
                pixelWidthHeightRatio = if (videoSize.pixelWidthHeightRatio > 0f) {
                    videoSize.pixelWidthHeightRatio
                } else {
                    1f
                }
                if (videoWidth > 0 && videoHeight > 0) {
                    videoAspect = videoWidth * pixelWidthHeightRatio / videoHeight
                }
                lastTransformKey = ""
                applyAspectFitTransform(textureViewRef)
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_READY) {
                    val dur = player.duration
                    if (dur > 0L) onDurationKnown(dur)
                    onError(null)
                }
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                onPlayingChanged(isPlaying)
            }

            override fun onPlayerError(error: PlaybackException) {
                val detail = when (error.errorCode) {
                    PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
                    PlaybackException.ERROR_CODE_DECODING_FAILED,
                    PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
                    -> "This video codec isn't supported by this device's decoder (${error.errorCodeName})."
                    PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND,
                    PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE,
                    -> "Could not read the selected video file."
                    else -> error.localizedMessage ?: "Unable to play this video format."
                }
                onError(detail)
                onPlayingChanged(false)
            }
        }

        activeListener = listener
        player.addListener(listener)
        player.setVideoTextureView(textureView)
        player.setMediaItem(MediaItem.fromUri(uri))
        player.prepare()
        exoPlayerRef = player
    }

    fun captureCurrentFrame(): Bitmap? {
        val tv = textureViewRef ?: return null
        if (!tv.isAvailable || tv.width <= 0 || tv.height <= 0) return null
        val full = runCatching { tv.getBitmap(tv.width, tv.height) }.getOrNull() ?: return null
        // Crop to the actual rendered video rectangle (ignoring letterbox/pillarbox bars)
        // so hardcoded subtitle vision scans stay crisp in both portrait and landscape.
        if (videoWidth <= 0 || videoHeight <= 0) return full
        val viewRatio = tv.width.toFloat() / tv.height.toFloat()
        val vidRatio = (videoWidth.toFloat() * pixelWidthHeightRatio) / videoHeight.toFloat()
        val cropX: Int
        val cropY: Int
        val cropW: Int
        val cropH: Int
        if (vidRatio > viewRatio) {
            cropH = (tv.width / vidRatio).toInt().coerceIn(1, tv.height)
            cropY = ((tv.height - cropH) / 2).coerceAtLeast(0)
            cropX = 0
            cropW = tv.width
        } else {
            cropW = (tv.height * vidRatio).toInt().coerceIn(1, tv.width)
            cropX = ((tv.width - cropW) / 2).coerceAtLeast(0)
            cropY = 0
            cropH = tv.height
        }
        return if (cropW == full.width && cropH == full.height) {
            full
        } else {
            runCatching {
                val cropped = Bitmap.createBitmap(full, cropX, cropY, cropW, cropH)
                if (cropped != full) full.recycle()
                cropped
            }.getOrDefault(full)
        }
    }

    fun applyAspectFitTransform(textureView: TextureView? = textureViewRef) {
        val tv = textureView ?: return
        val vw = tv.width
        val vh = tv.height
        if (vw <= 0 || vh <= 0 || videoWidth <= 0 || videoHeight <= 0) return

        val key = "${System.identityHashCode(tv)}:$vw:$vh:$videoWidth:$videoHeight:$pixelWidthHeightRatio"
        if (key == lastTransformKey) return
        lastTransformKey = key

        val viewRatio = vw.toFloat() / vh.toFloat()
        val vidRatio = (videoWidth.toFloat() * pixelWidthHeightRatio) / videoHeight.toFloat()
        val scaleX: Float
        val scaleY: Float
        if (vidRatio > viewRatio) {
            scaleX = 1f
            scaleY = viewRatio / vidRatio
        } else {
            scaleX = vidRatio / viewRatio
            scaleY = 1f
        }
        val matrix = Matrix()
        matrix.setScale(scaleX, scaleY, vw / 2f, vh / 2f)
        tv.setTransform(matrix)
    }

    fun togglePlayPause(): Boolean {
        val player = exoPlayerRef ?: return false
        return if (player.isPlaying) {
            player.pause()
            false
        } else {
            player.play()
            true
        }
    }

    fun seekTo(positionMs: Long) {
        val player = exoPlayerRef ?: return
        val dur = player.duration
        val maxPos = if (dur > 0L) dur else positionMs
        player.seekTo(positionMs.coerceIn(0L, maxPos))
    }

    fun detachTextureView(view: TextureView) {
        runCatching { exoPlayerRef?.clearVideoTextureView(view) }
        if (textureViewRef === view) {
            textureViewRef = null
        }
        lastTransformKey = ""
    }

    fun releasePlayer() {
        val player = exoPlayerRef
        if (player != null) {
            activeListener?.let { player.removeListener(it) }
            textureViewRef?.let { runCatching { player.clearVideoTextureView(it) } }
            runCatching { player.release() }
        }
        activeListener = null
        exoPlayerRef = null
        preparedUri = null
        videoWidth = 0
        videoHeight = 0
        pixelWidthHeightRatio = 1f
        lastTransformKey = ""
    }
}

@Composable
fun CinemaVideoPlayerStage(
    scene: SampleScene,
    localVideoUri: Uri?,
    localMediaType: ImportedMediaType,
    localImageBitmap: Bitmap?,
    playbackError: String?,
    sampleCueText: String,
    translationState: AiTranslationState,
    settings: OverlaySettings,
    showScanGuide: Boolean,
    captureController: VideoFrameCaptureController,
    onPositionUpdate: (positionMs: Long, durationMs: Long, isPlaying: Boolean) -> Unit,
    onPlaybackError: (String?) -> Unit,
    onAutoScanFrame: (Bitmap) -> Unit,
    onEnterFullscreen: () -> Unit,
    onBubblePositionChange: (posX: Float, posY: Float) -> Unit = { _, _ -> },
    onBubbleResetPosition: () -> Unit = {},
    onToggleBubbleLock: () -> Unit = {},
    onScanZoneChange: ((top: Float, bottom: Float, left: Float, right: Float) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val isImage = localMediaType == ImportedMediaType.IMAGE && localVideoUri != null
    val isVideo = localMediaType == ImportedMediaType.VIDEO && localVideoUri != null
    var localPlaying by remember(localVideoUri) { mutableStateOf(true) }
    var positionMs by remember(localVideoUri) { mutableLongStateOf(0L) }
    var durationMs by remember(localVideoUri) { mutableLongStateOf(0L) }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .aspectRatio(16f / 9.4f)
            .clip(RoundedCornerShape(22.dp))
            .background(Color.Black),
    ) {
        val stageHeight = maxHeight

        when {
            isImage && localVideoUri != null -> {
                ImportedImageBackdrop(
                    uri = localVideoUri,
                    fallbackBitmap = localImageBitmap,
                    contentDescription = "Imported picture",
                    modifier = Modifier.fillMaxSize(),
                )
            }

            isVideo && localVideoUri != null -> {
                TextureVideoPlayer(
                    uri = localVideoUri,
                    controller = captureController,
                    onPlayingChanged = { localPlaying = it },
                    onDurationKnown = { durationMs = it },
                    onError = onPlaybackError,
                    modifier = Modifier
                        .fillMaxSize()
                        .clickable {
                            localPlaying = captureController.togglePlayPause()
                        },
                )

                VideoFramePollEffect(
                    localVideoUri = localVideoUri,
                    captureController = captureController,
                    settings = settings,
                    onTick = { pos, dur, playing ->
                        positionMs = pos
                        if (dur > 0) durationMs = dur
                        localPlaying = playing
                        onPositionUpdate(pos, dur, playing)
                    },
                    onAutoScanFrame = onAutoScanFrame,
                )
            }

            else -> {
                CinemaSceneBackdrop(
                    scene = scene,
                    sampleCueText = sampleCueText,
                    translationState = translationState,
                    bottomOffsetPercent = settings.bottomOffsetPercent,
                    stageHeight = stageHeight,
                )
            }
        }

        if (isVideo && !playbackError.isNullOrBlank()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.72f))
                    .padding(20.dp),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ErrorOutline,
                        contentDescription = "Playback error",
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(32.dp),
                    )
                    Text(
                        text = playbackError,
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.White,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }

        if (!isImage) {
            HardcodedScanBandOverlay(
                bandTopPercent = settings.scanBandTopPercent,
                bandHeightPercent = settings.scanBandHeightPercent,
                bandLeftPercent = settings.scanBandLeftPercent,
                bandRightPercent = settings.scanBandRightPercent,
                visible = showScanGuide,
                videoAspect = if (isVideo) captureController.videoAspect else 0f,
                onAdjustBounds = onScanZoneChange,
            )
        }

        // Top-left live status badge
        Row(
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = Color.Black.copy(alpha = 0.62f),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(
                                when (translationState) {
                                    is AiTranslationState.Translating -> MaterialTheme.colorScheme.secondary
                                    is AiTranslationState.Active -> MaterialTheme.colorScheme.tertiary
                                    is AiTranslationState.Error -> MaterialTheme.colorScheme.error
                                    is AiTranslationState.Idle -> MaterialTheme.colorScheme.primary
                                }
                            ),
                    )
                    Text(
                        text = when {
                            isImage -> "PICTURE"
                            isVideo -> "LOCAL VIDEO"
                            else -> "LIVE PREVIEW"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White,
                    )
                }
            }
        }

        // Top-right timecode badge + Fullscreen expand button (48dp touch target)
        Row(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (isVideo) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = Color.Black.copy(alpha = 0.62f),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Icon(
                            imageVector = if (localPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                            contentDescription = if (localPlaying) "Playing" else "Paused",
                            tint = Color.White,
                            modifier = Modifier.size(12.dp),
                        )
                        Text(
                            text = "${SrtParser.formatTimecode(positionMs)} / ${SrtParser.formatTimecode(durationMs)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White,
                        )
                    }
                }
            }
            IconButton(
                onClick = onEnterFullscreen,
                modifier = Modifier.testTag("enter_fullscreen_button"),
            ) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.62f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Fullscreen,
                        contentDescription = if (isImage) "Enter fullscreen picture" else "Enter fullscreen video",
                        tint = Color.White,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }

        // Seamless AI Translated Subtitle Overlay — freely draggable & lockable anywhere!
        if (translationState !is AiTranslationState.Idle || localVideoUri != null) {
            DraggableSubtitleOverlay(
                state = translationState,
                settings = settings,
                onPositionChange = onBubblePositionChange,
                onResetPosition = onBubbleResetPosition,
                onToggleLock = onToggleBubbleLock,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

@Composable
internal fun ImportedImageBackdrop(
    uri: Uri,
    fallbackBitmap: Bitmap?,
    contentDescription: String,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier.background(Color.Black),
        contentAlignment = Alignment.Center,
    ) {
        if (fallbackBitmap != null && !fallbackBitmap.isRecycled) {
            Image(
                bitmap = fallbackBitmap.asImageBitmap(),
                contentDescription = contentDescription,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            AsyncImage(
                model = uri,
                contentDescription = contentDescription,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

@Composable
internal fun CinemaSceneBackdrop(
    scene: SampleScene,
    sampleCueText: String,
    translationState: AiTranslationState,
    bottomOffsetPercent: Float,
    stageHeight: androidx.compose.ui.unit.Dp,
    modifier: Modifier = Modifier,
) {
    val infiniteTransition = rememberInfiniteTransition(label = "cinema_ken_burns")
    val scale by infiniteTransition.animateFloat(
        initialValue = 1.0f,
        targetValue = 1.06f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 14_000, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "cinema_scale",
    )
    val previewPainter = if (LocalInspectionMode.current) {
        painterResource(scene.backdropRes)
    } else {
        null
    }
    Box(modifier = modifier.fillMaxSize()) {
        AsyncImage(
            model = scene.backdropRes,
            contentDescription = scene.title,
            placeholder = previewPainter,
            error = previewPainter,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                },
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            Color.Black.copy(alpha = 0.28f),
                            Color.Transparent,
                            Color.Black.copy(alpha = 0.72f),
                        )
                    )
                ),
        )
        if (translationState is AiTranslationState.Idle && sampleCueText.isNotBlank()) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(
                        bottom = stageHeight * bottomOffsetPercent.coerceIn(0.05f, 0.30f),
                        start = 20.dp,
                        end = 20.dp,
                    ),
            ) {
                Text(
                    text = sampleCueText,
                    style = MaterialTheme.typography.bodyLarge.copy(
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                    ),
                    color = Color.White.copy(alpha = 0.90f),
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

@OptIn(UnstableApi::class)
@Composable
internal fun VideoFramePollEffect(
    localVideoUri: Uri,
    captureController: VideoFrameCaptureController,
    settings: OverlaySettings,
    onTick: (positionMs: Long, durationMs: Long, isPlaying: Boolean) -> Unit,
    onAutoScanFrame: (Bitmap) -> Unit,
) {
    LaunchedEffect(localVideoUri, settings.autoScanHardcoded, settings.scanIntervalMs) {
        var lastScanAt = 0L
        var lastTickAt = 0L
        var lastPos = -1L
        var lastDur = -1L
        var lastPlaying: Boolean? = null
        while (true) {
            val player = captureController.exoPlayerRef
            if (player != null) {
                val pos = player.currentPosition.coerceAtLeast(0L)
                val dur = player.duration.takeIf { it > 0L } ?: 0L
                val playing = player.isPlaying
                val now = System.currentTimeMillis()
                val isTickDue = now - lastTickAt >= 300L && (pos != lastPos || dur != lastDur)
                if (isTickDue || playing != lastPlaying) {
                    lastTickAt = now
                    lastPos = pos
                    lastDur = dur
                    lastPlaying = playing
                    onTick(pos, dur, playing)
                }

                if (playing && settings.autoScanHardcoded &&
                    now - lastScanAt >= settings.scanIntervalMs.coerceIn(250L, 4000L)
                ) {
                    lastScanAt = now
                    captureController.captureCurrentFrame()?.let { bitmap ->
                        onAutoScanFrame(bitmap)
                    }
                }
            }
            delay(50L)
        }
    }
}

@OptIn(UnstableApi::class)
@Composable
internal fun TextureVideoPlayer(
    uri: Uri,
    controller: VideoFrameCaptureController,
    onPlayingChanged: (Boolean) -> Unit,
    onDurationKnown: (Long) -> Unit,
    onError: (String?) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current

    // The view gets the video's own shape, so captured frames need no correction for black bars.
    // With a taller view, scans in portrait fullscreen never found the subtitles.
    val aspect = controller.videoAspect
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        AndroidView(
            modifier = if (aspect > 0f) Modifier.aspectRatio(aspect) else Modifier.fillMaxSize(),
            factory = { ctx ->
                TextureView(ctx).apply {
                    controller.ensurePlayer(
                        context = context,
                        uri = uri,
                        textureView = this,
                        onPlayingChanged = onPlayingChanged,
                        onDurationKnown = onDurationKnown,
                        onError = onError,
                    )
                    addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
                        controller.applyAspectFitTransform(v as? TextureView)
                    }
                }
            },
            update = { view ->
                controller.ensurePlayer(
                    context = context,
                    uri = uri,
                    textureView = view,
                    onPlayingChanged = onPlayingChanged,
                    onDurationKnown = onDurationKnown,
                    onError = onError,
                )
                controller.applyAspectFitTransform(view)
            },
            onRelease = { view ->
                controller.detachTextureView(view)
            },
        )
    }
}
