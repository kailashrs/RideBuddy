package com.spaceboy.ridebuddy

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.rememberNavBackStack
import com.spaceboy.ridebuddy.ble.shouldAutoConnectOnLaunch
import com.spaceboy.ridebuddy.core.companion.BikeAssociationState
import com.spaceboy.ridebuddy.core.diagnostics.diagnosticsReport
import com.spaceboy.ridebuddy.core.navigation.NavigationDestination
import com.spaceboy.ridebuddy.core.tft.StationaryTftPhase
import com.spaceboy.ridebuddy.core.tft.StationaryTftSafetyReason
import com.spaceboy.ridebuddy.core.tft.StationaryTftTestResult
import com.spaceboy.ridebuddy.data.AppSettings
import com.spaceboy.ridebuddy.data.db.Destination
import com.spaceboy.ridebuddy.data.toCsv
import com.spaceboy.ridebuddy.domain.BikeConnectionState
import com.spaceboy.ridebuddy.domain.ConnectionAttemptTrigger
import com.spaceboy.ridebuddy.service.BikeConnectionService
import com.spaceboy.ridebuddy.ui.AppRoute
import com.spaceboy.ridebuddy.ui.LiveTelemetryStreams
import com.spaceboy.ridebuddy.ui.MainScreen
import com.spaceboy.ridebuddy.ui.MainScreenActions
import com.spaceboy.ridebuddy.ui.MainScreenContent
import com.spaceboy.ridebuddy.ui.MainScreenState
import com.spaceboy.ridebuddy.ui.OnboardingScreen
import com.spaceboy.ridebuddy.ui.labelResource
import com.spaceboy.ridebuddy.ui.popRoute
import com.spaceboy.ridebuddy.ui.pushRoute
import com.spaceboy.ridebuddy.ui.screens.RideDetailScreen
import com.spaceboy.ridebuddy.ui.screens.TripDetailScreen
import com.spaceboy.ridebuddy.ui.selectTopLevel
import com.spaceboy.ridebuddy.ui.theme.Rs457Theme
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Hosts onboarding, the single-Activity Navigation 3 graph, permission launchers, and exports.
 * Turn-by-turn guidance runs in [NavigationActivity] because the Google Navigation SDK owns a
 * dedicated `NavigationView` task lifecycle.
 */
class MainActivity : ComponentActivity() {
    private var appNotificationPermissionGranted by mutableStateOf(false)
    private var nearbyDeviceAccessGranted by mutableStateOf(false)
    private var preciseLocationGranted by mutableStateOf(false)
    private var backgroundLocationGranted by mutableStateOf(false)
    private var pendingOpenNavigationSettings by mutableStateOf(false)
    private val viewModel: MainViewModel by viewModels {
        MainViewModel.factory(appContainer)
    }

    private val bikeConnectionActions = BikeConnectionActions(
        activity = this,
        onMessage = { viewModel.showMessage(it) },
        onPermissionResult = ::refreshRuntimePermissionState,
    )

    private val onboardingNearbyPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        refreshRuntimePermissionState()
        viewModel.showMessage(if (nearbyDeviceAccessGranted) "Bluetooth access ready" else "Allow Bluetooth to connect.")
    }

    private val onboardingLocationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        refreshRuntimePermissionState()
        if (preciseLocationGranted && viewModel.connectionState.value.hasActiveSession()) {
            BikeConnectionService.enableLocation(this)
        }
        viewModel.showMessage(
            if (preciseLocationGranted) "Precise location granted" else "Route recording needs precise location",
        )
    }

    private val contactsPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { }

    private val appNotificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        appNotificationPermissionGranted = granted
        viewModel.showMessage(if (granted) "Riding alerts enabled" else "Phone-side riding alerts remain disabled")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) handleShareIntent(intent)

        setContent {
            val uiState = viewModel.uiState.collectAsStateWithLifecycle().value
            val settings = viewModel.settings.collectAsStateWithLifecycle().value
            val settingsLoaded = viewModel.settingsLoaded.collectAsStateWithLifecycle().value
            val bikeAssociation = viewModel.bikeAssociation.collectAsStateWithLifecycle().value
            val backStack = rememberNavBackStack(AppRoute.Live)
            val pendingShare = uiState.pendingShare

            LaunchedEffect(pendingShare?.requestId) {
                if (pendingShare != null) backStack.selectTopLevel(TopLevelDestination.Live)
            }
            LaunchedEffect(pendingShare?.requestId, uiState.navigationKey.isLoading) {
                if (!uiState.navigationKey.isLoading) {
                    pendingShare?.let { share ->
                        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                            startShare(share.destination, share.requestId)
                        }
                    }
                }
            }
            LaunchedEffect(pendingOpenNavigationSettings, settings.onboardingComplete) {
                if (pendingOpenNavigationSettings && settings.onboardingComplete) {
                    pendingOpenNavigationSettings = false
                    backStack.selectTopLevel(TopLevelDestination.Settings)
                    backStack.pushRoute(AppRoute.NavigationSettings)
                }
            }
            val mapReady = when {
                uiState.navigationKey.isLoading -> null
                else -> uiState.navigationKey.isApplied
            }
            val mainScreenActions = remember(backStack) { createMainScreenActions(backStack) }
            LaunchedEffect(Unit) { maybeAutoConnect() }
            Rs457Theme(
                themeMode = settings.themeMode,
                dynamicColor = settings.dynamicColor,
                highContrast = settings.highContrast,
            ) {
                if (!settingsLoaded) {
                    Surface(Modifier.fillMaxSize()) {}
                } else if (!settings.onboardingComplete) {
                    OnboardingRoute(uiState = uiState, bikeAssociation = bikeAssociation)
                } else {
                    MainScreenRoute(
                        uiState = uiState,
                        settings = settings,
                        bikeAssociation = bikeAssociation,
                        backStack = backStack,
                        mapReady = mapReady,
                        actions = mainScreenActions,
                    )
                }
                uiState.tftTestConfirmation?.let { message ->
                    TftTestConfirmationDialog(
                        message = message,
                        onResolved = viewModel::resolveTftTestConfirmation,
                    )
                }
            }
        }
    }

    @Composable
    private fun OnboardingRoute(uiState: MainUiState, bikeAssociation: BikeAssociationState) {
        val connectionState = viewModel.connectionState.collectAsStateWithLifecycle().value
        val telemetryReceiving by remember(viewModel) {
            viewModel.telemetry.map { frame -> frame != null }.distinctUntilChanged()
        }.collectAsStateWithLifecycle(false)
        val authenticated by remember(viewModel) {
            viewModel.diagnostics.map { it.authenticated }.distinctUntilChanged()
        }.collectAsStateWithLifecycle(false)
        OnboardingScreen(
            connectionState = connectionState,
            bikeAssociated = bikeAssociation.bike != null,
            nearbyDeviceAccessGranted = nearbyDeviceAccessGranted,
            preciseLocationGranted = preciseLocationGranted,
            appNotificationPermissionGranted = appNotificationPermissionGranted,
            telemetryReceiving = telemetryReceiving,
            authenticated = authenticated,
            navigationConfigured = uiState.navigationKey.isConfigured,
            onRequestNearbyDeviceAccess = ::requestOnboardingNearbyDeviceAccess,
            onRequestPreciseLocation = { onboardingLocationPermissionLauncher.launch(LocationPermissions) },
            onAssociateBike = bikeConnectionActions::requestConnection,
            onRequestAppNotificationPermission = ::requestAppNotificationPermission,
            onSetUpNavigation = {
                viewModel.updateSettings { it.copy(onboardingComplete = true) }
                pendingOpenNavigationSettings = true
            },
            onComplete = { viewModel.updateSettings { it.copy(onboardingComplete = true) } },
        )
    }

    @Composable
    private fun MainScreenRoute(
        uiState: MainUiState,
        settings: AppSettings,
        bikeAssociation: BikeAssociationState,
        backStack: MutableList<NavKey>,
        mapReady: Boolean?,
        actions: MainScreenActions,
    ) {
        val rides = viewModel.rides.collectAsStateWithLifecycle().value
        val trips = viewModel.trips.collectAsStateWithLifecycle().value
        val live = remember(viewModel) {
            LiveTelemetryStreams(
                telemetry = viewModel.telemetry,
                diagnostics = viewModel.diagnostics,
                activeRide = viewModel.activeRide,
                rideSamples = viewModel.liveRideSamples,
                rideMetrics = viewModel.liveRideMetrics,
                accelerationG = viewModel.accelerationG,
            )
        }
        val state = MainScreenState(
            uiState = uiState,
            connectionState = viewModel.connectionState.collectAsStateWithLifecycle().value,
            identity = viewModel.identity.collectAsStateWithLifecycle().value,
            bleCapture = viewModel.bleCapture.collectAsStateWithLifecycle().value,
            live = live,
            rides = rides,
            trips = trips,
            insights = viewModel.insights.collectAsStateWithLifecycle().value,
            insightPeriod = viewModel.selectedInsightPeriod.collectAsStateWithLifecycle().value,
            guidance = viewModel.guidance.collectAsStateWithLifecycle().value,
            destinations = viewModel.destinations.collectAsStateWithLifecycle().value,
            settings = settings,
            bikeAssociation = bikeAssociation,
            backgroundLocationGranted = backgroundLocationGranted,
        )
        MainScreen(
            uiState = uiState,
            actions = actions,
            backStack = backStack,
            rideDetailEntry = { rideId, onBack ->
                RideDetailScreen(
                    rideId = rideId,
                    rideRepository = viewModel.rideRepository,
                    rideRecorder = viewModel.rideRecorder,
                    settingsFlow = viewModel.settings,
                    mapReady = mapReady,
                    onBack = onBack,
                )
            },
            tripDetailEntry = { tripId, onRideSelected, onBack ->
                TripDetailScreen(
                    tripId = tripId,
                    trips = trips,
                    allRides = rides,
                    units = settings.distanceUnits,
                    mapReady = mapReady,
                    rideRepository = viewModel.rideRepository,
                    tripRepository = viewModel.tripRepository,
                    onRideSelected = { onRideSelected(it.id) },
                    onBack = onBack,
                )
            },
        ) { route, modifier ->
            MainScreenContent(route, modifier, state, actions)
        }
    }

    private fun createMainScreenActions(backStack: MutableList<NavKey>) = MainScreenActions(
        onOpenNavigationSettings = { backStack.pushRoute(AppRoute.NavigationSettings) },
        onOpenDiagnostics = { backStack.pushRoute(AppRoute.Diagnostics) },
        onSaveNavigationApiKey = viewModel::saveNavigationApiKey,
        onRemoveNavigationApiKey = viewModel::removeNavigationApiKey,
        onTestNavigationApiKey = viewModel::testNavigationApiKey,
        onDisconnectBike = { BikeConnectionService.disconnect(this) },
        onEndRide = { BikeConnectionService.endRide(this) },
        onNavigateTo = { destination -> navigateTo(destination, backStack) },
        onOpenGoogleMaps = ::openGoogleMaps,
        onRenameDestination = viewModel::renameDestination,
        onDeleteDestination = viewModel::deleteDestination,
        onClearRecentDestinations = viewModel::clearRecentDestinations,
        onRetryShare = viewModel::retryFailedShare,
        onOpenActiveNavigation = ::openActiveNavigation,
        onStopNavigation = ::stopNavigation,
        onCancelNavigationStart = viewModel::cancelPendingShare,
        onInsightPeriodSelected = viewModel::selectInsightPeriod,
        onClearRideHistory = viewModel::clearRideHistory,
        onExportRideHistory = ::exportRideHistory,
        onAssociateBike = bikeConnectionActions::requestConnection,
        onForgetBike = ::forgetBike,
        onRideSelected = { ride -> backStack.pushRoute(AppRoute.RideDetail(ride.id)) },
        onTripSelected = { trip -> backStack.pushRoute(AppRoute.TripDetail(trip.trip.id)) },
        onSaveTrip = viewModel::saveTrip,
        onUpdateSettings = viewModel::updateSettings,
        onCallerDisplayChanged = { enabled ->
            viewModel.updateSettings { it.copy(callerDisplay = enabled) }
            if (enabled && checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
                contactsPermissionLauncher.launch(Manifest.permission.READ_CONTACTS)
            }
        },
        onExportDiagnostics = ::exportDiagnostics,
        onExportBleCapture = ::exportBleCapture,
        onClearBleCapture = viewModel::clearBleCapture,
        onRunStationaryTest = ::runStationaryTest,
        onOpenAppPermissions = ::openAppPermissionSettings,
        onMessageShown = viewModel::clearTransientMessage,
    )

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleShareIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        refreshRuntimePermissionState()
        backgroundLocationGranted = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_BACKGROUND_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        val container = appContainer
        lifecycleScope.launch(Dispatchers.IO) {
            container.bikeCompanionManager.refresh()
        }
        if (preciseLocationGranted && viewModel.connectionState.value.hasActiveSession()) {
            BikeConnectionService.enableLocation(this)
        }
    }

    private fun refreshRuntimePermissionState() {
        nearbyDeviceAccessGranted = requiredNearbyDevicePermissions().all { permission ->
            ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED
        }
        preciseLocationGranted = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        appNotificationPermissionGranted =
            ContextCompat.checkSelfPermission(this, NotificationPermission) == PackageManager.PERMISSION_GRANTED
    }

    private fun requestOnboardingNearbyDeviceAccess() {
        onboardingNearbyPermissionLauncher.launch(requiredNearbyDevicePermissions())
    }

    private fun requestAppNotificationPermission() {
        appNotificationPermissionLauncher.launch(NotificationPermission)
    }

    private fun forgetBike() {
        BikeConnectionService.disconnect(this)
        appContainer.bikeCompanionManager.forget()
        viewModel.showMessage("Bike association removed")
    }

    private fun openAppPermissionSettings() {
        launchExternalActivity(
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:$packageName".toUri()),
            R.string.settings_unavailable,
        )
    }

    private fun launchExternalActivity(intent: Intent, failureMessageRes: Int) {
        runCatching { startActivity(intent) }
            .onFailure { viewModel.showMessage(getString(failureMessageRes)) }
    }

    private fun handleShareIntent(intent: Intent?) {
        if (intent?.action != Intent.ACTION_SEND || intent.type != "text/plain") return
        val destination = intent.getStringExtra(Intent.EXTRA_TEXT)?.trim().orEmpty()
        setIntent(Intent(this, MainActivity::class.java))
        if (destination.isEmpty()) return
        if (destination.length > MaxDestinationInputLength) {
            viewModel.showMessage(getString(R.string.destination_too_long))
            return
        }
        viewModel.queueShare(destination)
    }

    private fun requiredNearbyDevicePermissions(): Array<String> =
        arrayOf(Manifest.permission.BLUETOOTH_CONNECT)

    /**
     * Turns a share into a route preview. Structured cancellation via [LaunchedEffect] guarantees
     * that a newer share or cancel immediately aborts the in-flight OkHttp call.
     */
    private suspend fun startShare(rawDestination: String, requestId: Long) {
        viewModel.setNavigationStarting(requestId, true)
        try {
            navigationKeyProblem()?.let { problem ->
                if (!viewModel.uiState.value.navigationKey.isConfigured) {
                    pendingOpenNavigationSettings = true
                }
                viewModel.failShare(requestId, problem)
                return
            }
            val parsed = appContainer.destinationParser.parse(rawDestination.trim())
            parsed.fold(
                onSuccess = { place ->
                    openPreview(place, autoStartGuidance = viewModel.settings.value.autoStartSharedDestinations)
                    viewModel.completeShare(requestId)
                },
                onFailure = { error ->
                    viewModel.failShare(requestId, error.message ?: "Could not read that destination")
                },
            )
        } finally {
            viewModel.setNavigationStarting(requestId, false)
        }
    }

    private fun navigateTo(destination: Destination, backStack: MutableList<NavKey>) {
        navigationKeyProblem()?.let { problem ->
            if (!viewModel.uiState.value.navigationKey.isConfigured) {
                backStack.pushRoute(AppRoute.NavigationSettings)
            }
            viewModel.showMessage(problem)
            return
        }
        openPreview(
            NavigationDestination(destination.latitude, destination.longitude, destination.savedName ?: destination.placeName),
            autoStartGuidance = false,
        )
    }

    private fun navigationKeyProblem(): String? {
        val key = viewModel.uiState.value.navigationKey
        return when {
            key.isLoading -> "Navigation setup is still loading"
            !key.isConfigured -> "Add a Google Navigation key to start a route."
            else -> null
        }
    }

    private fun openPreview(place: NavigationDestination, autoStartGuidance: Boolean) {
        startActivity(NavigationActivity.intent(this, place, autoStartGuidance = autoStartGuidance))
    }

    private fun openGoogleMaps() {
        startActivity(Intent(Intent.ACTION_VIEW, "https://www.google.com/maps".toUri()))
    }

    private fun openActiveNavigation() {
        runCatching {
            startActivity(NavigationActivity.activeGuidanceIntent(this))
        }.onFailure {
            viewModel.showMessage(getString(R.string.navigation_map_unavailable))
        }
    }

    private fun stopNavigation() {
        viewModel.cancelPendingShare()
        appContainer.applicationScope.launch { appContainer.navigationController.stop() }
    }

    private fun exportDiagnostics() {
        val diagnostics = viewModel.diagnostics.value
        val report = diagnosticsReport(
            connectionState = viewModel.connectionState.value,
            diagnostics = diagnostics,
            identity = viewModel.identity.value,
            protectionPhaseLabel = getString(diagnostics.protectionPhase.labelResource()),
            protectionPathLabel = diagnostics.protectionPath?.let { getString(it.labelResource()) },
        )
        launchExternalActivity(
            Intent.createChooser(
                Intent(Intent.ACTION_SEND).setType("text/plain")
                    .putExtra(Intent.EXTRA_SUBJECT, "RideBuddy diagnostics")
                    .putExtra(Intent.EXTRA_TEXT, report),
                "Share diagnostics",
            ),
            R.string.diagnostics_share_unavailable,
        )
    }

    private fun exportBleCapture() {
        val report = appContainer.bleCaptureRecorder.exportText()
        launchExternalActivity(
            Intent.createChooser(
                Intent(Intent.ACTION_SEND).setType("text/plain")
                    .putExtra(Intent.EXTRA_SUBJECT, "RideBuddy BLE capture")
                    .putExtra(Intent.EXTRA_TEXT, report),
                "Share BLE capture",
            ),
            R.string.ble_capture_share_unavailable,
        )
    }

    private fun exportRideHistory() {
        val csv = viewModel.rides.value.toCsv()
        lifecycleScope.launch {
            val file = withContext(Dispatchers.IO) {
                runCatching {
                    val exportDir = File(cacheDir, "exports")
                    exportDir.mkdirs()
                    File(exportDir, "ride_history.csv").apply { writeText(csv) }
                }
            }.getOrNull()
            if (file == null) {
                viewModel.showMessage("Could not export ride history")
                return@launch
            }
            val uri = FileProvider.getUriForFile(this@MainActivity, "$packageName.fileprovider", file)
            launchExternalActivity(
                Intent.createChooser(
                    Intent(Intent.ACTION_SEND)
                        .setType("text/csv")
                        .putExtra(Intent.EXTRA_SUBJECT, "RideBuddy ride history")
                        .putExtra(Intent.EXTRA_STREAM, uri)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
                    "Export ride history",
                ),
                R.string.ride_history_share_unavailable,
            )
        }
    }

    private fun runStationaryTest() {
        val container = appContainer
        if (viewModel.connectionState.value !is BikeConnectionState.Connected || !viewModel.diagnostics.value.authenticated) {
            viewModel.showMessage("Connect to the bike before the display test.")
            return
        }
        lifecycleScope.launch {
            val faults = container.clusterDisplay.withExclusiveTestAccess {
                StationaryTftPhase.entries.mapNotNull { phase ->
                    if (!runStationaryPhase(phase)) phase else null
                }
            }
            viewModel.showMessage(
                if (faults.isEmpty()) {
                    "TFT display test completed"
                } else {
                    "Needs investigation: " + faults.joinToString { phase ->
                        when (phase) {
                            StationaryTftPhase.Navigation -> "navigation display"
                            StationaryTftPhase.Calls -> "caller display"
                        }
                    }
                },
            )
        }
    }

    private suspend fun runStationaryPhase(phase: StationaryTftPhase): Boolean {
        val container = appContainer
        when (val result = container.stationaryTftValidator.run(phase)) {
            is StationaryTftTestResult.Failed -> {
                viewModel.showMessage("TFT test stopped after ${result.completedWrites} acknowledged writes")
                return false
            }
            is StationaryTftTestResult.SafetyStopped -> {
                val reason = when (result.reason) {
                    StationaryTftSafetyReason.Disconnected -> "the bike disconnected"
                    StationaryTftSafetyReason.NotAuthenticated -> "the motorcycle companion link was not verified"
                    StationaryTftSafetyReason.TelemetryUnavailable -> "live telemetry was unavailable"
                    StationaryTftSafetyReason.TelemetryStale -> "live telemetry became stale"
                    StationaryTftSafetyReason.BikeMoving -> "the bike started moving"
                }
                viewModel.showMessage(
                    "TFT test stopped after ${result.completedWrites} acknowledged writes because $reason",
                )
                return false
            }
            is StationaryTftTestResult.Succeeded -> {
                val prompt = when (phase) {
                    StationaryTftPhase.Navigation ->
                        "While parked, did you see the maneuver, distance, test text, speed " +
                            "limit, and clear state on the TFT?"
                    StationaryTftPhase.Calls ->
                        "While parked, did you see TEST CALLER ring, answer, clear, then show " +
                            "again as an outgoing call? The number should read 9876543210 — " +
                            "if it shows +919876543 the cluster is being sent too many digits."
                }
                return viewModel.awaitTftTestConfirmation(
                    "The Bluetooth stack accepted ${result.acceptedWrites} test writes. $prompt",
                )
            }
        }
    }

    private suspend fun maybeAutoConnect() {
        appContainer.awaitStartupLoaded()
        val settings = appContainer.appSettings.settings.value
        if (!settings.onboardingComplete) return
        if (!nearbyDeviceAccessGranted) return
        val bike = appContainer.bikeCompanionManager.state.value.bike ?: return
        if (!shouldAutoConnectOnLaunch(viewModel.connectionState.value)) return
        if (!viewModel.consumeAutoConnectAttempt()) return
        if (!BikeConnectionService.reconnect(
                this,
                bike,
                launchedFromVisibleActivity = true,
                trigger = ConnectionAttemptTrigger.AppLaunch,
            )
        ) {
            viewModel.showMessage("Couldn't start the connection. Try again.")
        }
    }

    @Composable
    private fun TftTestConfirmationDialog(message: String, onResolved: (Boolean) -> Unit) {
        AlertDialog(
            onDismissRequest = { onResolved(false) },
            title = { Text(stringResource(R.string.tft_test_confirm_title)) },
            text = { Text(message) },
            confirmButton = {
                TextButton(onClick = { onResolved(true) }) {
                    Text(stringResource(R.string.tft_test_confirm_yes))
                }
            },
            dismissButton = {
                TextButton(onClick = { onResolved(false) }) {
                    Text(stringResource(R.string.tft_test_confirm_no))
                }
            },
        )
    }

    private companion object {
        const val NotificationPermission = "android.permission.POST_NOTIFICATIONS"
        val LocationPermissions = arrayOf(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION,
        )
    }
}

private fun BikeConnectionState.hasActiveSession(): Boolean =
    this is BikeConnectionState.Connecting ||
        this is BikeConnectionState.Authenticating ||
        this is BikeConnectionState.Connected
