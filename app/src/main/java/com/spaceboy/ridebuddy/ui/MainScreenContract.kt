package com.spaceboy.ridebuddy.ui

import androidx.compose.runtime.Immutable
import com.spaceboy.ridebuddy.MainUiState
import com.spaceboy.ridebuddy.TopLevelDestination
import com.spaceboy.ridebuddy.ble.BleCaptureState
import com.spaceboy.ridebuddy.core.companion.BikeAssociationState
import com.spaceboy.ridebuddy.core.navigation.GuidanceState
import com.spaceboy.ridebuddy.data.ActiveRide
import com.spaceboy.ridebuddy.data.AppSettings
import com.spaceboy.ridebuddy.data.InsightPeriod
import com.spaceboy.ridebuddy.data.LiveRideMetrics
import com.spaceboy.ridebuddy.data.Ride
import com.spaceboy.ridebuddy.data.RideInsights
import com.spaceboy.ridebuddy.data.RideSample
import com.spaceboy.ridebuddy.data.TripSummary
import com.spaceboy.ridebuddy.data.db.Destination
import com.spaceboy.ridebuddy.domain.BikeConnectionState
import com.spaceboy.ridebuddy.domain.BikeIdentity
import com.spaceboy.ridebuddy.domain.BleDiagnostics
import com.spaceboy.ridebuddy.domain.TelemetryFrame
import kotlinx.coroutines.flow.StateFlow

/**
 * The streams that update at the bike's telemetry frame rate.
 *
 * Handed down as flows so only screens actively displaying telemetry recompose at 4 Hz.
 */
@Immutable
data class LiveTelemetryStreams(
    val telemetry: StateFlow<TelemetryFrame?>,
    val diagnostics: StateFlow<BleDiagnostics>,
    val activeRide: StateFlow<ActiveRide?>,
    val rideSamples: StateFlow<List<RideSample>>,
    val rideMetrics: StateFlow<LiveRideMetrics>,
    /** Smoothed longitudinal acceleration in g, capped at ±1 g for the gauge. */
    val accelerationG: StateFlow<Double>,
)

/** Everything the main screen draws, as one immutable value. */
@Immutable
data class MainScreenState(
    val uiState: MainUiState,
    val connectionState: BikeConnectionState,
    val identity: BikeIdentity,
    val bleCapture: BleCaptureState,
    val live: LiveTelemetryStreams,
    val rides: List<Ride>,
    val trips: List<TripSummary>,
    val insights: RideInsights,
    val insightPeriod: InsightPeriod,
    val guidance: GuidanceState,
    val destinations: List<Destination>,
    val settings: AppSettings,
    val bikeAssociation: BikeAssociationState,
    val backgroundLocationGranted: Boolean,
)

/** Every callback the main screen can raise. */
@Immutable
data class MainScreenActions(
    val onDestinationSelected: (TopLevelDestination) -> Unit = {},
    val onOpenNavigationSettings: () -> Unit = {},
    val onOpenDiagnostics: () -> Unit = {},
    val onBack: () -> Unit = {},
    val onSaveNavigationApiKey: (String) -> Unit,
    val onRemoveNavigationApiKey: () -> Unit,
    val onTestNavigationApiKey: () -> Unit,
    val onDisconnectBike: () -> Unit,
    val onEndRide: () -> Unit,
    val onNavigateTo: (Destination) -> Unit,
    val onOpenGoogleMaps: () -> Unit,
    val onRenameDestination: (id: Long, name: String) -> Unit,
    val onDeleteDestination: (id: Long) -> Unit,
    val onClearRecentDestinations: () -> Unit,
    val onRetryShare: () -> Unit,
    val onOpenActiveNavigation: () -> Unit,
    val onStopNavigation: () -> Unit,
    val onCancelNavigationStart: () -> Unit,
    val onInsightPeriodSelected: (InsightPeriod) -> Unit,
    val onClearRideHistory: () -> Unit,
    val onExportRideHistory: () -> Unit,
    val onAssociateBike: () -> Unit,
    val onForgetBike: () -> Unit,
    val onRideSelected: (Ride) -> Unit,
    val onTripSelected: (TripSummary) -> Unit,
    val onSaveTrip: (id: Long?, name: String, rideIds: Set<Long>) -> Unit,
    val onUpdateSettings: ((AppSettings) -> AppSettings) -> Unit,
    val onCallerDisplayChanged: (Boolean) -> Unit,
    val onExportDiagnostics: () -> Unit,
    val onExportBleCapture: () -> Unit,
    val onClearBleCapture: () -> Unit,
    val onRunStationaryTest: () -> Unit,
    val onOpenAppPermissions: () -> Unit,
    val onMessageShown: () -> Unit,
)
