package com.example.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Subtitles
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.ui.components.ApiKeysSheet
import com.example.ui.components.LanguageDownloadsSheet
import com.example.ui.components.LanguageSelectionSheet
import com.example.ui.components.VideoFrameCaptureController
import com.example.ui.screens.FullscreenVideoPlayerOverlay
import com.example.ui.screens.HistoryScreen
import com.example.ui.screens.LiveTranslatorScreen
import com.example.ui.screens.OpenSourceScreen
import com.example.ui.screens.StyleStudioScreen
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

enum class SubGlassTab(
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTag: String,
) {
    LIVE("Live", Icons.Rounded.Subtitles, Icons.Outlined.Subtitles, "nav_live"),
    STUDIO("Style", Icons.Rounded.Tune, Icons.Outlined.Tune, "nav_studio"),
    HISTORY("Log", Icons.Rounded.History, Icons.Outlined.History, "nav_history"),
    SOURCE("Code", Icons.Rounded.Code, Icons.Outlined.Code, "nav_source"),
}

@Composable
fun SubGlassApp(
    viewModel: SubGlassViewModel = viewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val historyRecords by viewModel.historyRecords.collectAsStateWithLifecycle()
    var currentTab by remember { mutableStateOf(SubGlassTab.LIVE) }
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val captureController = remember { VideoFrameCaptureController() }

    // Release MediaPlayer whenever local video is cleared or the app leaves composition.
    LaunchedEffect(uiState.localVideoUri) {
        if (uiState.localVideoUri == null) {
            captureController.releasePlayer()
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            captureController.releasePlayer()
        }
    }

    LaunchedEffect(Unit) {
        viewModel.snackbarMessage.collectLatest { message ->
            snackbarHostState.showSnackbar(message)
        }
    }

    // Back exits fullscreen first, otherwise returns from secondary tabs to Live.
    BackHandler(enabled = uiState.isFullscreen) {
        viewModel.exitFullscreen()
    }
    BackHandler(enabled = !uiState.isFullscreen && currentTab != SubGlassTab.LIVE) {
        currentTab = SubGlassTab.LIVE
    }

    Box(modifier = Modifier.fillMaxSize()) {
        if (uiState.isFullscreen) {
            FullscreenVideoPlayerOverlay(
                uiState = uiState,
                viewModel = viewModel,
                captureController = captureController,
                onExitFullscreen = { viewModel.exitFullscreen() },
            )
            SnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 56.dp),
            )
        } else {
            BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                val useRail = maxWidth >= 840.dp

                Scaffold(
                    containerColor = MaterialTheme.colorScheme.background,
                    contentWindowInsets = WindowInsets.safeDrawing,
                    snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
                    bottomBar = {
                        if (!useRail) {
                            NavigationBar(
                                containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                                tonalElevation = 2.dp,
                                windowInsets = WindowInsets.navigationBars,
                            ) {
                                SubGlassTab.entries.forEach { tab ->
                                    val selected = currentTab == tab
                                    NavigationBarItem(
                                        selected = selected,
                                        onClick = { currentTab = tab },
                                        icon = {
                                            Icon(
                                                imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                                contentDescription = tab.label,
                                            )
                                        },
                                        label = { Text(tab.label) },
                                        colors = NavigationBarItemDefaults.colors(
                                            selectedIconColor = MaterialTheme.colorScheme.primary,
                                            selectedTextColor = MaterialTheme.colorScheme.primary,
                                            indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                                            unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                            unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                        ),
                                        modifier = Modifier.testTag(tab.testTag),
                                    )
                                }
                            }
                        }
                    },
                ) { innerPadding ->
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding),
                    ) {
                        if (useRail) {
                            NavigationRail(
                                containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                                modifier = Modifier
                                    .fillMaxHeight()
                                    .windowInsetsPadding(WindowInsets.navigationBars),
                            ) {
                                SubGlassTab.entries.forEach { tab ->
                                    val selected = currentTab == tab
                                    NavigationRailItem(
                                        selected = selected,
                                        onClick = { currentTab = tab },
                                        icon = {
                                            Icon(
                                                imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                                contentDescription = tab.label,
                                            )
                                        },
                                        label = { Text(tab.label) },
                                        colors = NavigationRailItemDefaults.colors(
                                            selectedIconColor = MaterialTheme.colorScheme.primary,
                                            selectedTextColor = MaterialTheme.colorScheme.primary,
                                            indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                                            unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                            unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                        ),
                                        modifier = Modifier.testTag(tab.testTag),
                                    )
                                }
                            }
                        }

                        Box(modifier = Modifier.weight(1f)) {
                            Crossfade(
                                targetState = currentTab,
                                label = "tab_crossfade",
                            ) { tab ->
                                when (tab) {
                                    SubGlassTab.LIVE -> LiveTranslatorScreen(
                                        uiState = uiState,
                                        viewModel = viewModel,
                                        captureController = captureController,
                                    )
                                    SubGlassTab.STUDIO -> StyleStudioScreen(
                                        uiState = uiState,
                                        viewModel = viewModel,
                                    )
                                    SubGlassTab.HISTORY -> HistoryScreen(
                                        uiState = uiState,
                                        records = historyRecords,
                                        viewModel = viewModel,
                                        onShowToast = { msg ->
                                            scope.launch { snackbarHostState.showSnackbar(msg) }
                                        },
                                    )
                                    SubGlassTab.SOURCE -> OpenSourceScreen(
                                        onShowToast = { msg ->
                                            scope.launch { snackbarHostState.showSnackbar(msg) }
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (uiState.isLanguageSheetOpen) {
        LanguageSelectionSheet(
            settings = uiState.settings,
            initialTarget = uiState.languagePickerTarget,
            onSelectTarget = { viewModel.selectTargetLanguage(it) },
            onSelectSource = { viewModel.selectSourceLanguage(it) },
            onSelectTone = { viewModel.selectTranslationTone(it) },
            onDismiss = { viewModel.closeLanguageMenu() },
        )
    }

    if (uiState.isApiKeysOpen) {
        val savedKeys by viewModel.savedApiKeys.collectAsStateWithLifecycle()
        ApiKeysSheet(
            savedKeys = savedKeys,
            check = uiState.apiKeyCheck,
            onSave = { engine, key -> viewModel.saveApiKey(engine, key) },
            onRemove = { viewModel.removeApiKey(it) },
            onDismiss = { viewModel.closeApiKeys() },
        )
    }

    if (uiState.isLanguageDownloadsOpen) {
        val packStatuses by viewModel.languagePackStatuses.collectAsStateWithLifecycle()
        LanguageDownloadsSheet(
            statuses = packStatuses,
            onDownload = { viewModel.downloadLanguage(it) },
            onDownloadAll = { viewModel.downloadAllLanguages() },
            onStopDownloadAll = { viewModel.stopDownloadingLanguages() },
            onDelete = { viewModel.deleteLanguage(it) },
            onDismiss = { viewModel.closeLanguageDownloads() },
        )
    }
}
