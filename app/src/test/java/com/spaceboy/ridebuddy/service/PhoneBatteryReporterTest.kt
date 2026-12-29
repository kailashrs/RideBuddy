package com.spaceboy.ridebuddy.service

import android.content.Intent
import android.os.BatteryManager
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.spaceboy.ridebuddy.FakeBikeConnection
import com.spaceboy.ridebuddy.domain.BikeConnectionState
import com.spaceboy.ridebuddy.domain.BikeControlEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PhoneBatteryReporterTest {
    private val connection = FakeBikeConnection(BikeConnectionState.Disconnected)
    private fun sent() = connection.writes.map { it.payload.map(Byte::toInt) }

    @Test
    fun `the packet is the OEM app-event packet with no event`() {
        assertEquals(listOf(11, 0, 55, 0), phoneBatteryPacket(55).map(Byte::toInt))
        assertEquals(listOf(11, 0, 100, 0), phoneBatteryPacket(140).map(Byte::toInt))
    }

    @Test
    fun `the level is sent when the link comes up and when the cluster restarts, never while away`() {
        val reporter = PhoneBatteryReporter(connection, batteryPercent = { 55 })
        val scope = CoroutineScope(Dispatchers.Unconfined)
        try {
            reporter.start(ApplicationProvider.getApplicationContext(), scope)
            reporter.send()
            assertEquals(emptyList<List<Int>>(), sent())

            connection.connectionState.value = BikeConnectionState.Connected("RS 457", null)
            connection.controls.tryEmit(BikeControlEvent.ClusterReady)

            assertEquals(listOf(listOf(11, 0, 55, 0), listOf(11, 0, 55, 0)), sent())
        } finally {
            scope.cancel()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `battery broadcast normalizes level by scale and flushes changes from inside cooldown`() = runTest(StandardTestDispatcher()) {
        var now = 0L
        val reporter = PhoneBatteryReporter(
            connection = connection,
            batteryPercent = { 80 },
            elapsedRealtimeMillis = { now },
        )
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val scope = backgroundScope
        reporter.start(context, scope)
        connection.connectionState.value = BikeConnectionState.Connected("RS 457", null)
        runCurrent()
        assertEquals(listOf(listOf(11, 0, 80, 0)), sent())

        // 10s later: battery drops to 78% (level=39, scale=50). Throttled inside 60s cooldown, NOT dropped.
        now = 10_000L
        context.sendBroadcast(
            Intent(Intent.ACTION_BATTERY_CHANGED)
                .putExtra(BatteryManager.EXTRA_LEVEL, 39)
                .putExtra(BatteryManager.EXTRA_SCALE, 50),
        )
        shadowOf(Looper.getMainLooper()).idle()
        runCurrent()
        assertEquals(1, sent().size)

        // Advance remaining 50s so the delayed cooldown flush delivers 78%.
        now = 60_000L
        advanceTimeBy(50_000L)
        runCurrent()
        assertEquals(listOf(listOf(11, 0, 80, 0), listOf(11, 0, 78, 0)), sent())

        // ClusterReady forces an immediate resend even inside cooldown and with same percentage.
        now = 65_000L
        connection.controls.tryEmit(BikeControlEvent.ClusterReady)
        runCurrent()
        assertEquals(3, sent().size)
        assertEquals(listOf(11, 0, 80, 0), sent().last())
    }
}
