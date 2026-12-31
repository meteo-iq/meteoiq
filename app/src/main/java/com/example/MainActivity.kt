package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CenterFocusStrong
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Map
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Straighten
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.ui.CalibrationScreen
import com.example.ui.HistoryScreen
import com.example.ui.MapScreen
import com.example.ui.NajmRoute
import com.example.ui.NajmViewModel
import com.example.ui.ObserveScreen
import com.example.ui.ResultScreen
import com.example.ui.SettingsScreen
import com.example.ui.theme.NajmTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            NajmApp()
        }
    }
}

@Composable
fun NajmApp(vm: NajmViewModel = viewModel()) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    val observeState by vm.observeState.collectAsStateWithLifecycle()
    val gravityState by vm.gravityState.collectAsStateWithLifecycle()
    val calibrations by vm.calibrations.collectAsStateWithLifecycle()
    val history by vm.history.collectAsStateWithLifecycle()
    val latestResult by vm.latestResult.collectAsStateWithLifecycle()
    val mapData by vm.mapData.collectAsStateWithLifecycle()
    val calState by vm.calibrationState.collectAsStateWithLifecycle()
    val testModeBusy by vm.testModeBusy.collectAsStateWithLifecycle()
    val testModeMsg by vm.testModeMessage.collectAsStateWithLifecycle()

    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route ?: NajmRoute.OBSERVE.route

    val activeCalibration = calibrations.firstOrNull { it.lensId == observeState.selectedLens?.cameraId }

    NajmTheme(
        themeMode = settings.themeMode,
        redNightVision = settings.redNightVision
    ) {
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = MaterialTheme.colorScheme.background,
            contentWindowInsets = WindowInsets.statusBars,
            bottomBar = {
                NavigationBar(
                    containerColor = MaterialTheme.colorScheme.surface,
                    tonalElevation = 0.dp
                ) {
                    val items = listOf(
                        NajmRoute.OBSERVE to Icons.Outlined.CenterFocusStrong,
                        NajmRoute.RESULT to Icons.Outlined.Explore,
                        NajmRoute.MAP to Icons.Outlined.Map,
                        NajmRoute.CALIBRATION to Icons.Outlined.Straighten,
                        NajmRoute.HISTORY to Icons.Outlined.History,
                        NajmRoute.SETTINGS to Icons.Outlined.Settings
                    )
                    items.forEach { (dest, icon) ->
                        val selected = currentRoute == dest.route
                        NavigationBarItem(
                            selected = selected,
                            onClick = {
                                if (currentRoute != dest.route) {
                                    navController.navigate(dest.route) {
                                        popUpTo(NajmRoute.OBSERVE.route) { saveState = true }
                                        launchSingleTop = true
                                        restoreState = true
                                    }
                                }
                            },
                            icon = { Icon(icon, contentDescription = dest.labelArabic) },
                            label = {
                                Text(
                                    text = dest.labelArabic,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography.labelSmall
                                )
                            },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = MaterialTheme.colorScheme.primary,
                                selectedTextColor = MaterialTheme.colorScheme.primary,
                                indicatorColor = MaterialTheme.colorScheme.surfaceVariant,
                                unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                            ),
                            modifier = Modifier.testTag("nav_${dest.route}")
                        )
                    }
                }
            }
        ) { innerPadding ->
            NavHost(
                navController = navController,
                startDestination = NajmRoute.OBSERVE.route,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                composable(NajmRoute.OBSERVE.route) {
                    ObserveScreen(
                        observeState = observeState,
                        gravityState = gravityState,
                        settings = settings,
                        activeCalibration = activeCalibration,
                        testModeBusy = testModeBusy,
                        testModeMessage = testModeMsg,
                        onAttachPreview = vm::attachCameraPreview,
                        onDetachPreview = vm::detachCameraPreview,
                        onStartSensors = vm::startSensors,
                        onStopSensors = vm::stopSensors,
                        onSelectLens = vm::selectLens,
                        onUpdateExposure = vm::updateExposure,
                        onSetGuidedShots = vm::setGuidedShotCount,
                        onShutterClick = {
                            vm.triggerObservationCapture {
                                navController.navigate(NajmRoute.RESULT.route) {
                                    launchSingleTop = true
                                }
                            }
                        },
                        onCancelCapture = vm::cancelCapture,
                        onFinishEarly = {
                            vm.finishSessionEarly {
                                navController.navigate(NajmRoute.RESULT.route) {
                                    launchSingleTop = true
                                }
                            }
                        },
                        onResetSession = vm::resetSession,
                        onVerifyClock = vm::verifyClock,
                        onSolveTestImage = { uri, utc, gx, gy, gz, orient, front ->
                            vm.solveImportedTestImage(uri, utc, gx, gy, gz, orient, front) {
                                navController.navigate(NajmRoute.RESULT.route) {
                                    launchSingleTop = true
                                }
                            }
                        }
                    )
                }

                composable(NajmRoute.RESULT.route) {
                    ResultScreen(
                        result = latestResult,
                        onOpenMap = {
                            navController.navigate(NajmRoute.MAP.route) { launchSingleTop = true }
                        },
                        onGoToObserve = {
                            navController.navigate(NajmRoute.OBSERVE.route) { launchSingleTop = true }
                        }
                    )
                }

                composable(NajmRoute.MAP.route) {
                    MapScreen(
                        mapData = mapData,
                        latestResult = latestResult,
                        calibrationState = calState,
                        onMapPickedForCalibration = { lat, lon ->
                            vm.onMapPickedForCalibration(lat, lon)
                            navController.navigate(NajmRoute.CALIBRATION.route) { launchSingleTop = true }
                        },
                        onCancelCalibrationPick = {
                            vm.setPickingCalibrationOnMap(false)
                            navController.navigate(NajmRoute.CALIBRATION.route) { launchSingleTop = true }
                        }
                    )
                }

                composable(NajmRoute.CALIBRATION.route) {
                    CalibrationScreen(
                        calibrationState = calState,
                        selectedLens = observeState.selectedLens,
                        savedCalibrations = calibrations,
                        gravityState = gravityState,
                        onAttachPreview = vm::attachCameraPreview,
                        onDetachPreview = vm::detachCameraPreview,
                        onUpdateCoords = vm::updateCalibrationCoords,
                        onPickOnMap = {
                            vm.setPickingCalibrationOnMap(true)
                            navController.navigate(NajmRoute.MAP.route) { launchSingleTop = true }
                        },
                        onCaptureShot = vm::captureCalibrationShot,
                        onSaveCalibration = vm::saveCalibrationForCurrentLens,
                        onClearShots = vm::clearCalibrationShots,
                        onDeleteCalibration = vm::deleteSavedCalibration
                    )
                }

                composable(NajmRoute.HISTORY.route) {
                    HistoryScreen(
                        history = history,
                        onSelectObservation = { item ->
                            vm.loadHistoryAsResult(item)
                            navController.navigate(NajmRoute.RESULT.route) { launchSingleTop = true }
                        },
                        onDeleteObservation = vm::deleteHistoryItem,
                        onClearAll = vm::clearAllHistory
                    )
                }

                composable(NajmRoute.SETTINGS.route) {
                    SettingsScreen(
                        settings = settings,
                        starCount = observeState.catalogStarCount,
                        quadCount = observeState.catalogQuadCount,
                        onSetThemeMode = vm::setThemeMode,
                        onSetRedNightVision = vm::setRedNightVision,
                        onVerifyClock = vm::verifyClock
                    )
                }
            }
        }
    }
}
