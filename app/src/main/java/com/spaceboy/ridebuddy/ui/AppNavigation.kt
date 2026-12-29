package com.spaceboy.ridebuddy.ui

import androidx.navigation3.runtime.NavKey
import com.spaceboy.ridebuddy.TopLevelDestination
import kotlinx.serialization.Serializable

/**
 * Every in-app screen hosted inside [com.spaceboy.ridebuddy.MainActivity]'s Navigation 3
 * [androidx.navigation3.ui.NavDisplay]. Turn-by-turn guidance stays in
 * [com.spaceboy.ridebuddy.NavigationActivity] because the Google Navigation SDK owns a
 * separate `NavigationView` task lifecycle.
 */
@Serializable
sealed interface AppRoute : NavKey {
    @Serializable data object Live : AppRoute
    @Serializable data object Insights : AppRoute
    @Serializable data object History : AppRoute
    @Serializable data object Settings : AppRoute
    @Serializable data object NavigationSettings : AppRoute
    @Serializable data object Diagnostics : AppRoute
    @Serializable data class RideDetail(val rideId: Long) : AppRoute
    @Serializable data class TripDetail(val tripId: Long) : AppRoute
}

internal fun TopLevelDestination.toAppRoute(): AppRoute = when (this) {
    TopLevelDestination.Live -> AppRoute.Live
    TopLevelDestination.Insights -> AppRoute.Insights
    TopLevelDestination.History -> AppRoute.History
    TopLevelDestination.Settings -> AppRoute.Settings
}

internal fun AppRoute.toTopLevelDestination(): TopLevelDestination? = when (this) {
    AppRoute.Live -> TopLevelDestination.Live
    AppRoute.Insights -> TopLevelDestination.Insights
    AppRoute.History -> TopLevelDestination.History
    AppRoute.Settings -> TopLevelDestination.Settings
    AppRoute.NavigationSettings,
    AppRoute.Diagnostics,
    is AppRoute.RideDetail,
    is AppRoute.TripDetail,
    -> null
}

/** Replaces the back stack so system Back from any non-Live tab returns to Live. */
internal fun MutableList<NavKey>.selectTopLevel(destination: TopLevelDestination) {
    val target = destination.toAppRoute()
    if (destination == TopLevelDestination.Live) {
        if (size == 1 && first() == AppRoute.Live) return
        clear()
        add(AppRoute.Live)
    } else {
        if (size == 2 && first() == AppRoute.Live && last() == target) return
        clear()
        add(AppRoute.Live)
        add(target)
    }
}

/** Pushes [route] unless it is already the top entry. */
internal fun MutableList<NavKey>.pushRoute(route: AppRoute) {
    if (lastOrNull() != route) add(route)
}

/** Pops the top entry while keeping at least the root [AppRoute.Live] entry. */
internal fun MutableList<NavKey>.popRoute() {
    if (size > 1) removeAt(lastIndex)
}
