package com.spaceboy.ridebuddy.data

import com.google.android.gms.maps.model.LatLng
import com.google.maps.android.PolyUtil
import com.spaceboy.ridebuddy.data.db.RideBuddyDatabase
import com.spaceboy.ridebuddy.data.db.RideSampleSeries
import com.spaceboy.ridebuddy.data.db.RawTelemetryDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.withContext

/**
 * Ride history: summaries in one database, each ride's samples as one blob in another.
 * The split exists for backup, not for queries — see [RawTelemetryDatabase].
 */
class RideRepository(
    private val history: RideBuddyDatabase,
    private val sampleStore: RawTelemetryDatabase,
    scope: CoroutineScope,
) {
    val rides: StateFlow<List<Ride>> =
        history.rides().observeAll().stateIn(scope, SharingStarted.Eagerly, emptyList())

    suspend fun ride(id: Long): Ride? = history.rides().find(id)

    /** Stores a ride with its samples and returns its new id. */
    suspend fun insert(ride: Ride, samples: List<RideSample> = emptyList()): Long {
        val id = history.rides().insert(ride.copy(id = 0))
        if (samples.isEmpty()) return id
        val data = withContext(Dispatchers.Default) { encodeSampleSeries(ride.startedAtMillis, samples) }
        sampleStore.samples().upsert(RideSampleSeries(id, ride.startedAtMillis, data))
        return id
    }

    suspend fun updateAreas(rideId: Long, startArea: String?, endArea: String?) =
        history.rides().updateAreas(rideId, startArea, endArea)

    /** Empty for a ride whose samples have aged out under the retention setting. */
    suspend fun samples(rideId: Long): List<RideSample> {
        val ride = ride(rideId) ?: return emptyList()
        val data = sampleStore.samples().data(rideId) ?: return emptyList()
        return withContext(Dispatchers.Default) { decodeSampleSeries(ride.startedAtMillis, data) }
    }

    /** Drops the samples of rides started before [cutoffMillis]; returns how many rides lost them. */
    suspend fun pruneSamplesStartedBefore(cutoffMillis: Long): Int =
        sampleStore.samples().deleteStartedBefore(cutoffMillis)

    suspend fun delete(rideId: Long) {
        history.rides().delete(rideId)
        sampleStore.samples().delete(rideId)
    }

    suspend fun clear() {
        history.rides().deleteAll()
        sampleStore.samples().deleteAll()
    }
}

// The route preview is stored using Google's encoded polyline format (ASCII 63..126), so ','
// never appears in new values and unambiguously identifies legacy "lat,lon;..." rows.

internal fun List<RoutePoint>.encode(): String =
    if (isEmpty()) "" else PolyUtil.encode(map { LatLng(it.latitude, it.longitude) })

internal fun String.decodeRoute(): List<RoutePoint> = when {
    isEmpty() -> emptyList()
    ',' in this -> split(';').map { encoded ->
        val (latitude, longitude) = encoded.split(',')
        RoutePoint(latitude.toDouble(), longitude.toDouble())
    }
    else -> PolyUtil.decode(this).map { RoutePoint(it.latitude, it.longitude) }
}
