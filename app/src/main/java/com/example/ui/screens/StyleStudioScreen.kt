package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.R
import com.example.core.AiTranslationState
import com.example.core.BackdropStyle
import com.example.core.DisplayMode
import com.example.core.LanguageCatalog
import com.example.core.ScanZoneBounds
import com.example.core.SubtitleColorPreset
import com.example.core.TranslationResult
import com.example.ui.LanguagePickerTarget
import com.example.ui.MainUiState
import com.example.ui.SubGlassViewModel
import com.example.ui.components.HardcodedScanBandOverlay
import com.example.ui.components.SeamlessSubtitleOverlay
import com.example.ui.components.TranslationEngineSettings
import kotlin.math.roundToInt

@Composable
fun StyleStudioScreen(
    uiState: MainUiState,
    viewModel: SubGlassViewModel,
    modifier: Modifier = Modifier,
) {
    val settings = uiState.settings
    val targetLang = LanguageCatalog.findTarget(settings.targetLanguageCode)

    // Use real active translation if present; otherwise show a clear preview layout sample.
    val previewState = when (uiState.translationState) {
        is AiTranslationState.Active -> uiState.translationState
        else -> AiTranslationState.Active(
            TranslationResult(
                detected = true,
                sourceLanguageCode = "es",
                originalText = "Mira cómo cambia el mar al anochecer.",
                translatedText = "Watch how the sea changes at dusk.",
                modelUsed = "preview",
                latencyMs = 0L,
                fromFrameVision = true,
            )
        )
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 680.dp)
                .align(Alignment.TopCenter),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column {
                        Text(
                            text = "Overlay Studio",
                            style = MaterialTheme.typography.headlineMedium,
                        )
                        Text(
                            text = "Tune subtitle readability & hardcoded scan area",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Surface(
                        onClick = { viewModel.openLanguageMenu(LanguagePickerTarget.TARGET) },
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.primaryContainer,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("studio_language_button"),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Translate,
                                contentDescription = "Select language",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(16.dp),
                            )
                            Text(
                                text = "${targetLang.flagEmoji} ${targetLang.code.uppercase()}",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                            )
                        }
                    }
                }
            }

            // Live Preview Stage
            item {
                BoxWithConstraints(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(16f / 9.2f)
                        .clip(RoundedCornerShape(20.dp))
                        .background(Color.Black),
                ) {
                    val stageHeight = maxHeight
                    val previewPainter = if (LocalInspectionMode.current) {
                        painterResource(R.drawable.img_studio_scene)
                    } else {
                        null
                    }
                    AsyncImage(
                        model = R.drawable.img_studio_scene,
                        contentDescription = "Subtitle style preview frame",
                        placeholder = previewPainter,
                        error = previewPainter,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.verticalGradient(
                                    colors = listOf(
                                        Color.Transparent,
                                        Color.Black.copy(alpha = 0.55f),
                                    )
                                )
                            ),
                    )
                    HardcodedScanBandOverlay(
                        bandTopPercent = settings.scanBandTopPercent,
                        bandHeightPercent = settings.scanBandHeightPercent,
                        bandLeftPercent = settings.scanBandLeftPercent,
                        bandRightPercent = settings.scanBandRightPercent,
                        visible = true,
                        onAdjustBounds = { top, bottom, left, right ->
                            viewModel.updateScanZone(top, bottom, left, right)
                        },
                    )
                    SeamlessSubtitleOverlay(
                        state = previewState,
                        settings = settings,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(bottom = stageHeight * settings.bottomOffsetPercent.coerceIn(0.03f, 0.36f)),
                    )
                }
            }

            // Translation Engine Card
            item {
                StudioSectionCard(title = "Translation Engine") {
                    TranslationEngineSettings(
                        settings = settings,
                        onSelectEngine = { viewModel.selectTranslationEngine(it) },
                        onSelectFallback = { viewModel.selectFallbackEngine(it) },
                        onSelectClaudeModel = { viewModel.selectClaudeModel(it) },
                        onSelectClaudeEffort = { viewModel.selectClaudeEffort(it) },
                        onQuickDraftChange = { viewModel.updateQuickDraft(it) },
                        onSendImagesChange = { viewModel.updateSendImages(it) },
                        onManageLanguages = { viewModel.openLanguageDownloads() },
                        onManageKeys = { viewModel.openApiKeys() },
                    )
                }
            }

            // Backdrop & Display Mode Card
            item {
                StudioSectionCard(title = "Overlay Appearance") {
                    Text(
                        text = "BACKDROP MODE",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        BackdropStyle.entries.forEach { style ->
                            val selected = style == settings.backdropStyle
                            FilterChip(
                                selected = selected,
                                onClick = { viewModel.updateBackdropStyle(style) },
                                label = { Text(style.label) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                    selectedLabelColor = MaterialTheme.colorScheme.primary,
                                ),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("backdrop_chip_${style.id}"),
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "DISPLAY LAYOUT",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        DisplayMode.entries.forEach { mode ->
                            val selected = mode == settings.displayMode
                            FilterChip(
                                selected = selected,
                                onClick = { viewModel.updateDisplayMode(mode) },
                                label = { Text(mode.label) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                                    selectedLabelColor = MaterialTheme.colorScheme.secondary,
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag("display_mode_${mode.id}"),
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "SUBTITLE INK",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        SubtitleColorPreset.entries.forEach { preset ->
                            val selected = preset == settings.colorPreset
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable { viewModel.updateColorPreset(preset) }
                                    .padding(6.dp)
                                    .testTag("color_preset_${preset.id}"),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(34.dp)
                                        .clip(CircleShape)
                                        .background(Color(preset.colorArgb))
                                        .border(
                                            width = if (selected) 2.5.dp else 1.dp,
                                            color = if (selected) {
                                                MaterialTheme.colorScheme.primary
                                            } else {
                                                MaterialTheme.colorScheme.outline
                                            },
                                            shape = CircleShape,
                                        ),
                                )
                                Text(
                                    text = preset.label,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (selected) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                )
                            }
                        }
                    }
                }
            }

            // Typography & Positioning Sliders
            item {
                StudioSectionCard(title = "Size & Position") {
                    LabeledSlider(
                        label = "Text Size",
                        valueText = "${settings.fontSizeSp.roundToInt()} sp",
                        value = settings.fontSizeSp,
                        valueRange = 14f..26f,
                        onValueChange = { viewModel.updateFontSize(it) },
                    )
                    LabeledSlider(
                        label = "Backdrop Opacity",
                        valueText = "${(settings.backdropOpacity * 100).roundToInt()}%",
                        value = settings.backdropOpacity,
                        valueRange = 0.15f..0.98f,
                        onValueChange = { viewModel.updateBackdropOpacity(it) },
                    )
                    LabeledSlider(
                        label = "Overlay Height from Bottom",
                        valueText = "${(settings.bottomOffsetPercent * 100).roundToInt()}%",
                        value = settings.bottomOffsetPercent,
                        valueRange = 0.04f..0.34f,
                        onValueChange = { viewModel.updateBottomOffset(it) },
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column {
                            Text(
                                text = "Text Drop Shadow",
                                style = MaterialTheme.typography.titleSmall,
                            )
                            Text(
                                text = "Boosts contrast over bright scenes",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = settings.showTextShadow,
                            onCheckedChange = { viewModel.updateShowTextShadow(it) },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = MaterialTheme.colorScheme.onPrimary,
                                checkedTrackColor = MaterialTheme.colorScheme.primary,
                            ),
                        )
                    }
                }
            }

            // Hardcoded Subtitle Vision Scanner Calibration Card
            item {
                val bottomEdge = settings.scanBandBottomPercent
                StudioSectionCard(title = "Hardcoded Subtitle Scan Zone") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Drag the 4 handles on the preview or fine-tune each edge below.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(
                            onClick = { viewModel.resetScanZone() },
                            modifier = Modifier.testTag("reset_scan_zone_button"),
                        ) {
                            Text("Reset")
                        }
                    }
                    LabeledSlider(
                        label = "Top Edge",
                        valueText = "${(settings.scanBandTopPercent * 100).roundToInt()}%",
                        value = settings.scanBandTopPercent,
                        valueRange = 0f..(1f - ScanZoneBounds.MIN_HEIGHT),
                        onValueChange = { nextTop ->
                            viewModel.updateScanZone(
                                topPercent = nextTop,
                                bottomPercent = maxOf(bottomEdge, nextTop + ScanZoneBounds.MIN_HEIGHT),
                                leftPercent = settings.scanBandLeftPercent,
                                rightPercent = settings.scanBandRightPercent,
                            )
                        },
                        sliderModifier = Modifier.testTag("scan_slider_top"),
                    )
                    LabeledSlider(
                        label = "Bottom Edge",
                        valueText = "${(bottomEdge * 100).roundToInt()}%",
                        value = bottomEdge,
                        valueRange = ScanZoneBounds.MIN_HEIGHT..1f,
                        onValueChange = { nextBottom ->
                            viewModel.updateScanZone(
                                topPercent = minOf(settings.scanBandTopPercent, nextBottom - ScanZoneBounds.MIN_HEIGHT),
                                bottomPercent = nextBottom,
                                leftPercent = settings.scanBandLeftPercent,
                                rightPercent = settings.scanBandRightPercent,
                            )
                        },
                        sliderModifier = Modifier.testTag("scan_slider_bottom"),
                    )
                    LabeledSlider(
                        label = "Left Edge",
                        valueText = "${(settings.scanBandLeftPercent * 100).roundToInt()}%",
                        value = settings.scanBandLeftPercent,
                        valueRange = 0f..(1f - ScanZoneBounds.MIN_WIDTH),
                        onValueChange = { nextLeft ->
                            viewModel.updateScanZone(
                                topPercent = settings.scanBandTopPercent,
                                bottomPercent = bottomEdge,
                                leftPercent = nextLeft,
                                rightPercent = maxOf(settings.scanBandRightPercent, nextLeft + ScanZoneBounds.MIN_WIDTH),
                            )
                        },
                        sliderModifier = Modifier.testTag("scan_slider_left"),
                    )
                    LabeledSlider(
                        label = "Right Edge",
                        valueText = "${(settings.scanBandRightPercent * 100).roundToInt()}%",
                        value = settings.scanBandRightPercent,
                        valueRange = ScanZoneBounds.MIN_WIDTH..1f,
                        onValueChange = { nextRight ->
                            viewModel.updateScanZone(
                                topPercent = settings.scanBandTopPercent,
                                bottomPercent = bottomEdge,
                                leftPercent = minOf(settings.scanBandLeftPercent, nextRight - ScanZoneBounds.MIN_WIDTH),
                                rightPercent = nextRight,
                            )
                        },
                        sliderModifier = Modifier.testTag("scan_slider_right"),
                    )
                    LabeledSlider(
                        label = "Auto-Scan Interval",
                        valueText = "${"%.2f".format(settings.scanIntervalMs / 1000f)}s",
                        value = settings.scanIntervalMs.toFloat(),
                        valueRange = 250f..3500f,
                        onValueChange = { viewModel.updateScanInterval(it.roundToInt().toLong()) },
                    )
                }
            }

            item { Spacer(modifier = Modifier.height(12.dp)) }
        }
    }
}

@Composable
private fun StudioSectionCard(
    title: String,
    content: @Composable () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
            content()
        }
    }
}

@Composable
private fun LabeledSlider(
    label: String,
    valueText: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
    sliderModifier: Modifier = Modifier,
) {
    Column {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = valueText,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        Slider(
            value = if (value.isFinite()) value.coerceIn(valueRange.start, valueRange.endInclusive) else valueRange.start,
            onValueChange = onValueChange,
            valueRange = valueRange,
            colors = SliderDefaults.colors(
                thumbColor = MaterialTheme.colorScheme.primary,
                activeTrackColor = MaterialTheme.colorScheme.primary,
                inactiveTrackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
            ),
            modifier = sliderModifier,
        )
    }
}
