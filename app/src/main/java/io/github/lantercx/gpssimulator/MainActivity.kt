package io.github.lantercx.gpssimulator

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Map
import androidx.compose.material.icons.rounded.Route
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.lantercx.gpssimulator.ui.AboutLimitsScreen
import io.github.lantercx.gpssimulator.ui.AppDestination
import io.github.lantercx.gpssimulator.ui.AppNavigator
import io.github.lantercx.gpssimulator.ui.MainViewModel
import io.github.lantercx.gpssimulator.ui.MapHomeScreen
import io.github.lantercx.gpssimulator.ui.ModuleHelpScreen
import io.github.lantercx.gpssimulator.ui.RootTab
import io.github.lantercx.gpssimulator.ui.SelfCheckScreen
import io.github.lantercx.gpssimulator.ui.SettingsScreen
import io.github.lantercx.gpssimulator.ui.TrackDetailScreen
import io.github.lantercx.gpssimulator.ui.TrackEditorScreen
import io.github.lantercx.gpssimulator.ui.TrackListScreen
import io.github.lantercx.gpssimulator.ui.theme.GpsSimulatorTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            GpsSimulatorTheme {
                GpsSimulatorRoot()
            }
        }
    }
}

@Composable
private fun GpsSimulatorRoot(viewModel: MainViewModel = viewModel()) {
    val navigator = remember { AppNavigator(RootTab.MAP) }
    var currentDest by remember { mutableStateOf<AppDestination>(navigator.current) }
    val snackbarHostState = remember { SnackbarHostState() }
    val toastMsg by viewModel.toastMessage.collectAsState()

    BackHandler(enabled = navigator.canNavigateBack) {
        navigator.navigateBack()?.let { currentDest = it }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { }

    LaunchedEffect(Unit) {
        val perms = buildList {
            add(Manifest.permission.ACCESS_FINE_LOCATION)
            add(Manifest.permission.ACCESS_COARSE_LOCATION)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        permissionLauncher.launch(perms.toTypedArray())
    }

    LaunchedEffect(toastMsg) {
        val msg = toastMsg
        if (!msg.isNullOrBlank()) {
            snackbarHostState.showSnackbar(msg)
            viewModel.clearToast()
        }
    }

    val isRoot = currentDest is AppDestination.Root
    val currentTab = (currentDest as? AppDestination.Root)?.tab

    Box(modifier = Modifier.fillMaxSize()) {
        Scaffold(
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            containerColor = MaterialTheme.colorScheme.background,
            bottomBar = {
                if (isRoot) {
                    NavigationBar(
                        containerColor = MaterialTheme.colorScheme.surface,
                        tonalElevation = 3.dp
                    ) {
                        NavigationBarItem(
                            selected = currentTab == RootTab.MAP,
                            onClick = { currentDest = navigator.selectRootTab(RootTab.MAP) },
                            icon = { Icon(Icons.Rounded.Map, contentDescription = "地图") },
                            label = { Text("地图") }
                        )
                        NavigationBarItem(
                            selected = currentTab == RootTab.TRACKS,
                            onClick = { currentDest = navigator.selectRootTab(RootTab.TRACKS) },
                            icon = { Icon(Icons.Rounded.Route, contentDescription = "轨迹") },
                            label = { Text("轨迹") }
                        )
                    }
                }
            }
        ) { innerPadding ->
            val contentModifier = Modifier.padding(innerPadding)
            when (val dest = currentDest) {
                is AppDestination.Root -> when (dest.tab) {
                    RootTab.MAP -> MapHomeScreen(
                        viewModel = viewModel,
                        onOpenSettings = { currentDest = navigator.navigateTo(AppDestination.Settings) },
                        onOpenTrackDetail = { id -> currentDest = navigator.navigateTo(AppDestination.TrackDetail(id)) },
                        modifier = contentModifier
                    )

                    RootTab.TRACKS -> TrackListScreen(
                        viewModel = viewModel,
                        onCreateTrack = { currentDest = navigator.navigateTo(AppDestination.TrackEditor(null)) },
                        onEditTrack = { id -> currentDest = navigator.navigateTo(AppDestination.TrackEditor(id)) },
                        onOpenTrackDetail = { id -> currentDest = navigator.navigateTo(AppDestination.TrackDetail(id)) },
                        onOpenSettings = { currentDest = navigator.navigateTo(AppDestination.Settings) },
                        modifier = contentModifier
                    )
                }

                is AppDestination.TrackDetail -> TrackDetailScreen(
                    trackId = dest.trackId,
                    viewModel = viewModel,
                    onEditTrack = { id -> currentDest = navigator.navigateTo(AppDestination.TrackEditor(id)) },
                    onBack = { navigator.navigateBack()?.let { currentDest = it } },
                    modifier = contentModifier
                )

                is AppDestination.TrackEditor -> TrackEditorScreen(
                    editingTrackId = dest.trackId,
                    viewModel = viewModel,
                    onBack = { navigator.navigateBack()?.let { currentDest = it } },
                    onSaved = { savedId ->
                        currentDest = navigator.replaceTop(AppDestination.TrackDetail(savedId))
                    },
                    modifier = contentModifier
                )

                AppDestination.Settings -> SettingsScreen(
                    viewModel = viewModel,
                    onBack = { navigator.navigateBack()?.let { currentDest = it } },
                    onOpenSelfCheck = { currentDest = navigator.navigateTo(AppDestination.SelfCheck) },
                    onOpenModuleHelp = { currentDest = navigator.navigateTo(AppDestination.ModuleHelp) },
                    onOpenAboutLimits = { currentDest = navigator.navigateTo(AppDestination.AboutLimits) },
                    modifier = contentModifier
                )

                AppDestination.SelfCheck -> SelfCheckScreen(
                    viewModel = viewModel,
                    onBack = { navigator.navigateBack()?.let { currentDest = it } },
                    modifier = contentModifier
                )

                AppDestination.ModuleHelp -> ModuleHelpScreen(
                    viewModel = viewModel,
                    onBack = { navigator.navigateBack()?.let { currentDest = it } },
                    modifier = contentModifier
                )

                AppDestination.AboutLimits -> AboutLimitsScreen(
                    onBack = { navigator.navigateBack()?.let { currentDest = it } },
                    modifier = contentModifier
                )
            }
        }

        // Top-positioned non-blocking Snackbar so it NEVER obscures bottom sheet primary buttons or nav bar
        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(top = 68.dp, start = 16.dp, end = 16.dp)
        )
    }
}
