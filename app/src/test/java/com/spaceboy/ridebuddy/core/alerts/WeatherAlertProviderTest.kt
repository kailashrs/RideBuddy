package com.spaceboy.ridebuddy.core.alerts

import android.location.Location
import android.location.LocationManager
import com.spaceboy.ridebuddy.InMemoryDataStore
import com.spaceboy.ridebuddy.core.location.RideLocationTracker
import com.spaceboy.ridebuddy.data.AppSettings
import com.spaceboy.ridebuddy.data.AppSettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.junit4.MockWebServerRule
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class WeatherAlertProviderTest {
    @get:Rule val serverRule = MockWebServerRule()
    private val server: MockWebServer get() = serverRule.server

    @Test fun parsesJsonWithUnknownKeysNullProbabilitiesAndMissingHourly() {
        val storm = parseForecastResponse(
            """{"extra":true,"current":{"weather_code":95,"precipitation":1.2,"wind_gusts_10m":20.0,"temp":29.0},"hourly":{"precipitation_probability":[null,40,80]}}""",
        )
        assertEquals(95, storm.weatherCode)
        assertEquals(80, storm.upcomingPrecipitationProbability)
        assertNotNull(storm.riskMessage)

        val clear = parseForecastResponse("""{"current":{"weather_code":0}}""")
        assertEquals(0, clear.weatherCode)
        assertEquals(0, clear.upcomingPrecipitationProbability)
        assertNull(clear.riskMessage)
    }

    @Test fun enforcesMonotonicRefreshMovementAndFailureRetryFromZeroClock() = runBlocking {
        var now = 0L
        val alerts = mutableListOf<String>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val tracker = RideLocationTracker(RuntimeEnvironment.getApplication())
            val settings = AppSettingsRepository(InMemoryDataStore(AppSettings(weatherAlerts = true)), scope)
            val provider = WeatherAlertProvider(
                locationTracker = tracker,
                settings = settings,
                scope = scope,
                httpClient = OkHttpClient(),
                elapsedRealtimeMillis = { now },
                endpointUrl = { _, _ -> server.url("/v1/forecast").toString() },
                onRisk = { alerts += it },
            )
            server.enqueue(
                MockResponse.Builder()
                    .code(200)
                    .body("""{"current":{"weather_code":95,"precipitation":5.0,"wind_gusts_10m":30.0}}""")
                    .build(),
            )
            provider.start()

            fun publishFix(lat: Double, lon: Double) {
                tracker.onLocationChanged(
                    Location(LocationManager.GPS_PROVIDER).apply {
                        latitude = lat
                        longitude = lon
                        accuracy = 5f
                        elapsedRealtimeNanos = now * 1_000_000L
                    },
                )
            }

            // First fetch succeeds even when elapsedRealtime starts at 0L.
            publishFix(12.9716, 77.5946)
            awaitRequests(1)
            withTimeout(2_000) { while (alerts.isEmpty()) delay(10) }

            // 1 min later at same spot: throttled by both retry and refresh intervals.
            now = 60_000L
            publishFix(12.9717, 77.5947)
            delay(150)
            assertEquals(1, server.requestCount)

            // 6 min later, >10 km away: fetches again and fails with 500.
            server.enqueue(MockResponse.Builder().code(500).body("boom").build())
            now = 6 * 60_000L
            publishFix(13.1000, 77.5946)
            awaitRequests(2)

            // 2 min after failure: blocked by 5-minute retry backoff even though >10 km away.
            now = 8 * 60_000L
            publishFix(13.2500, 77.5946)
            delay(150)
            assertEquals(2, server.requestCount)

            // 6 min after failure: retry allowed and succeeds.
            server.enqueue(
                MockResponse.Builder()
                    .code(200)
                    .body("""{"current":{"weather_code":0,"precipitation":0.0,"wind_gusts_10m":60.0}}""")
                    .build(),
            )
            now = 12 * 60_000L
            publishFix(13.2500, 77.5946)
            awaitRequests(3)
            withTimeout(2_000) { while (alerts.size < 2) delay(10) }
            assertTrue(alerts.last().contains("Wind gusts"))
        } finally {
            scope.cancel()
        }
    }

    private suspend fun awaitRequests(expected: Int) {
        withTimeout(3_000) { while (server.requestCount < expected) delay(15) }
    }
}
