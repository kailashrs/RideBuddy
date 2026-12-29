package com.spaceboy.ridebuddy.e2e

import android.net.MacAddress
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.room3.Room
import com.google.android.libraries.mapsplatform.turnbyturn.model.Maneuver
import com.google.android.libraries.mapsplatform.turnbyturn.model.NavInfo
import com.google.android.libraries.mapsplatform.turnbyturn.model.NavState
import com.google.android.libraries.mapsplatform.turnbyturn.model.StepInfo
import com.google.android.libraries.navigation.ListenableResultFuture
import com.google.android.libraries.navigation.Navigator
import com.spaceboy.ridebuddy.FakeBikeConnection
import com.spaceboy.ridebuddy.InMemoryDataStore
import com.spaceboy.ridebuddy.MainViewModel
import com.spaceboy.ridebuddy.ble.BleCaptureRecorder
import com.spaceboy.ridebuddy.ble.BleCharacteristics
import com.spaceboy.ridebuddy.ble.LinkState
import com.spaceboy.ridebuddy.ble.LinkStateProtectionAcceptanceStore
import com.spaceboy.ridebuddy.ble.LinkStateStore
import com.spaceboy.ridebuddy.ble.BikeIdentityRepository
import com.spaceboy.ridebuddy.core.companion.BikeCompanionManager
import com.spaceboy.ridebuddy.core.location.RideLocationLabeler
import com.spaceboy.ridebuddy.core.location.RideLocationTracker
import com.spaceboy.ridebuddy.core.navigation.DestinationParser
import com.spaceboy.ridebuddy.core.navigation.GuidanceOutput
import com.spaceboy.ridebuddy.core.navigation.NavigationApiKey
import com.spaceboy.ridebuddy.core.navigation.NavigationController
import com.spaceboy.ridebuddy.core.navigation.NavigationDestination
import com.spaceboy.ridebuddy.core.security.NavigationApiKeyStore
import com.spaceboy.ridebuddy.core.tft.ClusterDisplay
import com.spaceboy.ridebuddy.core.tft.SessionGuidanceActive
import com.spaceboy.ridebuddy.core.tft.SessionRouteReady
import com.spaceboy.ridebuddy.core.tft.TftPacketEncoder
import com.spaceboy.ridebuddy.data.AppSettings
import com.spaceboy.ridebuddy.data.AppSettingsRepository
import com.spaceboy.ridebuddy.data.DestinationRepository
import com.spaceboy.ridebuddy.data.RideRecorder
import com.spaceboy.ridebuddy.data.RideRepository
import com.spaceboy.ridebuddy.data.TripRepository
import com.spaceboy.ridebuddy.data.db.RawTelemetryDatabase
import com.spaceboy.ridebuddy.data.db.RideBuddyDatabase
import com.spaceboy.ridebuddy.domain.BikeConnectionState
import com.spaceboy.ridebuddy.domain.BikeControlEvent
import com.spaceboy.ridebuddy.domain.BikeWrite
import com.spaceboy.ridebuddy.domain.TelemetryFrame
import com.spaceboy.ridebuddy.domain.TelemetryReading
import com.spaceboy.ridebuddy.ui.AppRoute
import com.spaceboy.ridebuddy.ui.LiveTelemetryStreams
import com.spaceboy.ridebuddy.ui.MainScreen
import com.spaceboy.ridebuddy.ui.MainScreenActions
import com.spaceboy.ridebuddy.ui.MainScreenContent
import com.spaceboy.ridebuddy.ui.MainScreenState
import com.spaceboy.ridebuddy.ui.pushRoute
import com.spaceboy.ridebuddy.ui.screens.RideDetailScreen
import com.spaceboy.ridebuddy.ui.screens.TripDetailScreen
import com.spaceboy.ridebuddy.ui.theme.Rs457Theme
import java.lang.reflect.Proxy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.junit4.MockWebServerRule
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "en-rGB-w411dp-h891dp-xxhdpi")
class RideBuddyEndToEndTest {
    @get:Rule val compose = createComposeRule()
    @get:Rule val serverRule = MockWebServerRule()

    private val context = RuntimeEnvironment.getApplication()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val historyDb = Room.inMemoryDatabaseBuilder(context, RideBuddyDatabase::class.java)
        .allowMainThreadQueries()
        .build()
    private val rawDb = Room.inMemoryDatabaseBuilder(context, RawTelemetryDatabase::class.java)
        .allowMainThreadQueries()
        .build()

    @After fun tearDown() {
        scope.cancel()
        historyDb.close()
        rawDb.close()
    }

    @Test fun journey1_shareToClusterGuidanceLifecycle() = runBlocking {
        val server: MockWebServer = serverRule.server
        server.enqueue(
            MockResponse.Builder()
                .code(302)
                .addHeader("Location", server.url("/maps/place/Marina+Beach/@13.05,80.28,15z/data=!3d13.0500!4d80.2824").toString())
                .build(),
        )
        server.enqueue(MockResponse.Builder().code(200).body("").build())

        val connection = FakeBikeConnection()
        val settings = MutableStateFlow(AppSettings(onboardingComplete = true, tftNavigationOutputEnabled = true))
        val clusterDisplay = ClusterDisplay(connection, settings, scope)
        val destinations = DestinationRepository(historyDb.destinations(), scope, { _, _ -> null })
        val labeler = RideLocationLabeler(context)
        val parser = DestinationParser(labeler, OkHttpClient(), shortLinkHosts = setOf(server.hostName), upgradeHttpToHttps = false)

        val output = object : GuidanceOutput by clusterDisplay {
            override fun started(destination: NavigationDestination) {
                clusterDisplay.started(destination)
                scope.launch { destinations.recordTrip(destination) }
            }
        }
        val controller = NavigationController(
            application = context,
            connection = connection,
            settings = settings,
            output = output,
            log = {},
            scope = scope,
            requestNavigator = { fakeNavigator() },
        )

        val destination = parser.parse(server.url("/share").toString()).getOrThrow()
        assertEquals("Marina Beach", destination.title)

        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        controller.prepare(activity, destination)
        awaitWrites(connection) { writes ->
            writes.any {
                it.characteristic == BleCharacteristics.NavigationSession &&
                    it.payload.contentEquals(TftPacketEncoder.session(SessionRouteReady))
            }
        }

        // Handlebar GO starts guidance, records the trip, and streams session 87 + turn info.
        connection.controls.tryEmit(BikeControlEvent.StartNavigation)
        shadowOf(Looper.getMainLooper()).idle()
        withTimeout(3_000) { while (destinations.destinations.value.isEmpty()) delay(15) }
        assertEquals("Marina Beach", destinations.destinations.value.single().placeName)

        controller.onNavInfo(
            NavInfo.builder()
                .setNavState(NavState.ENROUTE)
                .setCurrentStep(StepInfo.builder().setManeuver(Maneuver.TURN_RIGHT).setSimpleRoadName("Beach Road").build())
                .setRemainingSteps(arrayOf(StepInfo.builder().setManeuver(Maneuver.TURN_LEFT).setDistanceFromPrevStepMeters(250).build()))
                .setDistanceToCurrentStepMeters(400)
                .setDistanceToFinalDestinationMeters(3_200)
                .setTimeToFinalDestinationSeconds(480)
                .build(),
        )
        awaitWrites(connection) { writes ->
            writes.any {
                it.characteristic == BleCharacteristics.NavigationSession &&
                    it.payload.contentEquals(TftPacketEncoder.session(SessionGuidanceActive))
            } && writes.any { it.characteristic == BleCharacteristics.NavigationManeuver }
        }

        // Handlebar EXIT ends guidance and clears the cluster + zeroes speed limit.
        connection.controls.tryEmit(BikeControlEvent.ExitNavigation)
        shadowOf(Looper.getMainLooper()).idle()
        awaitWrites(connection) { writes ->
            writes.any { it.characteristic == BleCharacteristics.NavigationClear } &&
                writes.last().characteristic == BleCharacteristics.NavigationSpeedLimit
        }
    }

    @Test fun journey2_recordReconnectSaveHistoryInsightsDetailAndDelete() = runBlocking {
        var monotonic = 1_000L
        var wall = System.currentTimeMillis() - 10_000L
        val connection = FakeBikeConnection(BikeConnectionState.Connected("Aprilia RS 457", -55))
        val settingsRepo = AppSettingsRepository(
            InMemoryDataStore(AppSettings(onboardingComplete = true, rideStartSpeedKph = 5.0, rideStopSpeedKph = 2.0, rideStopDelaySeconds = 10)),
            scope,
        )
        val linkState = LinkStateStore(InMemoryDataStore(LinkState()), scope)
        val acceptance = LinkStateProtectionAcceptanceStore(linkState)
        val identityRepo = BikeIdentityRepository(linkState, scope)
        val companion = BikeCompanionManager(context, acceptance, identityRepo, scope = null)
        val tracker = RideLocationTracker(context)
        val labeler = RideLocationLabeler(context)
        val rideRepo = RideRepository(historyDb, rawDb, scope)
        val tripRepo = TripRepository(historyDb.trips(), scope)
        val destRepo = DestinationRepository(historyDb.destinations(), scope, { _, _ -> null })
        val capture = BleCaptureRecorder(scope)
        val recorder = RideRecorder(
            bikeConnection = connection,
            repository = rideRepo,
            scope = scope,
            locationTracker = tracker,
            settingsRepository = settingsRepo,
            locationLabeler = labeler,
        )
        recorder.start()

        val navApiKey = NavigationApiKey(
            store = object : NavigationApiKeyStore {
                override fun load(): String? = null
                override fun save(apiKey: String) = Unit
                override fun clear() = Unit
            },
            scope = scope,
            applyToSdk = {},
        )
        val navController = NavigationController(
            application = context,
            connection = connection,
            settings = settingsRepo.settings,
            output = ClusterDisplay(connection, settingsRepo.settings, scope),
            log = {},
            scope = scope,
            requestNavigator = { fakeNavigator() },
        )
        val viewModel = MainViewModel(
            savedStateHandle = SavedStateHandle(),
            navigationApiKey = navApiKey,
            bikeConnection = connection,
            bleCaptureRecorder = capture,
            rideRecorder = recorder,
            rideRepository = rideRepo,
            navigationController = navController,
            appSettings = settingsRepo,
            destinationRepository = destRepo,
            tripRepository = tripRepo,
            bikeCompanionManager = companion,
        )

        // Feed 4 Hz telemetry crossing start speed.
        suspend fun emitFrame(speedKph: Double, rpm: Int = 5_000, throttle: Int = 35) {
            monotonic += 250L
            wall += 250L
            connection.readings.emit(
                TelemetryReading(
                    frame = TelemetryFrame(speedKph, throttle, null, rpm.toLong()),
                    receivedAtMillis = wall,
                    receivedAtElapsedRealtime = monotonic,
                ),
            )
            delay(15)
        }
        repeat(8) { emitFrame(60.0) }
        withTimeout(2_000) { while (recorder.activeRide.value == null) delay(10) }

        // Brief BLE reconnect keeps the same ride alive.
        connection.connectionState.value = BikeConnectionState.Connecting("Aprilia RS 457", 1, 3)
        delay(50)
        connection.connectionState.value = BikeConnectionState.Connected("Aprilia RS 457", -55)
        repeat(8) { emitFrame(72.0, rpm = 6_200, throttle = 45) }
        assertNotNull(recorder.activeRide.value)

        // End and save ride.
        recorder.endRideNow()
        recorder.finalizeAndAwaitSaves()
        withTimeout(2_000) { while (rideRepo.rides.value.isEmpty()) delay(10) }
        val savedRide = rideRepo.rides.value.single()
        assertTrue(rideRepo.samples(savedRide.id).isNotEmpty())

        // Mount full Navigation 3 MainScreen UI.
        compose.setContent {
            val uiState = viewModel.uiState.collectAsStateWithLifecycle().value
            val settings = viewModel.settings.collectAsStateWithLifecycle().value
            val rides = viewModel.rides.collectAsStateWithLifecycle().value
            val trips = viewModel.trips.collectAsStateWithLifecycle().value
            val backStack = rememberNavBackStack(AppRoute.Live)
            val actions = MainScreenActions(
                onSaveNavigationApiKey = {},
                onRemoveNavigationApiKey = {},
                onTestNavigationApiKey = {},
                onDisconnectBike = {},
                onEndRide = {},
                onNavigateTo = {},
                onOpenGoogleMaps = {},
                onRenameDestination = { _, _ -> },
                onDeleteDestination = {},
                onClearRecentDestinations = {},
                onRetryShare = {},
                onOpenActiveNavigation = {},
                onStopNavigation = {},
                onCancelNavigationStart = {},
                onInsightPeriodSelected = viewModel::selectInsightPeriod,
                onClearRideHistory = {},
                onExportRideHistory = {},
                onAssociateBike = {},
                onForgetBike = {},
                onRideSelected = { ride -> backStack.pushRoute(AppRoute.RideDetail(ride.id)) },
                onTripSelected = { trip -> backStack.pushRoute(AppRoute.TripDetail(trip.trip.id)) },
                onSaveTrip = viewModel::saveTrip,
                onUpdateSettings = viewModel::updateSettings,
                onCallerDisplayChanged = {},
                onExportDiagnostics = {},
                onExportBleCapture = {},
                onClearBleCapture = {},
                onRunStationaryTest = {},
                onOpenAppPermissions = {},
                onMessageShown = viewModel::clearTransientMessage,
            )
            val state = MainScreenState(
                uiState = uiState,
                connectionState = viewModel.connectionState.collectAsStateWithLifecycle().value,
                identity = viewModel.identity.collectAsStateWithLifecycle().value,
                bleCapture = viewModel.bleCapture.collectAsStateWithLifecycle().value,
                live = LiveTelemetryStreams(
                    viewModel.telemetry,
                    viewModel.diagnostics,
                    viewModel.activeRide,
                    viewModel.liveRideSamples,
                    viewModel.liveRideMetrics,
                    viewModel.accelerationG,
                ),
                rides = rides,
                trips = trips,
                insights = viewModel.insights.collectAsStateWithLifecycle().value,
                insightPeriod = viewModel.selectedInsightPeriod.collectAsStateWithLifecycle().value,
                guidance = viewModel.guidance.collectAsStateWithLifecycle().value,
                destinations = viewModel.destinations.collectAsStateWithLifecycle().value,
                settings = settings,
                bikeAssociation = viewModel.bikeAssociation.collectAsStateWithLifecycle().value,
                backgroundLocationGranted = true,
            )
            Rs457Theme(dynamicColor = false) {
                MainScreen(
                    uiState = uiState,
                    actions = actions,
                    backStack = backStack,
                    rideDetailEntry = { rideId, onBack ->
                        RideDetailScreen(rideId, rideRepo, recorder, viewModel.settings, mapReady = false, onBack = onBack)
                    },
                    tripDetailEntry = { tripId, onRideSelected, onBack ->
                        TripDetailScreen(tripId, trips, rides, settings.distanceUnits, false, rideRepo, tripRepo, { onRideSelected(it.id) }, onBack)
                    },
                ) { route, modifier -> MainScreenContent(route, modifier, state, actions) }
            }
        }

        // Insights tab shows the recorded ride (summary card renders period totals).
        compose.onNodeWithTag("top-level-Insights").performClick()
        compose.waitForIdle()
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText("Total distance", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        }

        // History tab shows the saved ride -> click to enter RideDetail via Navigation 3.
        compose.onNodeWithTag("top-level-History").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("1 ride ·", substring = true).fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodes(hasClickAction() and hasText("km", substring = true)).onFirst().performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Ride details").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Ride details").assertIsDisplayed()
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText("Top speed", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("Top speed").assertIsDisplayed()

        // Delete via overflow menu + confirmation -> pops back to History with 0 rides and empty raw DB.
        compose.onNodeWithContentDescription("More options").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Delete").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Delete").performClick()
        compose.onNode(hasText("Delete") and hasAnyAncestor(isDialog())).performClick()
        compose.waitUntil(5_000) { rideRepo.rides.value.isEmpty() }
        compose.waitUntil(5_000) { compose.onAllNodesWithText("History").fetchSemanticsNodes().isNotEmpty() }
        assertTrue(rideRepo.samples(savedRide.id).isEmpty())
    }

    private suspend fun awaitWrites(connection: FakeBikeConnection, condition: (List<BikeWrite>) -> Boolean) {
        withTimeout(5_000) {
            while (!synchronized(connection.writes) { connection.writes.toList() }.let { it.isNotEmpty() && condition(it) }) {
                delay(20)
            }
        }
    }

    private fun fakeNavigator(): Navigator = Proxy.newProxyInstance(
        Navigator::class.java.classLoader,
        arrayOf(Navigator::class.java),
    ) { _, method, _ ->
        when {
            method.returnType == ListenableResultFuture::class.java -> routeResult()
            method.returnType == Boolean::class.javaPrimitiveType -> method.name == "registerServiceForNavUpdates"
            else -> null
        }
    } as Navigator

    private fun routeResult(): ListenableResultFuture<*> = Proxy.newProxyInstance(
        ListenableResultFuture::class.java.classLoader,
        arrayOf(ListenableResultFuture::class.java),
    ) { _, method, args ->
        if (method.name == "setOnResultListener") {
            val listener = args[0]
            listener.javaClass.methods.first { it.name == "onResult" }
                .apply { isAccessible = true }
                .invoke(listener, Navigator.RouteStatus.OK)
        }
        null
    } as ListenableResultFuture<*>
}
