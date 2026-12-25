package com.example

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import android.view.WindowManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.ui.draw.scale
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.LibraryMusic
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import com.example.data.model.RecordingStatus
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.data.local.RecordingEntity
import com.example.data.model.AppThemeMode
import com.example.ui.components.ConvertFormatDialog
import com.example.ui.components.MiniPlayerBar
import com.example.ui.components.SplitRecordingDialog
import com.example.ui.components.TrimRecordingDialog
import com.example.ui.enhance.EnhanceAudioScreen
import com.example.ui.enhance.EnhanceAudioViewModel
import com.example.ui.library.FullPlayerOverlay
import com.example.ui.library.LibraryScreen
import com.example.ui.library.LibraryViewModel
import com.example.ui.settings.SettingsScreen
import com.example.ui.settings.SettingsViewModel
import com.example.ui.studio.StudioScreen
import com.example.ui.studio.StudioViewModel
import com.example.ui.theme.StudioRecordTheme
import kotlinx.coroutines.launch

private enum class AppTab(
    val route: String,
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector
) {
    STUDIO("studio", "Studio", Icons.Rounded.Mic, Icons.Outlined.Mic),
    LIBRARY("library", "Library", Icons.Rounded.LibraryMusic, Icons.Outlined.LibraryMusic),
    SETTINGS("settings", "Settings", Icons.Rounded.Settings, Icons.Outlined.Settings)
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val container = (application as StudioRecordApp).container
        setContent {
            StudioRecordRoot(container = container)
        }
    }
}

@Composable
private fun StudioRecordRoot(container: AppContainer) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    val studioViewModel: StudioViewModel = viewModel(
        factory = StudioViewModel.Factory(
            recorderEngine = container.recorderEngine,
            preferencesRepository = container.preferencesRepository,
            recordingRepository = container.recordingRepository,
            capabilities = container.deviceCapabilities
        )
    )
    val libraryViewModel: LibraryViewModel = viewModel(
        factory = LibraryViewModel.Factory(
            repository = container.recordingRepository,
            playerEngine = container.playerEngine,
            capabilities = container.deviceCapabilities,
            preferencesRepository = container.preferencesRepository
        )
    )
    val settingsViewModel: SettingsViewModel = viewModel(
        factory = SettingsViewModel.Factory(
            preferencesRepository = container.preferencesRepository,
            recordingRepository = container.recordingRepository,
            recorderEngine = container.recorderEngine,
            capabilities = container.deviceCapabilities
        )
    )

    val preferences by settingsViewModel.preferences.collectAsStateWithLifecycle()
    val sessionState by studioViewModel.sessionState.collectAsStateWithLifecycle()
    val playbackState by libraryViewModel.playbackState.collectAsStateWithLifecycle()
    val libraryState by libraryViewModel.uiState.collectAsStateWithLifecycle()

    val shouldKeepScreenOn = preferences.preventScreenSleep &&
        (sessionState.status == RecordingStatus.RECORDING || sessionState.status == RecordingStatus.PAUSED)
    DisposableEffect(shouldKeepScreenOn) {
        val window = (context as? ComponentActivity)?.window
        if (shouldKeepScreenOn) {
            window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        onDispose {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    var currentTab by remember { mutableStateOf(AppTab.STUDIO) }
    var hasMicPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED
        )
    }

    var playerTrimTarget by remember { mutableStateOf<RecordingEntity?>(null) }
    var playerSplitTarget by remember { mutableStateOf<RecordingEntity?>(null) }
    var playerConvertTarget by remember { mutableStateOf<RecordingEntity?>(null) }
    var enhanceTarget by remember { mutableStateOf<RecordingEntity?>(null) }

    val showMessage: (String) -> Unit = remember {
        { msg ->
            scope.launch {
                snackbarHostState.currentSnackbarData?.dismiss()
                snackbarHostState.showSnackbar(msg)
            }
        }
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { /* Recording works even if notifications are declined; FGS handles gracefully */ }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasMicPermission = granted
        if (granted) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val notifGranted = ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.POST_NOTIFICATIONS
                ) == PackageManager.PERMISSION_GRANTED
                if (!notifGranted) {
                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            }
        } else {
            showMessage("Microphone permission is required to record audio.")
        }
    }

    LaunchedEffect(playbackState.errorMessage) {
        val err = playbackState.errorMessage
        if (err != null) {
            showMessage(err)
            container.playerEngine.clearError()
        }
    }

    if (currentTab != AppTab.STUDIO && !libraryState.isFullPlayerVisible && enhanceTarget == null) {
        BackHandler { currentTab = AppTab.STUDIO }
    }
    if (libraryState.isFullPlayerVisible && enhanceTarget == null) {
        BackHandler { libraryViewModel.setFullPlayerVisible(false) }
    }

    StudioRecordTheme(darkTheme = preferences.themeMode == AppThemeMode.DARK) {
        Box(modifier = Modifier.fillMaxSize()) {
            Scaffold(
                snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
                containerColor = MaterialTheme.colorScheme.background,
                bottomBar = {
                    Column {
                        AnimatedVisibility(
                            visible = playbackState.recordingId != null,
                            enter = slideInVertically { it } + fadeIn(),
                            exit = slideOutVertically { it } + fadeOut()
                        ) {
                            MiniPlayerBar(
                                playbackState = playbackState,
                                onOpenFullPlayer = { libraryViewModel.setFullPlayerVisible(true) },
                                onTogglePlayPause = { container.playerEngine.togglePlayPause() },
                                onDismiss = { container.playerEngine.stopAndClear() }
                            )
                        }

                        NavigationBar(
                            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                            windowInsets = WindowInsets.navigationBars
                        ) {
                            AppTab.entries.forEach { tab ->
                                val selected = currentTab == tab
                                val iconScale by animateFloatAsState(
                                    targetValue = if (selected) 1.1f else 1.0f,
                                    animationSpec = spring(
                                        dampingRatio = Spring.DampingRatioMediumBouncy,
                                        stiffness = Spring.StiffnessMedium
                                    ),
                                    label = "nav_icon_scale"
                                )
                                NavigationBarItem(
                                    selected = selected,
                                    onClick = { currentTab = tab },
                                    icon = {
                                        Icon(
                                            imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                            contentDescription = tab.label,
                                            modifier = Modifier.scale(iconScale)
                                        )
                                    },
                                    label = {
                                        Text(
                                            text = tab.label,
                                            style = MaterialTheme.typography.labelLarge
                                        )
                                    },
                                    colors = NavigationBarItemDefaults.colors(
                                        selectedIconColor = MaterialTheme.colorScheme.secondary,
                                        selectedTextColor = MaterialTheme.colorScheme.secondary,
                                        indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                                        unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                        unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                                    ),
                                    modifier = Modifier.testTag("nav_${tab.route}")
                                )
                            }
                        }
                    }
                }
            ) { innerPadding ->
                when (currentTab) {
                    AppTab.STUDIO -> StudioScreen(
                        viewModel = studioViewModel,
                        hasMicPermission = hasMicPermission,
                        onRequestMicPermission = {
                            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                        },
                        onOpenLibrary = { currentTab = AppTab.LIBRARY },
                        onShowMessage = showMessage,
                        modifier = Modifier.padding(innerPadding)
                    )

                    AppTab.LIBRARY -> LibraryScreen(
                        viewModel = libraryViewModel,
                        onShowMessage = showMessage,
                        onEnhanceAudio = { rec ->
                            container.playerEngine.pause()
                            enhanceTarget = rec
                        },
                        modifier = Modifier.padding(innerPadding)
                    )

                    AppTab.SETTINGS -> SettingsScreen(
                        viewModel = settingsViewModel,
                        hasMicPermission = hasMicPermission,
                        onRequestMicPermission = {
                            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                        },
                        onShowMessage = showMessage,
                        modifier = Modifier.padding(innerPadding)
                    )
                }
            }

            // Full-Screen Audio Player Overlay
            AnimatedVisibility(
                visible = libraryState.isFullPlayerVisible && playbackState.recordingId != null,
                enter = slideInVertically { it } + fadeIn(),
                exit = slideOutVertically { it } + fadeOut()
            ) {
                FullPlayerOverlay(
                    playbackState = playbackState,
                    onClose = { libraryViewModel.setFullPlayerVisible(false) },
                    onTogglePlayPause = { container.playerEngine.togglePlayPause() },
                    onSeekTo = { ms -> container.playerEngine.seekTo(ms) },
                    onSeekRelative = { delta -> container.playerEngine.seekRelative(delta) },
                    onSelectSpeed = { speed -> container.playerEngine.setSpeed(speed) },
                    onToggleRepeat = { container.playerEngine.toggleRepeat() },
                    onVolumeChange = { vol -> container.playerEngine.setVolume(vol) },
                    onShare = {
                        libraryViewModel.findRecordingById(playbackState.recordingId)?.let { rec ->
                            val intent = libraryViewModel.buildShareIntent(rec)
                            if (intent != null) {
                                context.startActivity(Intent.createChooser(intent, "Share ${rec.title}"))
                            } else {
                                showMessage("Unable to share this recording.")
                            }
                        }
                    },
                    onEnhance = {
                        libraryViewModel.findRecordingById(playbackState.recordingId)?.let { rec ->
                            container.playerEngine.pause()
                            libraryViewModel.setFullPlayerVisible(false)
                            enhanceTarget = rec
                        }
                    },
                    onTrim = {
                        playerTrimTarget = libraryViewModel.findRecordingById(playbackState.recordingId)
                    },
                    onSplit = {
                        playerSplitTarget = libraryViewModel.findRecordingById(playbackState.recordingId)
                    },
                    onConvert = {
                        playerConvertTarget = libraryViewModel.findRecordingById(playbackState.recordingId)
                    }
                )
            }

            // Dedicated Offline AI Audio Enhancement Overlay
            val activeEnhanceTarget = enhanceTarget
            if (activeEnhanceTarget != null) {
                val enhanceVm: EnhanceAudioViewModel = viewModel(
                    key = "enhance_${activeEnhanceTarget.id}",
                    factory = EnhanceAudioViewModel.Factory(
                        recording = activeEnhanceTarget,
                        repository = container.recordingRepository,
                        preferencesRepository = container.preferencesRepository
                    )
                )
                EnhanceAudioScreen(
                    viewModel = enhanceVm,
                    onDismiss = { enhanceTarget = null },
                    onSaved = { saved ->
                        enhanceTarget = null
                        currentTab = AppTab.LIBRARY
                        showMessage("Saved enhanced copy \"${saved.title}\"")
                    }
                )
            }
        }

        playerTrimTarget?.let { target ->
            TrimRecordingDialog(
                recording = target,
                onDismiss = { playerTrimTarget = null },
                onConfirm = { start, end ->
                    libraryViewModel.trimRecording(target, start, end)
                    playerTrimTarget = null
                    libraryViewModel.setFullPlayerVisible(false)
                    currentTab = AppTab.LIBRARY
                }
            )
        }

        playerSplitTarget?.let { target ->
            SplitRecordingDialog(
                recording = target,
                onDismiss = { playerSplitTarget = null },
                onConfirm = { splitMs ->
                    libraryViewModel.splitRecording(target, splitMs)
                    playerSplitTarget = null
                    libraryViewModel.setFullPlayerVisible(false)
                    currentTab = AppTab.LIBRARY
                }
            )
        }

        playerConvertTarget?.let { target ->
            ConvertFormatDialog(
                recording = target,
                supportsMp3Encoder = container.deviceCapabilities.supportsMp3Encoder,
                onDismiss = { playerConvertTarget = null },
                onConfirm = { format ->
                    libraryViewModel.convertRecording(target, format)
                    playerConvertTarget = null
                    libraryViewModel.setFullPlayerVisible(false)
                    currentTab = AppTab.LIBRARY
                }
            )
        }
    }
}
