package com.spaceboy.ridebuddy

import com.spaceboy.ridebuddy.ble.parseNavigationControl
import com.spaceboy.ridebuddy.domain.BikeControlEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Exercises production [parseNavigationControl] for the 3-byte `8730` handlebar event. */
class NavigationExitRoutingTest {
    @Test
    fun `byte one selects start or exit navigation`() {
        assertEquals(BikeControlEvent.StartNavigation, parseNavigationControl(byteArrayOf(0x01, 0x01, 0x00)))
        assertEquals(BikeControlEvent.ExitNavigation, parseNavigationControl(byteArrayOf(0x01, 0x03, 0x00)))
        assertNull(parseNavigationControl(byteArrayOf(0x01, 0x02, 0x00)))
    }

    @Test
    fun `a short event carries no command`() {
        assertNull(parseNavigationControl(byteArrayOf(0x03)))
        assertNull(parseNavigationControl(byteArrayOf(0x01, 0x03)))
    }
}
