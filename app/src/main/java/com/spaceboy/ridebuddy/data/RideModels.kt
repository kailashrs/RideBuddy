package com.spaceboy.ridebuddy.data

import androidx.room3.Entity
import androidx.room3.PrimaryKey

/**
 * A completed ride, as stored and shown in history.
 *
 * Location fields are nullable throughout: a ride recorded without a GPS permission or
 * fix is still a valid ride, with distance and speed derived from vehicle telemetry alone.
 * [estimatedFuelLitres] is likewise nullable — it is accumulated from the vehicle's
 * reported mileage, which is not always available.
 */
@Entity(tableName = "rides")
data class Ride(
    @PrimaryKey(autoGenerate = true) val id: Long,
    val startedAtMillis: Long,
    val endedAtMillis: Long,
    val distanceKilometres: Double,
    val averageSpeedKph: Double,
    val maximumSpeedKph: Double,
    val averageRpm: Double,
    val maximumRpm: Long,
    val averageThrottlePercent: Double,
    val estimatedFuelLitres: Double?,
    val startArea: String? = null,
    val endArea: String? = null,
    val startLatitude: Double? = null,
    val startLongitude: Double? = null,
    val endLatitude: Double? = null,
    val endLongitude: Double? = null,
    val routePreview: List<RoutePoint> = emptyList(),
    val zeroToSixtyMillis: Long? = null,
    val zeroToHundredMillis: Long? = null,
    /** Time covered by measured telemetry intervals; null for legacy records. */
    val telemetryDurationMillis: Long? = null,
    /** Strongest smoothed acceleration and braking over the ride, in g. See [accelerationPeaks]. */
    val peakAccelerationG: Double? = null,
    val peakBrakingG: Double? = null,
) {
    val durationMillis: Long get() = endedAtMillis - startedAtMillis

    val averagingDurationMillis: Long get() = telemetryDurationMillis ?: durationMillis

    /**
     * Distance over fuel, or null before [MinimumMileageDistanceKilometres] or when the ride had
     * no mileage readings. Over the first kilometres the figure swings by a third or more, and
     * most rides that never get further are the bike being moved, not ridden.
     */
    val averageMileageKilometresPerLitre: Double?
        get() {
            val distance = distanceKilometres.takeIf { it >= MinimumMileageDistanceKilometres } ?: return null
            val fuel = estimatedFuelLitres ?: return null
            return distance / fuel
        }
}

/** A ride's own mileage is shown from here on; short rides still count towards [combinedMileageKilometresPerLitre]. */
internal const val MinimumMileageDistanceKilometres = 2.0

/**
 * Fleet mileage across several rides: total distance over total fuel, not the mean of the
 * per-ride figures. Averaging averages would weight a two-kilometre trip the same as a
 * two-hundred-kilometre one. Rides missing either figure are excluded from both totals.
 */
fun Iterable<Ride>.combinedMileageKilometresPerLitre(): Double? {
    val distanceAndFuel = mapNotNull { ride ->
        val distance = ride.distanceKilometres.takeIf { it > 0.0 } ?: return@mapNotNull null
        val fuel = ride.estimatedFuelLitres ?: return@mapNotNull null
        distance to fuel
    }
    if (distanceAndFuel.isEmpty()) return null
    return distanceAndFuel.sumOf { it.first } / distanceAndFuel.sumOf { it.second }
}

/** One point of a stored route trace, thinned for the history preview map. */
data class RoutePoint(val latitude: Double, val longitude: Double)

/** Shared by everything that turns a number of days into a cutoff. */
internal const val MillisPerDay = 86_400_000L

/**
 * The insight tabs' windows: calendar ranges in the phone's zone, ending now. "This week" and
 * "This month" mean what the History filters of the same name mean. Last 3 months starts on
 * this day three months ago rather than on a month boundary, so it always spans three months.
 */
enum class InsightPeriod {
    Today,
    ThisWeek,
    ThisMonth,
    LastThreeMonths,
    AllTime,
}

/**
 * Aggregates for one [InsightPeriod]. Nullable fields are those with no meaningful value
 * when the period holds too little data — a change percentage needs a previous period to
 * compare against, and the acceleration bests need a ride that actually reached the speed.
 */
data class RideInsights(
    val rideCount: Int = 0,
    val totalDistanceKilometres: Double = 0.0,
    val totalDurationMillis: Long = 0,
    val estimatedFuelLitres: Double? = null,
    val averageRideDistanceKilometres: Double = 0.0,
    val averageRideDurationMillis: Long = 0,
    val averageSpeedKph: Double = 0.0,
    val averageRpm: Double = 0.0,
    val averageThrottlePercent: Double = 0.0,
    val averageMileageKilometresPerLitre: Double? = null,
    val longestRideKilometres: Double = 0.0,
    val highestSpeedKph: Double = 0.0,
    val distanceChangePercent: Double? = null,
    val bestZeroToSixtyMillis: Long? = null,
    val bestZeroToHundredMillis: Long? = null,
    val peakAccelerationG: Double? = null,
    val peakBrakingG: Double? = null,
    /** Distance of the most recent rides in the period, oldest first, for the trend chart. */
    val distanceTrendKilometres: List<Double> = emptyList(),
)

/**
 * One recorded moment of a ride: vehicle telemetry, plus a GPS fix when one was available.
 *
 * [accelerationMetresPerSecondSquared] is derived from the change in wheel speed over the
 * preceding second rather than measured, so it is longitudinal only. On a sample read
 * back from storage it is the largest magnitude seen over that sample's interval rather than
 * the value at its instant, because a stored sample stands for the second around it — see
 * [decimatedForStorage]. Live samples always carry their own instantaneous value.
 */
data class RideSample(
    val timestampMillis: Long,
    val speedKph: Double,
    val rpm: Long,
    val throttlePercent: Int,
    val mileageKilometresPerLitre: Double?,
    val accelerationMetresPerSecondSquared: Double,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val accuracyMetres: Float? = null,
    val altitudeMetres: Double? = null,
)

enum class RideEventType { HardAcceleration, HardBraking }

/** One detected episode, timestamped at its peak. See [RideEventDetector]. */
data class RideEvent(
    val timestampMillis: Long,
    val type: RideEventType,
    val accelerationMetresPerSecondSquared: Double,
)
