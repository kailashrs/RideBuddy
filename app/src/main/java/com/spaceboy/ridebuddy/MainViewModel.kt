package com.spaceboy.ridebuddy

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.spaceboy.ridebuddy.ble.BleCaptureRecorder
import com.spaceboy.ridebuddy.core.companion.BikeAssociationState
import com.spaceboy.ridebuddy.core.companion.BikeCompanionManager
import com.spaceboy.ridebuddy.core.navigation.NavigationApiKey
import com.spaceboy.ridebuddy.core.navigation.NavigationController
import com.spaceboy.ridebuddy.core.navigation.NavigationKeyUiState
import com.spaceboy.ridebuddy.data.AppSettings
import com.spaceboy.ridebuddy.data.AppSettingsRepository
import com.spaceboy.ridebuddy.data.DestinationRepository
import com.spaceboy.ridebuddy.data.InsightPeriod
import com.spaceboy.ridebuddy.data.InsightsCalculator
import com.spaceboy.ridebuddy.data.LiveRideMetrics
import com.spaceboy.ridebuddy.data.RideInsights
import com.spaceboy.ridebuddy.data.RideRecorder
import com.spaceboy.ridebuddy.data.RideRepository
import com.spaceboy.ridebuddy.data.TripRepository
import com.spaceboy.ridebuddy.data.calculateLiveRideMetrics
import com.spaceboy.ridebuddy.data.nextAccelerationG
import com.spaceboy.ridebuddy.domain.BikeConnection
import com.spaceboy.ridebuddy.domain.TelemetryFrame
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.runningFold
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * State holder for the main screen, settings, and in-app detail routes.
 */
class MainViewModel internal constructor(
    savedStateHandle: SavedStateHandle,
    private val navigationApiKey: NavigationApiKey,
    private val bikeConnection: BikeConnection,
    private val bleCaptureRecorder: BleCaptureRecorder,
    internal val rideRecorder: RideRecorder,
    internal val rideRepository: RideRepository,
    navigationController: NavigationController,
    private val appSettings: AppSettingsRepository,
    private val destinationRepository: DestinationRepository,
    internal val tripRepository: TripRepository,
    bikeCompanionManager: BikeCompanionManager,
) : ViewModel() {
    private val sharedDestinationStateStore = SharedDestinationStateStore(savedStateHandle)
    private val restoredSharedDestinationState = sharedDestinationStateStore.restore()
    private val sharedDestinationRequestIds = AtomicLong(
        restoredSharedDestinationState.pendingShare?.requestId ?: 0L,
    )
    private val autoConnectAttempted = AtomicBoolean(false)
    private val mutableUiState = MutableStateFlow(
        restoredSharedDestinationState.copy(
            navigationKey = NavigationKeyUiState(isLoading = true),
        ),
    )

    val uiState: StateFlow<MainUiState> = mutableUiState.asStateFlow()
    val connectionState = bikeConnection.connectionState
    val bikeAssociation: StateFlow<BikeAssociationState> = bikeCompanionManager.state
    val telemetry: StateFlow<TelemetryFrame?> = bikeConnection.latestReading
        .map { it?.frame }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val identity = bikeConnection.identity
    val diagnostics = bikeConnection.diagnostics
    val bleCapture = bleCaptureRecorder.state
    val activeRide = rideRecorder.activeRide
    val liveRideSamples = rideRecorder.liveSamples
    val liveRideMetrics: StateFlow<LiveRideMetrics> = liveRideSamples
        .map(::calculateLiveRideMetrics)
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), LiveRideMetrics())
    val accelerationG: StateFlow<Double> = rideRecorder.liveSampleEvents
        .runningFold(0.0) { g, sample -> nextAccelerationG(g, sample) }
        .map { it.coerceIn(-1.0, 1.0) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0.0)
    val rides = rideRepository.rides
    val guidance = navigationController.guidance
    val settings = appSettings.settings
    val settingsLoaded: StateFlow<Boolean> = appSettings.loaded
    private val insightPeriod = MutableStateFlow(InsightPeriod.ThisMonth)
    val selectedInsightPeriod: StateFlow<InsightPeriod> = insightPeriod.asStateFlow()
    val insights: StateFlow<RideInsights> = combine(rides, insightPeriod) { currentRides, period ->
        InsightsCalculator.calculate(currentRides, period)
    }.flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), RideInsights())

    init {
        viewModelScope.launch {
            navigationApiKey.state.collect { key -> mutableUiState.update { it.copy(navigationKey = key) } }
        }
    }

    fun setNavigationStarting(requestId: Long, starting: Boolean) {
        mutableUiState.update { state ->
            if (state.pendingShare?.requestId == requestId) state.copy(isNavigationStarting = starting) else state
        }
    }

    fun cancelPendingShare() {
        updateSharedDestinationState { it.copy(pendingShare = null, isNavigationStarting = false) }
    }

    fun saveNavigationApiKey(value: String) = navigationKeyOperation { navigationApiKey.save(value) }

    fun removeNavigationApiKey() = navigationKeyOperation { navigationApiKey.remove() }

    fun testNavigationApiKey() = navigationKeyOperation { navigationApiKey.test() }

    private fun navigationKeyOperation(operation: suspend () -> String?) {
        viewModelScope.launch { operation()?.let(::showMessage) }
    }

    /**
     * One-shot: true on the first call after process start, false thereafter, so a resume or a
     * recreated Activity can never hand the connection stack a fresh retry budget.
     */
    fun consumeAutoConnectAttempt(): Boolean = autoConnectAttempted.compareAndSet(false, true)

    fun selectInsightPeriod(period: InsightPeriod) {
        insightPeriod.value = period
    }

    /** Deletes all stored rides. Irreversible; the UI confirms before calling this. */
    fun clearRideHistory() {
        viewModelScope.launch {
            try {
                rideRepository.clear()
                showMessage("Ride history cleared")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                showMessage("Could not clear ride history")
            }
        }
    }

    fun updateSettings(transform: (AppSettings) -> AppSettings) = appSettings.update(transform)

    fun clearBleCapture() = bleCaptureRecorder.clear()

    private fun updateSharedDestinationState(transform: (MainUiState) -> MainUiState) {
        mutableUiState.update(transform)
        sharedDestinationStateStore.persist(mutableUiState.value)
    }

    /**
     * Queues a shared destination for the route preview. Each share gets a fresh id so a late
     * result cannot be mistaken for a newer share's.
     */
    fun queueShare(value: String) {
        val destination = value.normalizedDestinationInput() ?: return
        val share = PendingShare(requestId = sharedDestinationRequestIds.incrementAndGet(), destination = destination)
        updateSharedDestinationState { it.withPendingShare(share) }
    }

    fun completeShare(requestId: Long) {
        updateSharedDestinationState { it.withCompletedShare(requestId) }
    }

    /** Reports a share that did not become a route; the snackbar offers to try it again. */
    fun failShare(requestId: Long, message: String) {
        updateSharedDestinationState { it.withFailedShare(requestId, message) }
    }

    fun retryFailedShare() {
        mutableUiState.value.failedShare?.let(::queueShare)
    }

    val destinations = destinationRepository.destinations

    fun renameDestination(id: Long, name: String) {
        viewModelScope.launch { destinationRepository.rename(id, name) }
    }

    fun deleteDestination(id: Long) {
        viewModelScope.launch { destinationRepository.delete(id) }
    }

    fun clearRecentDestinations() {
        viewModelScope.launch {
            destinationRepository.clearRecents()
            showMessage("Recent destinations cleared")
        }
    }

    val trips = tripRepository.trips

    /** Creates a trip when [id] is null, otherwise renames it and replaces its rides. */
    fun saveTrip(id: Long?, name: String, rideIds: Set<Long>) {
        viewModelScope.launch {
            tripRepository.save(id, name, rideIds)
            if (id == null) showMessage("Trip created")
        }
    }

    fun clearTransientMessage() {
        mutableUiState.update { it.copy(transientMessage = null, failedShare = null) }
    }

    fun showMessage(message: String) {
        mutableUiState.update { it.copy(transientMessage = message) }
    }

    private var pendingTftConfirmation: CompletableDeferred<Boolean>? = null

    suspend fun awaitTftTestConfirmation(message: String): Boolean {
        val pending = CompletableDeferred<Boolean>()
        pendingTftConfirmation?.complete(false)
        pendingTftConfirmation = pending
        mutableUiState.update { it.copy(tftTestConfirmation = message) }
        return try {
            pending.await()
        } finally {
            if (pendingTftConfirmation === pending) pendingTftConfirmation = null
            mutableUiState.update { it.copy(tftTestConfirmation = null) }
        }
    }

    fun resolveTftTestConfirmation(displayLooksCorrect: Boolean) {
        val pending = pendingTftConfirmation
        pendingTftConfirmation = null
        mutableUiState.update { it.copy(tftTestConfirmation = null) }
        pending?.complete(displayLooksCorrect)
    }

    companion object {
        fun factory(container: AppContainer): ViewModelProvider.Factory = viewModelFactory {
            initializer {
                MainViewModel(
                    savedStateHandle = createSavedStateHandle(),
                    navigationApiKey = container.navigationApiKey,
                    bikeConnection = container.bikeConnection,
                    bleCaptureRecorder = container.bleCaptureRecorder,
                    rideRecorder = container.rideRecorder,
                    rideRepository = container.rideRepository,
                    navigationController = container.navigationController,
                    appSettings = container.appSettings,
                    destinationRepository = container.destinationRepository,
                    tripRepository = container.tripRepository,
                    bikeCompanionManager = container.bikeCompanionManager,
                )
            }
        }
    }
}
