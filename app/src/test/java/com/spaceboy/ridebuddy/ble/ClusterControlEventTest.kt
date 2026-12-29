package com.spaceboy.ridebuddy.ble

import com.spaceboy.ridebuddy.domain.BikeControlEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 8740 is not call-only: 0/1 are reject and answer, 2 is cluster ready, and 3 is the cluster
 * asserting a call is active on its side. Exercises production [parseCallControl].
 */
class ClusterControlEventTest {
    @Test
    fun `zero and one are call actions`() {
        assertEquals(BikeControlEvent.CallAction(0), parseCallControl(byteArrayOf(0)))
        assertEquals(BikeControlEvent.CallAction(1), parseCallControl(byteArrayOf(1)))
    }

    @Test
    fun `two is the cluster announcing it is ready`() {
        assertEquals(BikeControlEvent.ClusterReady, parseCallControl(byteArrayOf(2)))
    }

    @Test
    fun `three is the cluster asserting a live call`() {
        assertEquals(BikeControlEvent.ClusterCallActive, parseCallControl(byteArrayOf(3)))
    }

    @Test
    fun `anything else is not guessed at`() {
        assertNull(parseCallControl(byteArrayOf(4)))
        assertNull(parseCallControl(byteArrayOf()))
    }
}
