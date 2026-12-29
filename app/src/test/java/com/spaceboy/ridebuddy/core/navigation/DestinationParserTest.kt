package com.spaceboy.ridebuddy.core.navigation

import com.spaceboy.ridebuddy.core.location.RideLocationLabeler
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.junit4.MockWebServerRule
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class DestinationParserTest {
    @get:Rule val serverRule = MockWebServerRule()
    private val server: MockWebServer get() = serverRule.server
    private val labeler get() = RideLocationLabeler(RuntimeEnvironment.getApplication())

    @Test fun directCoordinateLinkSkipsNetwork() = runBlocking {
        val parser = DestinationParser(labeler, OkHttpClient(), shortLinkHosts = setOf(server.hostName), upgradeHttpToHttps = false)

        val result = parser.parse("https://www.google.com/maps/place/Home/@12.9716,77.5946,17z/data=!3d12.9716!4d77.5946")

        assertTrue(result.isSuccess)
        assertEquals(0, server.requestCount)
        assertEquals(12.9716, result.getOrThrow().latitude, 1e-4)
        assertEquals(77.5946, result.getOrThrow().longitude, 1e-4)
        assertEquals("Home", result.getOrThrow().title)
    }

    @Test fun shortLinkFollowsRedirectChainAndExtractsPlaceAndCoordinates() = runBlocking {
        server.enqueue(
            MockResponse.Builder()
                .code(302)
                .addHeader("Location", server.url("/maps/place/Marina+Beach/@13.05,80.28,15z/data=!3d13.0500!4d80.2824").toString())
                .build(),
        )
        server.enqueue(MockResponse.Builder().code(200).body("<html></html>").build())
        val parser = DestinationParser(labeler, OkHttpClient(), shortLinkHosts = setOf(server.hostName), upgradeHttpToHttps = false)

        val result = parser.parse(server.url("/short").toString())

        assertTrue("Expected success, got $result", result.isSuccess)
        val destination = result.getOrThrow()
        assertEquals("Marina Beach", destination.title)
        assertEquals(13.05, destination.latitude, 1e-4)
        assertEquals(80.2824, destination.longitude, 1e-4)
        assertEquals(2, server.requestCount)
    }

    @Test fun legacyHttpShortLinkIsUpgradedToHttpsBeforeDispatch() = runBlocking {
        var seenScheme: String? = null
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            seenScheme = chain.request().url.scheme
            Response.Builder()
                .request(
                    chain.request().newBuilder()
                        .url("https://www.google.com/maps/place/Office/@12.9,77.6,17z/data=!3d12.9000!4d77.6000")
                        .build(),
                )
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .body("".toResponseBody())
                .build()
        }.build()
        val parser = DestinationParser(labeler, client)

        val result = parser.parse("http://goo.gl/maps/abc")

        assertTrue(result.isSuccess)
        assertEquals("https", seenScheme)
        assertEquals("Office", result.getOrThrow().title)
    }

    @Test fun stalledRedirectTimesOutWithExpansionException() = runBlocking {
        server.enqueue(
            MockResponse.Builder()
                .code(200)
                .headersDelay(2, TimeUnit.SECONDS)
                .body("slow")
                .build(),
        )
        val client = OkHttpClient.Builder()
            .readTimeout(200, TimeUnit.MILLISECONDS)
            .callTimeout(250, TimeUnit.MILLISECONDS)
            .build()
        val parser = DestinationParser(labeler, client, shortLinkHosts = setOf(server.hostName), upgradeHttpToHttps = false)

        val result = parser.parse(server.url("/hang").toString())

        assertTrue(result.isFailure)
    }

    @Test fun linkWithNoPlaceOrCoordinatesFailsAsUnreadable() = runBlocking {
        server.enqueue(
            MockResponse.Builder()
                .code(302)
                .addHeader("Location", server.url("/maps?ftid=0x123456").toString())
                .build(),
        )
        server.enqueue(MockResponse.Builder().code(200).body("").build())
        val parser = DestinationParser(labeler, OkHttpClient(), shortLinkHosts = setOf(server.hostName), upgradeHttpToHttps = false)

        val result = parser.parse(server.url("/mystery").toString())

        assertTrue(result.exceptionOrNull() is UnreadableLinkException)
    }
}
