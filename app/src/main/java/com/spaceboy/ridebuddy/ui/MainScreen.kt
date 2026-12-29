package com.spaceboy.ridebuddy.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Insights
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Insights
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfo
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffold
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffoldDefaults
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteType
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import com.spaceboy.ridebuddy.MainUiState
import com.spaceboy.ridebuddy.TopLevelDestination
import com.spaceboy.ridebuddy.ui.screens.DiagnosticsScreen
import com.spaceboy.ridebuddy.ui.screens.HistoryScreen
import com.spaceboy.ridebuddy.ui.screens.InsightsScreen
import com.spaceboy.ridebuddy.ui.screens.LiveScreen
import com.spaceboy.ridebuddy.ui.screens.NavigationSettingsScreen
import com.spaceboy.ridebuddy.ui.screens.SettingsScreen

/** One entry in the adaptive navigation bar/rail. Icons are paired filled/outlined per Material. */
private data class DestinationItem(
    val destination: TopLevelDestination,
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
)

private val destinations = listOf(
    DestinationItem(TopLevelDestination.Live, "Live", Icons.Filled.Speed, Icons.Outlined.Speed),
    DestinationItem(TopLevelDestination.Insights, "Insights", Icons.Filled.Insights, Icons.Outlined.Insights),
    DestinationItem(TopLevelDestination.History, "History", Icons.Filled.History, Icons.Outlined.History),
    DestinationItem(TopLevelDestination.Settings, "Settings", Icons.Filled.Settings, Icons.Outlined.Settings),
)

/**
 * The app's adaptive chrome: [NavigationSuiteScaffold] (bar on compact, rail on medium/expanded,
 * hidden on child/detail screens) hosting a Navigation 3 [NavDisplay].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(
    uiState: MainUiState,
    actions: MainScreenActions,
    backStack: MutableList<NavKey> = rememberNavBackStack(AppRoute.Live),
    rideDetailEntry: @Composable (rideId: Long, onBack: () -> Unit) -> Unit = { _, _ -> },
    tripDetailEntry: @Composable (tripId: Long, onRideSelected: (Long) -> Unit, onBack: () -> Unit) -> Unit = { _, _, _ -> },
    content: @Composable (route: AppRoute, Modifier) -> Unit,
) {
    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(uiState.transientMessage) {
        uiState.transientMessage?.let { message ->
            val retry = uiState.failedShare != null
            val result = snackbarHostState.showSnackbar(
                message,
                actionLabel = if (retry) "Retry" else null,
                duration = if (retry) SnackbarDuration.Long else SnackbarDuration.Short,
            )
            if (result == SnackbarResult.ActionPerformed) actions.onRetryShare()
            actions.onMessageShown()
        }
    }

    val currentRoute = (backStack.lastOrNull() as? AppRoute) ?: AppRoute.Live
    val currentTopLevel = currentRoute.toTopLevelDestination()
    val layoutType = if (currentTopLevel == null) {
        NavigationSuiteType.None
    } else {
        NavigationSuiteScaffoldDefaults.calculateFromAdaptiveInfo(currentWindowAdaptiveInfo())
    }

    NavigationSuiteScaffold(
        layoutType = layoutType,
        navigationSuiteItems = {
            destinations.forEach { item ->
                val selected = item.destination == currentTopLevel
                item(
                    selected = selected,
                    onClick = {
                        backStack.selectTopLevel(item.destination)
                        actions.onDestinationSelected(item.destination)
                    },
                    icon = {
                        Icon(
                            if (selected) item.selectedIcon else item.unselectedIcon,
                            contentDescription = null,
                        )
                    },
                    label = { Text(item.label) },
                    modifier = Modifier.testTag("top-level-${item.destination.name}"),
                )
            }
        },
    ) {
        NavDisplay(
            backStack = backStack,
            onBack = {
                backStack.popRoute()
                actions.onBack()
            },
            entryDecorators = listOf(
                rememberSaveableStateHolderNavEntryDecorator(),
                rememberViewModelStoreNavEntryDecorator(),
            ),
            entryProvider = entryProvider {
                entry<AppRoute.Live> {
                    SharedChromeScaffold(
                        title = "Live",
                        showBack = false,
                        onBack = {},
                        snackbarHostState = snackbarHostState,
                        contentKey = "Live",
                    ) { modifier -> content(AppRoute.Live, modifier) }
                }
                entry<AppRoute.Insights> {
                    SharedChromeScaffold(
                        title = "Insights",
                        showBack = false,
                        onBack = {},
                        snackbarHostState = snackbarHostState,
                        contentKey = "Insights",
                    ) { modifier -> content(AppRoute.Insights, modifier) }
                }
                entry<AppRoute.History> {
                    SharedChromeScaffold(
                        title = "History",
                        showBack = false,
                        onBack = {},
                        snackbarHostState = snackbarHostState,
                        contentKey = "History",
                    ) { modifier -> content(AppRoute.History, modifier) }
                }
                entry<AppRoute.Settings> {
                    SharedChromeScaffold(
                        title = "Settings",
                        showBack = false,
                        onBack = {},
                        snackbarHostState = snackbarHostState,
                        contentKey = "Settings",
                    ) { modifier -> content(AppRoute.Settings, modifier) }
                }
                entry<AppRoute.NavigationSettings> {
                    SharedChromeScaffold(
                        title = "Navigation",
                        showBack = true,
                        onBack = { backStack.popRoute(); actions.onBack() },
                        snackbarHostState = snackbarHostState,
                        contentKey = "NavigationSettings",
                    ) { modifier -> content(AppRoute.NavigationSettings, modifier) }
                }
                entry<AppRoute.Diagnostics> {
                    SharedChromeScaffold(
                        title = "Connection details",
                        showBack = true,
                        onBack = { backStack.popRoute(); actions.onBack() },
                        snackbarHostState = snackbarHostState,
                        contentKey = "Diagnostics",
                    ) { modifier -> content(AppRoute.Diagnostics, modifier) }
                }
                entry<AppRoute.RideDetail> { route ->
                    rideDetailEntry(route.rideId) { backStack.popRoute() }
                }
                entry<AppRoute.TripDetail> { route ->
                    tripDetailEntry(
                        route.tripId,
                        { rideId -> backStack.pushRoute(AppRoute.RideDetail(rideId)) },
                        { backStack.popRoute() },
                    )
                }
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SharedChromeScaffold(
    title: String,
    showBack: Boolean,
    onBack: () -> Unit,
    snackbarHostState: SnackbarHostState,
    contentKey: String,
    content: @Composable (Modifier) -> Unit,
) {
    val scrollBehavior = key(contentKey) { TopAppBarDefaults.pinnedScrollBehavior() }
    Scaffold(
        modifier = Modifier.fillMaxSize().nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            TopAppBar(
                title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    if (showBack) {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back")
                        }
                    }
                },
                scrollBehavior = scrollBehavior,
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { padding ->
        content(Modifier.padding(padding))
    }
}

/** Renders the screen corresponding to [route] inside [SharedChromeScaffold]. */
@Composable
internal fun MainScreenContent(
    route: AppRoute,
    modifier: Modifier,
    state: MainScreenState,
    actions: MainScreenActions,
) = with(state) {
    with(actions) {
        when (route) {
            AppRoute.NavigationSettings -> NavigationSettingsScreen(
                modifier = modifier,
                state = uiState.navigationKey,
                onSave = onSaveNavigationApiKey,
                onRemove = onRemoveNavigationApiKey,
                onTest = onTestNavigationApiKey,
            )
            AppRoute.Diagnostics -> DiagnosticsScreen(state, actions, modifier)
            AppRoute.Live -> LiveScreen(
                modifier = modifier,
                isNavigationStarting = uiState.isNavigationStarting,
                connectionState = connectionState,
                bikeAssociated = bikeAssociation.bike != null,
                pairingInProgress = bikeAssociation.associationInProgress,
                live = live,
                lastRide = rides.firstOrNull(),
                guidance = guidance,
                units = settings.distanceUnits,
                onConnectBike = onAssociateBike,
                onDisconnectBike = onDisconnectBike,
                onEndRide = onEndRide,
                destinations = destinations,
                onNavigateTo = onNavigateTo,
                onOpenGoogleMaps = onOpenGoogleMaps,
                onRenameDestination = onRenameDestination,
                onDeleteDestination = onDeleteDestination,
                onOpenActiveNavigation = onOpenActiveNavigation,
                onStopNavigation = onStopNavigation,
                onCancelNavigationStart = onCancelNavigationStart,
                onRideSelected = onRideSelected,
            )
            AppRoute.History -> HistoryScreen(
                modifier = modifier,
                rides = rides,
                units = settings.distanceUnits,
                onRideSelected = onRideSelected,
                trips = trips,
                onTripSelected = onTripSelected,
                onSaveTrip = onSaveTrip,
            )
            AppRoute.Insights -> InsightsScreen(
                modifier = modifier,
                insights = insights,
                units = settings.distanceUnits,
                selectedPeriod = insightPeriod,
                onPeriodSelected = onInsightPeriodSelected,
            )
            AppRoute.Settings -> SettingsScreen(state, actions, modifier)
            is AppRoute.RideDetail,
            is AppRoute.TripDetail,
            -> Unit
        }
    }
}
