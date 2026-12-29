package com.spaceboy.ridebuddy.data

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RideRouteTest {
    private fun ride(id: Long, preview: List<RoutePoint> = emptyList()) =
        Ride(id, id * 1_000, id * 1_000 + 500, 10.0, 30.0, 60.0, 4_000.0, 7_000, 25.0, null, routePreview = preview)

    private fun zigzag(count: Int, baseLatitude: Double) = List(count) { index ->
        val offset = if (index % 2 == 0) 0.0 else 0.002
        RideSample(index.toLong(), 30.0, 4_000, 20, null, 0.0, latitude = baseLatitude + offset, longitude = 80.0 + index * 0.001)
    }

    private fun straight(count: Int, latitude: Double) = List(count) { index ->
        RideSample(index.toLong(), 30.0, 4_000, 20, null, 0.0, latitude = latitude, longitude = 80.0 + index * 0.001)
    }

    @Test fun eachLocatedRideIsItsOwnLineAndAnUnlocatedOneIsLeftOut() = runBlocking {
        val samples = mapOf(1L to straight(5, 12.0), 2L to List(5) { straight(1, 0.0).single().copy(latitude = null) })
        val pruned = ride(3, preview = listOf(RoutePoint(13.0, 80.0), RoutePoint(13.1, 80.1)))

        val routes = tripRoutes(listOf(ride(1), ride(2), pruned)) { samples[it].orEmpty() }

        assertEquals(2, routes.size)
        assertEquals(5, routes[0].size)
        assertEquals(listOf(13.0 to 80.0, 13.1 to 80.1), routes[1])
    }

    @Test fun straightSegmentsCollapseWhileZigzagsStayCappedAtTheBudget() = runBlocking {
        val straightRoutes = tripRoutes((1L..4L).map { ride(it) }) { straight(5_000, it.toDouble()) }
        straightRoutes.forEach { assertEquals(2, it.size) }

        val zigzagRoutes = tripRoutes((1L..4L).map { ride(it) }) { zigzag(5_000, it.toDouble()) }
        zigzagRoutes.forEach { assertTrue("Expected <= ${MaxRoutePoints / 4} points, got ${it.size}", it.size in 2..(MaxRoutePoints / 4)) }

        val many = (1L..40L).map { ride(it) }
        tripRoutes(many) { zigzag(5_000, it.toDouble()) }.forEach { assertTrue(it.size in 2..100) }
    }

    @Test fun routeEncodingUsesCompactPolylineAndDecodesLegacyFormats() {
        val points = listOf(RoutePoint(12.97160, 77.59460), RoutePoint(12.97500, 77.60000), RoutePoint(12.98000, 77.61000))
        val encoded = points.encode()
        assertFalse("PolyUtil encoding must not contain ','", ',' in encoded)
        val decoded = encoded.decodeRoute()
        assertEquals(points.size, decoded.size)
        points.zip(decoded).forEach { (expected, actual) ->
            assertEquals(expected.latitude, actual.latitude, 1e-5)
            assertEquals(expected.longitude, actual.longitude, 1e-5)
        }

        // Legacy 1-point row without ';'
        assertEquals(listOf(RoutePoint(12.9716, 77.5946)), "12.9716,77.5946".decodeRoute())
        // Legacy multi-point row with ';'
        assertEquals(
            listOf(RoutePoint(12.9716, 77.5946), RoutePoint(12.9800, 77.6100)),
            "12.9716,77.5946;12.98,77.61".decodeRoute(),
        )
        assertEquals(emptyList<RoutePoint>(), "".decodeRoute())
    }
}
