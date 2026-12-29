package com.spaceboy.ridebuddy.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.SystemClock
import com.spaceboy.ridebuddy.ble.BleCharacteristics
import com.spaceboy.ridebuddy.domain.BikeConnection
import com.spaceboy.ridebuddy.domain.BikeConnectionState
import com.spaceboy.ridebuddy.domain.BikeControlEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * The OEM app-event packet on `8110`, `[0x0B, event, phone battery percent, 0x00]`, with no
 * event. The cluster draws the battery byte but ignores the event byte, so the icons the OEM
 * app sends through the same packet are never shown.
 */
internal fun phoneBatteryPacket(batteryPercent: Int): ByteArray =
    byteArrayOf(11, 0, batteryPercent.coerceIn(0, 100).toByte(), 0)

/**
 * Keeps the phone battery level on the cluster current: sent when the link comes up, when
 * the cluster announces it has (re)started, and when the level changes.
 */
internal class PhoneBatteryReporter(
    private val connection: BikeConnection,
    private val batteryPercent: () -> Int,
    private val elapsedRealtimeMillis: () -> Long = SystemClock::elapsedRealtime,
) {
    @Volatile private var lastSentAtElapsedRealtime = UnsetTimestamp
    @Volatile private var lastSentPercent = -1
    @Volatile private var pendingPercent: Int? = null
    private var delayedFlushJob: Job? = null

    fun start(context: Context, scope: CoroutineScope) {
        scope.launch {
            connection.connectionState
                .map { it is BikeConnectionState.Connected }
                .distinctUntilChanged()
                .filter { it }
                .collect { send(force = true) }
        }
        scope.launch {
            connection.controls.filter { it is BikeControlEvent.ClusterReady }.collect { send(force = true) }
        }
        context.registerReceiver(
            object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) {
                    val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                    val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
                    if (level < 0 || scale <= 0) return
                    val percent = (level * 100 / scale).coerceIn(0, 100)
                    onBatteryPercent(percent, scope)
                }
            },
            IntentFilter(Intent.ACTION_BATTERY_CHANGED),
        )
    }

    internal fun onBatteryPercent(percent: Int, scope: CoroutineScope) {
        if (percent == lastSentPercent) {
            pendingPercent = null
            delayedFlushJob?.cancel()
            delayedFlushJob = null
            return
        }
        val elapsed = if (lastSentAtElapsedRealtime == UnsetTimestamp) {
            RefreshIntervalMillis
        } else {
            elapsedRealtimeMillis() - lastSentAtElapsedRealtime
        }
        if (elapsed >= RefreshIntervalMillis) {
            send(percent)
        } else {
            pendingPercent = percent
            if (delayedFlushJob?.isActive != true) {
                val waitMillis = RefreshIntervalMillis - elapsed
                delayedFlushJob = scope.launch {
                    delay(waitMillis)
                    val queued = pendingPercent ?: return@launch
                    if (queued != lastSentPercent) send(queued)
                }
            }
        }
    }

    fun send(percent: Int = batteryPercent(), force: Boolean = false) {
        if (connection.connectionState.value !is BikeConnectionState.Connected) return
        val clamped = percent.coerceIn(0, 100)
        if (!force && clamped == lastSentPercent) return
        pendingPercent = null
        delayedFlushJob?.cancel()
        delayedFlushJob = null
        lastSentPercent = clamped
        lastSentAtElapsedRealtime = elapsedRealtimeMillis()
        connection.enqueueWrite(BleCharacteristics.AppEvent, phoneBatteryPacket(clamped))
    }

    private companion object {
        const val UnsetTimestamp = Long.MIN_VALUE / 2

        /** The level changes a percent at a time; once a minute is plenty for a dashboard reading. */
        const val RefreshIntervalMillis = 60_000L
    }
}
