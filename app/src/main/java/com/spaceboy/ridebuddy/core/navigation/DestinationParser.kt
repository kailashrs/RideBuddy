package com.spaceboy.ridebuddy.core.navigation

import com.spaceboy.ridebuddy.core.location.awaitAddress
import com.spaceboy.ridebuddy.core.location.RideLocationLabeler
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.coroutines.executeAsync
import java.net.URI
import java.util.Locale

data class NavigationDestination(val latitude: Double, val longitude: Double, val title: String)

/**
 * Turns whatever a rider shares or pastes into coordinates.
 *
 * The input is unconstrained: a Maps URL with coordinates in it, a shortened Maps link that
 * hides them behind a redirect, a `geo:` URI, a bare "lat,lon" pair, or a plain address.
 *
 * They are tried cheapest-first. Coordinates already present in the text need no network at
 * all. Only a recognised short link is expanded, and only then is geocoding used. Every
 * network step is deadline-bounded, because this runs while a rider is waiting to set off.
 */
class DestinationParser internal constructor(
    private val labeler: RideLocationLabeler,
    private val httpClient: OkHttpClient = OkHttpClient(),
    private val shortLinkHosts: Set<String> = ShortLinkHosts,
    private val upgradeHttpToHttps: Boolean = true,
) {

    /** Resolves [rawValue] to a destination, or fails with a rider-readable reason. */
    suspend fun parse(rawValue: String): Result<NavigationDestination> = try {
        val value = rawValue.trim()
        val destination = directNavigationDestination(value) ?: run {
            val expanded = if (isGoogleShortLink(value)) {
                expandWithinDeadline(value)
            } else {
                value
            }
            directNavigationDestination(expanded)
                ?: geocode(geocodableText(expanded) ?: throw UnreadableLinkException()).getOrThrow()
        }
        val namedDestination = if (destination.title == "Destination") {
            // Naming a pin is optional; do not hold up a valid route for a slow lookup.
            val name = withTimeoutOrNull(1_500L) {
                labeler.addressFirstLine(destination.latitude, destination.longitude)
            }
            destination.copy(title = name ?: destination.title)
        } else destination
        Result.success(namedDestination)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        Result.failure(error)
    }

    private fun isGoogleShortLink(value: String): Boolean = runCatching {
        URI(value).host?.lowercase(Locale.ROOT) in shortLinkHosts
    }.getOrDefault(false)

    /**
     * The full URL behind a short link. OkHttp follows redirects and cancels the in-flight call
     * immediately when the coroutine deadline expires. Legacy `http://` short links are upgraded
     * to `https://` up front so cleartext restrictions never block them.
     */
    private suspend fun expandWithinDeadline(value: String): String = withTimeoutOrNull(MaxExpansionMillis) {
        val targetUrl = if (upgradeHttpToHttps && value.startsWith("http://", ignoreCase = true)) {
            "https://" + value.substring("http://".length)
        } else {
            value
        }
        val request = Request.Builder()
            .url(targetUrl)
            .header("User-Agent", "RideBuddy/1")
            .build()
        httpClient.newCall(request).executeAsync().use { response ->
            response.request.url.toString()
        }
    } ?: throw DestinationExpansionTimeoutException()

    /**
     * Last resort: ask the platform geocoder to resolve an address.
     *
     * The listener-based API is used because the blocking overload is deprecated and has no
     * timeout of its own. A geocoder error is treated exactly like no result — either way
     * there is no destination, and the rider needs the same message.
     */
    private suspend fun geocode(query: String): Result<NavigationDestination> {
        val address = labeler.geocoder.awaitAddress(TimeoutMillis) { listener ->
            getFromLocationName(query, 1, listener)
        }
        return if (address == null) Result.failure(IllegalArgumentException("Could not find that destination"))
        else Result.success(
            NavigationDestination(
                address.latitude,
                address.longitude,
                address.featureName ?: address.getAddressLine(0) ?: query,
            ),
        )
    }

    private companion object {
        /** Hosts worth a network round trip to expand. Anything else is used as-is. */
        val ShortLinkHosts = setOf("maps.app.goo.gl", "goo.gl")

        /** Geocoder deadline. */
        const val TimeoutMillis = 8_000L

        /** Total budget for expanding a short link, across all its hops. */
        const val MaxExpansionMillis = 15_000L
    }
}

internal class DestinationExpansionTimeoutException : IllegalArgumentException(
    "Timed out while opening that shared Maps link",
)

/**
 * A Maps link that resolved but named no place — some shares carry only an internal feature
 * id. Distinct from a failed lookup so the rider is told to reshare rather than to retype.
 */
internal class UnreadableLinkException : IllegalArgumentException(
    "That link doesn't say where to go. In Google Maps, open the place and share it again.",
)
